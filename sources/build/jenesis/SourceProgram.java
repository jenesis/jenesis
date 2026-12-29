package build.jenesis;

import module java.base;
import build.jenesis.module.SourceInfo;
import build.jenesis.module.SourceInfoParser;
import build.jenesis.step.ProcessBuildStep;
import build.jenesis.step.ProcessHandler;

record SourceProgram(Path folder, HashDigestFunction hashFunction) {

    private static final String PROPERTIES = "source.properties";
    private static final Set<String> COMPILED = Set.of("--add-exports",
            "--add-modules",
            "--limit-modules",
            "--patch-module",
            "--upgrade-module-path");
    private static final Set<String> LAUNCHED = Set.of("ALL-DEFAULT", "ALL-SYSTEM");

    SourceInfo identify(SourceInfoParser parser, Path file) throws IOException {
        Path descriptor = folder.resolve(PROPERTIES);
        String platform = parser.platform().canonical();
        if (Files.isRegularFile(descriptor)) {
            SequencedProperties properties = SequencedProperties.ofFiles(descriptor);
            SequencedMap<String, String> versions = new LinkedHashMap<>();
            for (String version : values(properties, "version")) {
                int equals = version.indexOf('=');
                versions.put(version.substring(0, equals), version.substring(equals + 1));
            }
            SourceInfo source = new SourceInfo(file,
                    Path.of(properties.getProperty("root")),
                    properties.getProperty("mainClass"),
                    new LinkedHashSet<>(values(properties, "import")),
                    versions,
                    values(properties, "file").stream().map(Path::of).collect(Collectors.toCollection(LinkedHashSet::new)),
                    values(properties, "folder").stream().map(Path::of).collect(Collectors.toCollection(LinkedHashSet::new)));
            if (platform.equals(properties.getProperty("platform"))
                    && state(source).equals(properties.getProperty("state"))) {
                return source;
            }
        }
        FileTime started = FileTime.from(Instant.now());
        SourceInfo source = parser.identify(file);
        SequencedProperties properties = new SequencedProperties();
        properties.setProperty("root", source.root().toString());
        if (source.mainClass() != null) {
            properties.setProperty("mainClass", source.mainClass());
        }
        properties.setProperty("platform", platform);
        store(properties, "import", source.imports());
        store(properties, "version", source.versions().entrySet());
        store(properties, "file", source.files());
        store(properties, "folder", source.folders());
        properties.setProperty("state", state(source));
        for (Path read : source.files()) {
            if (Files.getLastModifiedTime(read).compareTo(started) > 0) {
                return source;
            }
        }
        Path temporary = Files.createTempFile(Files.createDirectories(folder), PROPERTIES, ".tmp");
        properties.store(temporary);
        Files.move(temporary, descriptor, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return source;
    }

    Path compile(Jpx.Installation installation) throws IOException, InterruptedException {
        SourceInfo source = installation.source();
        if (source.mainClass() == null) {
            throw new IllegalArgumentException(source.file() + " declares no class to run");
        }
        if (Files.isRegularFile(source.root().resolve("module-info.java"))) {
            throw new IllegalArgumentException(source.file() + " belongs to the module that "
                    + source.root().resolve("module-info.java") + " declares, which is not compiled for a source file:"
                    + " run it without --compile and --aot, or build the module as a project");
        }
        Path home = installation.home();
        boolean running = home.equals(Path.of(System.getProperty("java.home")));
        List<String> options = options(installation, running);
        String state = hashFunction.hash(Stream.concat(
                Stream.of(state(source), AotCache.identity(home.resolve("lib").resolve("modules"))),
                options.stream()).toList());
        Path jar = folder.resolve(state + ".jar");
        if (Files.isRegularFile(jar)) {
            return jar;
        }
        Path staging = Files.createTempDirectory(Files.createDirectories(folder), "staging-");
        try {
            Path classes = Files.createDirectory(staging.resolve("classes"));
            List<String> arguments = new ArrayList<>(options);
            arguments.addAll(List.of("-d", classes.toString()));
            Path directory = Path.of("").toAbsolutePath();
            source.files().forEach(file -> arguments.add((file.startsWith(directory)
                    ? directory.relativize(file)
                    : file).toString()));
            int code;
            String output;
            if (running) {
                StringWriter written = new StringWriter();
                PrintWriter writer = new PrintWriter(written);
                code = java.util.spi.ToolProvider.findFirst("javac").orElseThrow().run(writer,
                        writer,
                        arguments.toArray(String[]::new));
                output = written.toString();
            } else {
                Process process = ProcessHandler.OfProcess.start(new ProcessBuilder(
                        home.resolve("bin").resolve(File.separatorChar == '\\' ? "javac.exe" : "javac").toString(),
                        "@" + ProcessBuildStep.argumentFile(staging.resolve("javac.args"), arguments))
                        .redirectErrorStream(true));
                process.getOutputStream().close();
                output = new String(process.getInputStream().readAllBytes(), Charset.defaultCharset());
                code = process.waitFor();
            }
            if (!output.isBlank()) {
                installation.err().accept(output.stripTrailing());
            }
            if (code != 0) {
                throw new CompilationException(source.file());
            }
            Path packaged = staging.resolve("program.jar");
            try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(packaged));
                 Stream<Path> files = Files.walk(classes)) {
                for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                    JarEntry entry = new JarEntry(classes.relativize(file).toString().replace(File.separatorChar, '/'));
                    entry.setTimeLocal(LocalDateTime.of(1980, 1, 1, 0, 0));
                    out.putNextEntry(entry);
                    Files.copy(file, out);
                    out.closeEntry();
                }
            }
            Files.setLastModifiedTime(packaged, FileTime.from(Instant.parse("1980-01-01T00:00:00Z")));
            try {
                Files.move(packaged, jar, StandardCopyOption.ATOMIC_MOVE);
            } catch (FileSystemException e) {
                if (!Files.isRegularFile(jar)) {
                    throw e;
                }
            }
            AotCache.retain(jar);
        } finally {
            Jpx.clear(staging);
            Files.delete(staging);
        }
        return jar;
    }

    private static List<String> options(Jpx.Installation installation, boolean running) throws IOException {
        SequencedProperties properties = installation.properties();
        String modulepath = properties.getProperty("modulepath"), classpath = properties.getProperty("classpath");
        List<String> options = new ArrayList<>(List.of("-proc:none",
                "-implicit:none",
                "-Xdiags:verbose",
                "-Xlint:deprecation",
                "-Xlint:unchecked",
                "-Xlint:-options",
                "-sourcepath",
                "",
                "-cp",
                classpath == null ? "" : installation.join(classpath)));
        if (modulepath != null) {
            options.addAll(List.of("-p", installation.join(modulepath)));
        }
        Iterator<String> launched = Stream.concat(installation.options().stream(),
                ModuleGraph.load(properties).stream()).iterator();
        while (launched.hasNext()) {
            String option = launched.next();
            int equals = option.startsWith("--") ? option.indexOf('=') : -1;
            String name = equals < 0 ? option : option.substring(0, equals);
            if (name.equals("--enable-preview")) {
                String version = running
                        ? System.getProperty("java.version")
                        : SequencedProperties.ofFiles(installation.home().resolve("release"))
                                .getProperty("JAVA_VERSION").replace("\"", "");
                options.addAll(List.of(name, "--release", String.valueOf(Runtime.Version.parse(version).feature())));
            } else if (COMPILED.contains(name) && (equals > 0 || launched.hasNext())) {
                String value = equals < 0 ? launched.next() : option.substring(equals + 1);
                if (name.equals("--add-modules")) {
                    value = Arrays.stream(value.split(","))
                            .filter(module -> !LAUNCHED.contains(module))
                            .collect(Collectors.joining(","));
                }
                if (!value.isEmpty()) {
                    options.addAll(List.of(name, value));
                }
            } else if (option.startsWith("-agentlib:jdwp=")) {
                options.add("-g");
            }
        }
        return options;
    }

    private String state(SourceInfo source) throws IOException {
        List<String> lines = new ArrayList<>(List.of(Runtime.version().toString()));
        for (Path file : source.files()) {
            lines.add(file + ":" + (Files.isRegularFile(file)
                    ? HexFormat.of().formatHex(hashFunction.hash(file))
                    : "missing"));
        }
        for (Path folder : source.folders()) {
            lines.add(folder.toString());
            if (Files.isDirectory(folder)) {
                try (Stream<Path> files = Files.list(folder)) {
                    files.map(file -> file.getFileName().toString())
                            .filter(name -> name.endsWith(".java"))
                            .sorted()
                            .forEach(lines::add);
                }
            }
        }
        return hashFunction.hash(lines);
    }

    private static void store(SequencedProperties properties, String key, Collection<?> values) {
        int index = 0;
        for (Object value : values) {
            properties.setProperty(key + "." + index++, value.toString());
        }
    }

    private static List<String> values(SequencedProperties properties, String key) {
        List<String> values = new ArrayList<>();
        for (String value; (value = properties.getProperty(key + "." + values.size())) != null; ) {
            values.add(value);
        }
        return values;
    }

    static final class CompilationException extends IllegalStateException {

        private CompilationException(Path file) {
            super("Compilation of " + file + " failed");
        }
    }
}
