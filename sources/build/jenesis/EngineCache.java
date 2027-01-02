package build.jenesis;

import module java.base;
import build.jenesis.step.ProcessHandler;

record EngineCache(Path file) {

    private static final HashDigestFunction HASH = new HashDigestFunction("SHA-256");
    private static final String SEEN = "seen", CREATED = "created", FAILED = "failed";

    public static void main(String... arguments) throws IOException, InterruptedException {
        new EngineCache(Path.of(arguments[0])).create();
    }

    void refresh() throws IOException {
        String state = state();
        if (state == null) {
            return;
        }
        SequencedProperties recorded = recorded(file);
        if (!state.equals(recorded.getProperty("state"))) {
            Files.createDirectories(file.getParent());
            record(state, SEEN);
            return;
        }
        if (recorded.getProperty("status").equals(FAILED)
                || recorded.getProperty("status").equals(CREATED) && Files.isRegularFile(file)) {
            return;
        }
        new ProcessBuilder(java(),
                "-p",
                System.getProperty("jdk.module.path"),
                "-m",
                "build.jenesis/" + EngineCache.class.getName(),
                file.toString())
                .directory(file.getParent().toFile())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
                .getOutputStream()
                .close();
    }

    void create() throws IOException, InterruptedException {
        try (FileChannel channel = FileChannel.open(file.resolveSibling(file.getFileName() + ".lock"),
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE); FileLock lock = channel.tryLock()) {
            if (lock == null) {
                return;
            }
            try (DirectoryStream<Path> interrupted = Files.newDirectoryStream(file.getParent(),
                    file.getFileName() + "-*")) {
                for (Path folder : interrupted) {
                    Jpx.clear(folder);
                    Files.delete(folder);
                }
            }
            Path training = Files.createTempDirectory(file.getParent(), file.getFileName() + "-");
            try {
                Path program = Files.writeString(training.resolve("Training.java"), "void main() { }\n"),
                        created = training.resolve("engine.aot");
                Process process = ProcessHandler.OfProcess.start(new ProcessBuilder(java(),
                        "-XX:AOTCacheOutput=" + created,
                        "-Duser.home=" + training,
                        "-p",
                        System.getProperty("jdk.module.path"),
                        "-m",
                        "build.jenesis/" + Jpx.class.getName(),
                        "--compile",
                        program.toString())
                        .directory(training.toFile())
                        .redirectErrorStream(true)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD));
                process.getOutputStream().close();
                boolean successful = process.waitFor() == 0 && Files.isRegularFile(created);
                if (successful) {
                    Files.move(created, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                }
                record(state(), successful ? CREATED : FAILED);
            } finally {
                Jpx.clear(training);
                Files.delete(training);
            }
            try (DirectoryStream<Path> caches = Files.newDirectoryStream(file.getParent(), "*.aot")) {
                for (Path cache : caches) {
                    String home = recorded(cache).getProperty("home");
                    if (home != null && !Files.isDirectory(Path.of(home))) {
                        Files.deleteIfExists(cache);
                        Files.deleteIfExists(properties(cache));
                        Files.deleteIfExists(cache.resolveSibling(cache.getFileName() + ".lock"));
                    }
                }
            }
        }
    }

    private void record(String state, String status) throws IOException {
        SequencedProperties properties = new SequencedProperties();
        properties.setProperty("home", System.getProperty("java.home"));
        properties.setProperty("state", state);
        properties.setProperty("status", status);
        Path temporary = Files.createTempFile(file.getParent(), "engine", ".tmp");
        properties.store(temporary);
        Files.move(temporary, properties(file), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static SequencedProperties recorded(Path file) throws IOException {
        Path properties = properties(file);
        return Files.isRegularFile(properties) ? SequencedProperties.ofFiles(properties) : new SequencedProperties();
    }

    private static Path properties(Path file) {
        return file.resolveSibling(file.getFileName() + ".properties");
    }

    private static String state() throws IOException {
        String path = System.getProperty("jdk.module.path");
        if (path == null) {
            return null;
        }
        List<String> lines = new ArrayList<>(List.of(Runtime.version().toString(),
                AotCache.identity(Path.of(System.getProperty("java.home"), "lib", "modules"))));
        for (String entry : path.split(File.pathSeparator)) {
            Path location = Path.of(entry);
            if (Files.isDirectory(location)) {
                try (Stream<Path> jars = Files.list(location)) {
                    for (Path jar : jars.sorted().toList()) {
                        lines.add(AotCache.identity(jar));
                    }
                }
            } else {
                lines.add(AotCache.identity(location));
            }
        }
        return HASH.hash(lines);
    }

    private static String java() {
        return Path.of(System.getProperty("java.home"), "bin", File.separatorChar == '\\' ? "java.exe" : "java")
                .toString();
    }
}
