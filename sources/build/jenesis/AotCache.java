package build.jenesis;

import module java.base;
import build.jenesis.docker.DockerizedJava;
import build.jenesis.step.ProcessHandler;

record AotCache(Path folder, String state, Path java, DockerizedJava docker, Consumer<String> err) {

    private static final Pattern OBSERVING = Pattern.compile(
            "-Xlog.*|-Xrun.*|-agentlib:.*|-agentpath:.*|-javaagent:.*|-XX:StartFlightRecording.*");

    void train(String identity, List<String> arguments) throws IOException, InterruptedException {
        Path cache = folder.resolve(state + ".aot"), existing = folder;
        while (!Files.isDirectory(existing)) {
            existing = existing.getParent();
        }
        if (trained(cache, identity) || !Files.isWritable(existing)) {
            return;
        }
        Files.createDirectories(folder);
        try (FileChannel channel = FileChannel.open(folder.resolveSibling(folder.getFileName() + ".lock"),
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE); FileLock lock = locked(channel)) {
            if (lock == null || trained(cache, identity)) {
                return;
            }
            Path recording = folder.resolve(state + "-" + UUID.randomUUID() + ".conf");
            StringBuilder output = new StringBuilder();
            for (List<String> options : List.of(List.<String>of(), recording(recording))) {
                Process process = ProcessHandler.OfProcess.start(new ProcessBuilder(Stream.of(
                        Stream.of(java.toString()),
                        options.stream(),
                        arguments.stream()).flatMap(Function.identity()).toList()).redirectErrorStream(true));
                process.getOutputStream().close();
                output.append(new String(process.getInputStream().readAllBytes(), Charset.defaultCharset()));
                process.waitFor();
            }
            String failure = Files.isRegularFile(recording) ? create(recording, cache, arguments) : output.toString().strip();
            if (failure == null) {
                Files.writeString(folder.resolve(state + ".identity"), identity);
            } else {
                err.accept("jpx: no AOT cache was created for jpx itself: " + failure);
            }
        }
    }

    private boolean trained(Path cache, String identity) throws IOException {
        Path recorded = folder.resolve(state + ".identity");
        return Files.isRegularFile(cache) && Files.isRegularFile(recorded) && Files.readString(recorded).equals(identity);
    }

    int launch(List<String> arguments) throws IOException, InterruptedException {
        Files.createDirectories(folder);
        Path cache = folder.resolve(state + ".aot");
        if (!Files.isRegularFile(cache)) {
            try (FileChannel channel = FileChannel.open(folder.resolveSibling(folder.getFileName() + ".lock"),
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE); FileLock lock = locked(channel)) {
                if (lock == null) {
                    return run(true, List.of(), arguments);
                }
                try (DirectoryStream<Path> recordings = Files.newDirectoryStream(folder, state + "-*.conf")) {
                    for (Path recording : recordings) {
                        create(recording, cache, arguments);
                    }
                }
                if (!Files.isRegularFile(cache)) {
                    Path recording = folder.resolve(state + "-" + UUID.randomUUID() + ".conf");
                    int code = run(false, recording(recording), arguments);
                    String output = Files.isRegularFile(recording)
                            ? create(recording, cache, arguments)
                            : "the JVM recorded nothing";
                    if (output != null) {
                        err.accept("jpx: no AOT cache was created, so that the next run trains again: " + output);
                    }
                    return code;
                }
            }
        }
        return run(true, List.of("-Xlog:aot=off", "-Xlog:cds=off", "-XX:AOTCache=" + cache), arguments);
    }

    private static List<String> recording(Path recording) {
        return List.of("-Xlog:aot=off",
                "-Xlog:cds=off",
                "-XX:+UnlockDiagnosticVMOptions",
                "-XX:-DisplayVMOutput",
                "-XX:AOTMode=record",
                "-XX:AOTConfiguration=" + recording);
    }

    private static FileLock locked(FileChannel channel) throws IOException {
        try {
            return channel.tryLock();
        } catch (OverlappingFileLockException _) {
            return null;
        }
    }

    private int run(boolean readOnly, List<String> options, List<String> arguments)
            throws IOException, InterruptedException {
        List<String> command = Stream.concat(options.stream(), arguments.stream()).toList();
        return docker == null
                ? ProcessHandler.OfProcess.inheriting(Stream.concat(Stream.of(java.toString()), command.stream()).toList())
                : docker.mount(folder, folder.toString(), readOnly).execute(command);
    }

    private String create(Path recording, Path cache, List<String> arguments) throws IOException, InterruptedException {
        Path created = folder.resolve(state + "-" + UUID.randomUUID() + ".aot");
        List<String> command = Stream.concat(Stream.of("-XX:AOTMode=create",
                "-XX:AOTConfiguration=" + recording,
                "-XX:AOTCache=" + created), arguments.stream()
                .filter(argument -> !OBSERVING.matcher(argument).matches())).toList();
        Process process = ProcessHandler.OfProcess.start(new ProcessBuilder(docker == null
                ? Stream.concat(Stream.of(java.toString()), command.stream()).toList()
                : docker.mount(folder, folder.toString(), false).command(command)).redirectErrorStream(true));
        process.getOutputStream().close();
        String output = new String(process.getInputStream().readAllBytes(), Charset.defaultCharset());
        int code = process.waitFor();
        Files.deleteIfExists(recording);
        if (code != 0 || !Files.isRegularFile(created)) {
            Files.deleteIfExists(created);
            return output.strip();
        }
        Files.move(created, cache, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        retain(cache);
        return null;
    }

    static void retain(Path retained) throws IOException {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(retained.getParent(), "*.{aot,conf,jar}")) {
            for (Path file : files) {
                if (!file.equals(retained)) {
                    try {
                        Files.deleteIfExists(file);
                    } catch (FileSystemException _) {
                    }
                }
            }
        }
    }

    static String identity(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            return file + ":missing";
        }
        BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
        return file + ":" + attributes.size() + ":" + attributes.lastModifiedTime().toMillis();
    }
}
