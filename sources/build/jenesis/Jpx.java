package build.jenesis;

import module java.base;
import build.jenesis.Environment.Setting;
import build.jenesis.docker.DockerizedJava;
import build.jenesis.maven.MavenDefaultRepository;
import build.jenesis.maven.MavenDefaultVersionNegotiator;
import build.jenesis.maven.MavenModuleResolver;
import build.jenesis.maven.MavenPomResolver;
import build.jenesis.maven.MavenRepository;
import build.jenesis.module.JenesisRepository;
import build.jenesis.module.ModularJarResolver;
import build.jenesis.module.SourceInfo;
import build.jenesis.module.SourceInfoParser;
import build.jenesis.step.ProcessBuildStep;
import build.jenesis.step.ProcessHandler;

public record Jpx(Path storage,
                  Map<String, Repository> repositories,
                  Map<String, Resolver> resolvers,
                  HashDigestFunction hashFunction,
                  PathPlacement placement) {

    public static final String PROPERTIES = "jpx.properties";
    private static final int MINIMUM_CHECKSUM_LENGTH = 32;
    private static final SafeSegment SAFE_SEGMENT = new SafeSegment();

    public Jpx(PathPlacement placement) {
        this(Environment.NONE, placement);
    }

    public static Jpx ofEnvironment(Environment environment, PathPlacement placement) {
        return new Jpx(environment, placement);
    }

    private Jpx(Environment environment, PathPlacement placement) {
        boolean modular = placement == PathPlacement.MODULE_PATH;
        Discovery discovery = environment.flag("repository.discovery",
                Setting.PROJECT) ? Discovery.ofEnvironment(environment) : null;
        Repository module = JenesisRepository.ofEnvironment(environment, modular
                                                                  ? JenesisRepository.Scope.MODULE
                                                                  : JenesisRepository.Scope.ARTIFACT, discovery);
        Map<String, Repository> repositories = new LinkedHashMap<>();
        repositories.put("maven", MavenDefaultRepository.ofEnvironment(environment, discovery));
        repositories.put("module", module);
        Map<String, Resolver> resolvers = new LinkedHashMap<>();
        MavenPomResolver maven = MavenPomResolver.ofEnvironment(environment);
        resolvers.put("maven", maven);
        resolvers.put("module", modular
                ? ModularJarResolver.ofEnvironment(environment, false)
                : new MavenModuleResolver("maven", maven, module));
        this(Path.of(System.getProperty("user.home")).resolve(".jenesis").resolve("jpx"),
                Collections.unmodifiableMap(repositories),
                Collections.unmodifiableMap(resolvers),
                new HashDigestFunction("SHA-256"),
                placement);
    }

    public record Command(String name, String version, String mainClass) {

        public static Command parse(String argument) {
            int slash = argument.indexOf('/');
            String mainClass = slash < 0 ? null : argument.substring(slash + 1);
            if (mainClass != null) {
                for (String segment : mainClass.split("\\.", -1)) {
                    if (segment.isEmpty() || !segment.chars().allMatch(Character::isJavaIdentifierPart)) {
                        throw new IllegalArgumentException("Not a class name: " + mainClass);
                    }
                }
            }
            String head = slash < 0 ? argument : argument.substring(0, slash);
            int at = head.lastIndexOf('@');
            String version = at < 0 ? null : head.substring(at + 1);
            if (version != null && version.isEmpty()) {
                throw new IllegalArgumentException("Empty version in: " + argument);
            }
            String name = at < 0 ? head : head.substring(0, at);
            if (name.isEmpty()) {
                throw new IllegalArgumentException("Empty name in: " + argument);
            }
            return new Command(name, version, mainClass);
        }

        String folder(String version) {
            return name.replace(":", "--") + "@" + version;
        }
    }

    public record Installation(Path folder,
                               HashDigestFunction hashFunction,
                               Path home,
                               List<String> options,
                               SourceInfo source,
                               Path classes,
                               Path caches,
                               Consumer<String> err) {

        public Installation(Path folder, HashDigestFunction hashFunction) {
            this(folder, hashFunction, Path.of(System.getProperty("java.home")), List.of(), null, null, null, _ -> {
            });
        }

        public Installation home(Path home) {
            return new Installation(folder, hashFunction, home, options, source, classes, caches, err);
        }

        public Installation options(List<String> options) {
            return new Installation(folder, hashFunction, home, List.copyOf(options), source, classes, caches, err);
        }

        public Installation source(SourceInfo source) {
            return new Installation(folder, hashFunction, home, options, source, classes, caches, err);
        }

        public Installation classes(Path classes) {
            return new Installation(folder, hashFunction, home, options, source, classes, caches, err);
        }

        public Installation caches(Path caches) {
            return new Installation(folder, hashFunction, home, options, source, classes, caches, err);
        }

        public Installation err(Consumer<String> err) {
            return new Installation(folder, hashFunction, home, options, source, classes, caches, err);
        }

        public SequencedProperties properties() throws IOException {
            return SequencedProperties.ofFiles(folder.resolve(PROPERTIES));
        }

        public Installation verify(String checksum) throws IOException {
            String expected = requireValidChecksum(checksum);
            SequencedProperties properties = properties();
            SequencedSet<String> names = new TreeSet<>();
            for (String path : new String[]{properties.getProperty("modulepath"), properties.getProperty("classpath")}) {
                if (path != null) {
                    names.addAll(List.of(path.split(",")));
                }
            }
            String computed = HexFormat.of().formatHex(checksum(names));
            if (!computed.startsWith(expected)) {
                throw new IllegalStateException("Checksum mismatch for "
                        + (source == null ? folder.getFileName() : source.file())
                        + ": expected a digest starting with " + expected + " but computed " + computed);
            }
            return this;
        }

        public int launch(List<String> arguments) throws IOException, InterruptedException {
            return launch(null, arguments);
        }

        public int launch(String mainClass, List<String> arguments) throws IOException, InterruptedException {
            Path argumentFile = Files.createTempFile(folder, "jpx.", ".args");
            try {
                List<String> java = javaArguments(mainClass, arguments, argumentFile);
                return caches == null
                        ? ProcessHandler.OfProcess.inheriting(Stream.concat(Stream.of(java().toString()), java.stream())
                                .toList())
                        : cache(mainClass, null).launch(java);
            } finally {
                Files.deleteIfExists(argumentFile);
            }
        }

        public int launch(String mainClass, List<String> arguments, DockerizedJava docker)
                throws IOException, InterruptedException {
            Path argumentFile = Files.createTempFile(folder, "jpx.", ".args");
            try {
                List<String> java = javaArguments(mainClass, arguments, argumentFile);
                DockerizedJava mounted = mounted(docker);
                return caches == null ? mounted.execute(java) : cache(mainClass, mounted).launch(java);
            } finally {
                Files.deleteIfExists(argumentFile);
            }
        }

        public List<String> command(List<String> arguments) throws IOException {
            return command(null, arguments);
        }

        public List<String> command(String mainClass, List<String> arguments) throws IOException {
            List<String> command = new ArrayList<>();
            command.add(java().toString());
            command.addAll(javaArguments(mainClass, arguments, null));
            return command;
        }

        public List<String> command(String mainClass, List<String> arguments, DockerizedJava docker)
                throws IOException, InterruptedException {
            return mounted(docker).command(javaArguments(mainClass, arguments, null));
        }

        private Path java() {
            return home.resolve("bin").resolve(File.separatorChar == '\\' ? "java.exe" : "java");
        }

        private DockerizedJava mounted(DockerizedJava docker) {
            DockerizedJava mounted = docker.home(home).mount(folder, folder.toString(), true);
            return classes == null ? mounted : mounted.mount(classes, classes.toString(), true);
        }

        private AotCache cache(String mainClass, DockerizedJava docker) throws IOException {
            SequencedProperties properties = properties();
            String container = docker == null ? "" : docker.image() + " " + docker.runtime();
            List<String> lines = new ArrayList<>(javaArguments(mainClass, List.of(), null));
            lines.add(container);
            lines.add(AotCache.identity(home.resolve("lib").resolve("modules")));
            for (String path : new String[]{properties.getProperty("modulepath"), properties.getProperty("classpath")}) {
                if (path != null) {
                    for (String name : path.split(",")) {
                        lines.add(AotCache.identity(folder.resolve(name)));
                    }
                }
            }
            String program = hashFunction.hash(List.of((classes == null ? folder : classes.getParent()).toString(),
                    String.valueOf(mainClass),
                    container));
            return new AotCache(caches.resolve(program), hashFunction.hash(lines), java(), docker, err);
        }

        public List<String> pinned(List<String> arguments) throws IOException {
            return pinned(Collections.emptyList(), null, arguments);
        }

        public List<String> pinned(List<String> options, String mainClass, List<String> arguments) throws IOException {
            SequencedProperties properties = properties();
            String name = properties.getProperty("name"), version = properties.getProperty("version");
            String checksum = properties.getProperty("checksum");
            List<String> command = new ArrayList<>();
            command.add("jpx");
            command.addAll(options);
            command.add("--hash=" + checksum);
            if (source != null) {
                List<String> unpinned = new ArrayList<>();
                for (String module : properties.entries("modules")) {
                    int at = module.indexOf('@');
                    String pin = source.versions().getOrDefault("module/" + module.substring(0, at), "").split(" ")[0];
                    if (pin.isEmpty() || pin.startsWith(":") && pin.indexOf(':', 1) < 0) {
                        unpinned.add(" * @jenesis.pin " + module.substring(0, at) + " "
                                + (pin.isEmpty() ? "" : pin + ":") + module.substring(at + 1) + "\n");
                    }
                }
                if (!unpinned.isEmpty()) {
                    throw new IllegalStateException(source.file() + " imports modules without a version, so that no"
                            + " command repeats this run - pin what they resolved to in the documentation comment of"
                            + " its main method:\n\n/**\n" + String.join("", unpinned) + " */");
                }
                command.add(source.file().toString());
                command.addAll(arguments);
                return command;
            }
            if (name == null || version == null || checksum == null) {
                throw new IllegalStateException("The installation " + folder.getFileName()
                        + " does not record a name, a version and a checksum"
                        + " - reinstall the target to pin what it resolved to");
            }
            command.add(name + "@" + version + (mainClass == null ? "" : "/" + mainClass));
            command.addAll(arguments);
            return command;
        }

        public List<String> javaArguments(String mainClass, List<String> arguments, Path argumentFile)
                throws IOException {
            SequencedProperties properties = properties();
            String main = source == null
                    ? mainClass == null ? properties.getProperty("mainClass") : mainClass
                    : classes == null ? source.file().toString() : source.mainClass();
            if (main == null) {
                throw new IllegalStateException("No main class: the installation " + folder.getFileName()
                        + " declares neither a module main class nor a Main-Class manifest attribute"
                        + " - name one as <name>[@<version>]/<main-class>");
            }
            List<String> command = new ArrayList<>(options);
            String modulepath = properties.getProperty("modulepath"), classpath = properties.getProperty("classpath");
            SequencedMap<String, String> options = new LinkedHashMap<>();
            options.put("-p", modulepath == null ? null : join(modulepath));
            options.put("-cp", Stream.of(classes == null ? null : classes.toString(),
                            classpath == null ? null : join(classpath))
                    .filter(Objects::nonNull)
                    .collect(Collectors.joining(File.pathSeparator)));
            if (argumentFile == null) {
                options.forEach((option, value) -> {
                    if (value != null && !value.isEmpty()) {
                        command.add(option);
                        command.add(value);
                    }
                });
            } else {
                command.addAll(ProcessBuildStep.argumentFile(argumentFile, options));
            }
            command.addAll(ModuleGraph.load(properties));
            String mainModule = properties.getProperty("mainModule");
            if (mainModule != null) {
                command.add("-m");
                command.add(mainModule + "/" + main);
            } else {
                command.add(main);
            }
            command.addAll(arguments);
            return command;
        }

        private byte[] checksum(SequencedCollection<String> names) throws IOException {
            MessageDigest digest;
            try {
                digest = MessageDigest.getInstance(hashFunction.algorithm());
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
            for (String name : new TreeSet<>(names)) {
                digest.update((name + "\t" + HexFormat.of().formatHex(hashFunction.hash(folder.resolve(name))) + "\n")
                        .getBytes(StandardCharsets.UTF_8));
            }
            return digest.digest();
        }

        String join(String names) {
            return Arrays.stream(names.split(","))
                    .map(name -> folder.resolve(name).toString())
                    .collect(Collectors.joining(File.pathSeparator));
        }
    }

    private record Target(String folder,
                          String name,
                          PathPlacement placement,
                          Resolver.Resolution resolution,
                          Path root,
                          SequencedProperties properties) {
    }

    @FunctionalInterface
    private interface Resolving {

        Target resolve(Executor executor, Map<String, Repository> repositories) throws IOException;
    }

    public static final String HELP = """
            Usage: jpx [--modular] [--java=<version>] [--docker[=<image>]] [--runtime=<name>] [--hash=<checksum>] [--pin]
                       [--compile] [--aot] [-J<option>...] <target> [argument...]

            Runs the main entry point of a published module, or a single source file over
            the modules it imports, resolving and installing what it needs on first use.

            Target: <name>[@<version>][/<main-class>] or <file>.java

              The name is a module name, its coordinates discovered as a POM and the
              graph read from Maven metadata, or a <groupId>:<artifactId> pair, resolved
              directly. Without a version, the latest installed version is preferred,
              then the latest release is resolved. The main class defaults to the jar's
              module main class or Main-Class manifest entry - name one to override it,
              as in java -m <module>/<main-class>.

              A module name runs as a module: every jar that describes one is placed on
              the module path, any jar that does not on the class path. A
              <groupId>:<artifactId> pair names an artifact rather than a module, and
              runs on the class path in full.

              A target ending in .java is a source file, which java compiles in memory
              and runs, with the source files it refers to. Every module of an import
              module declaration in any of them is resolved as a module name is, unless
              the JDK holds it. Versions are pinned in the documentation comment of the
              main method that is run, one line per module, as

                @jenesis.pin <module> <version> [<algorithm>/<hash>]

              and the versions resolved first are kept for a program that pins none.

            Installations live in ~/.jenesis/jpx/ beside a jpx.properties descriptor
            listing paths, entry point and checksum, those of source files by what the
            program imports and pins, so that programs importing alike share one. What
            --compile and --aot keep lives beside them, in program/ and aot/.

            Options:
              --modular           resolve purely over module descriptors, walking requires
                                  clauses, and place every jar on the module path; every
                                  module must then be explicitly named
              --java=<version>    run the program on an installed JDK matching the version,
                                  as 25, 25.0.3 or 25-temurin: the running one when it
                                  matches, otherwise the newest match in the folders
                                  -Djenesis.toolchain.searchpath names, by default this
                                  system's usual JDK locations. Nothing is installed
                                  unless -Djenesis.toolchain.installer or the
                                  JENESIS_TOOLCHAIN_INSTALLER environment variable names
                                  an installer for when none matches, as jpx itself names
                                  its jpx-jdk for the run where SDKMAN, mise or Scoop
                                  installed it
              --docker[=<image>]  run the program in a Docker container; resolution and
                                  installation still happen on the host, the installation
                                  and the host's Java home are mounted read-only. Without
                                  an image, a minimal hardened image is used
              --runtime=<name>    run that container with the runtime the container engine
                                  knows by this name, as io.containerd.kata.v2 for a
                                  virtual machine of its own under Kata Containers
              --hash=<checksum>   verify the installed jars against a SHA-256 digest
                                  prefix (at least 32 hex characters) before launching
              --pin               print two commands instead of launching the program:
                                  the jpx command that repeats this run reproducibly,
                                  with the resolved version and the installation's
                                  digest spelled out, and the java command it expands
                                  to. The jars are verified before anything is printed
                                  - against --hash where one is given, and against the
                                  installation's own digest otherwise - so a printed
                                  command is one that runs. A source file has to pin
                                  every module it imports, and is refused with the
                                  lines to add otherwise
              --compile           keep the classes of a source file, and start from them
                                  while neither its sources, what it resolved to nor the
                                  JDK changed, rather than compiling it for every run. The
                                  classes of an earlier state are replaced
              --aot               start from an ahead-of-time cache of the JVM, which the
                                  first run trains and which takes that run longer. A
                                  change of the JDK, the JVM's options or the program
                                  trains it anew. A source file is compiled as by
                                  --compile, and a program run with --docker is trained in
                                  its container, into a cache of its own. The cache is not
                                  covered by --hash. An installed jpx also trains a cache
                                  for itself then, once for each JDK, inside its own
                                  installation, and starts from it with --aot
              -J<option>          pass the option to the JVM that runs the program, as
                                  -J-Xmx512m or -J-Xlog:gc
              --help              print this help""";

    public static void main(String... arguments) throws IOException, InterruptedException {
        String[] expanded = SequencedProperties.arguments(arguments).toArray(String[]::new);
        System.exit(run(new Environment(Make.ambient(Map.of())), expanded));
    }

    public static int run(Environment environment, String... arguments)
            throws IOException, InterruptedException {
        PathPlacement placement = PathPlacement.INFERRED;
        boolean dockerized = false, pin = false, compile = false, aot = false;
        String image = null, runtime = null, checksum = null, java = null;
        int target = 0;
        List<String> jvm = new ArrayList<>();
        while (target < arguments.length && (arguments[target].startsWith("--") || arguments[target].startsWith("-J"))) {
            switch (arguments[target]) {
                case "--modular" -> placement = PathPlacement.MODULE_PATH;
                case "--docker" -> dockerized = true;
                case "--pin" -> pin = true;
                case "--compile" -> compile = true;
                case "--aot" -> aot = true;
                case "--help" -> {
                    environment.out().accept(HELP);
                    return 0;
                }
                default -> {
                    if (arguments[target].startsWith("--docker=")) {
                        dockerized = true;
                        String value = arguments[target].substring("--docker=".length());
                        image = value.isBlank() ? null : value;
                    } else if (arguments[target].startsWith("--runtime=")) {
                        String value = arguments[target].substring("--runtime=".length());
                        runtime = value.isBlank() ? null : value;
                    } else if (arguments[target].startsWith("--java=")) {
                        String value = arguments[target].substring("--java=".length());
                        java = value.isBlank() ? null : value;
                    } else if (arguments[target].startsWith("--hash=")) {
                        checksum = requireValidChecksum(arguments[target].substring("--hash=".length()));
                    } else if (arguments[target].length() > 2 && arguments[target].startsWith("-J")) {
                        jvm.add(arguments[target].substring(2));
                    } else {
                        environment.err().accept("Unknown option: " + arguments[target]);
                        environment.err().accept(HELP);
                        return 64;
                    }
                }
            }
            target++;
        }
        if (arguments.length == target) {
            environment.err().accept(HELP);
            return 64;
        }
        Path file = arguments[target].endsWith(".java") ? Path.of(arguments[target]) : null;
        Command command = file == null ? Command.parse(arguments[target]) : null;
        if (compile && file == null) {
            throw new IllegalArgumentException("--compile keeps the classes of a source file, and "
                    + arguments[target] + " is compiled already: use --aot to start it faster");
        }
        if (placement == PathPlacement.MODULE_PATH && command != null && command.name().indexOf(':') >= 0) {
            throw new IllegalArgumentException("Pure module resolution requires a module name, "
                    + "not Maven coordinates: " + command.name());
        }
        Toolchain toolchain = java == null ? null : Toolchain.ofKeys(environment.keys()).version(java);
        Jpx jpx = Jpx.ofEnvironment(environment, placement);
        SourceInfoParser parser = new SourceInfoParser(Platform.ofEnvironment(environment));
        SourceInfo source = file == null ? null : compile || aot ? jpx.identify(parser, file) : parser.identify(file);
        Installation installation = source == null ? jpx.install(command) : jpx.install(source);
        if (toolchain != null) {
            installation = installation.home(toolchain.home());
        }
        installation = installation.options(jvm).err(environment.err());
        if (checksum == null && pin) {
            checksum = installation.properties().getProperty("checksum");
        }
        if (checksum != null) {
            installation.verify(checksum);
        }
        if (source != null && (compile || aot)) {
            try {
                installation = jpx.compile(installation);
            } catch (SourceProgram.CompilationException _) {
                environment.err().accept("error: compilation failed");
                return 1;
            }
        }
        if (aot) {
            installation = installation.caches(jpx.storage().resolve("aot"));
        }
        List<String> remaining = List.of(arguments).subList(target + 1, arguments.length);
        List<String> options = new ArrayList<>();
        if (placement == PathPlacement.MODULE_PATH) {
            options.add("--modular");
        }
        if (java != null) {
            options.add("--java=" + java);
        }
        if (compile) {
            options.add("--compile");
        }
        if (aot) {
            options.add("--aot");
        }
        jvm.forEach(option -> options.add("-J" + option));
        DockerizedJava docker = null;
        if (dockerized) {
            Path workingDirectory = Path.of("").toAbsolutePath();
            docker = (image == null
                    ? new DockerizedJava(workingDirectory)
                    : new DockerizedJava(workingDirectory, image)).runtime(runtime);
            if (source != null) {
                Path root = source.root();
                if (!root.startsWith(workingDirectory)) {
                    docker = docker.mount(root, root.toString(), true);
                    installation = installation.source(source.file(source.file().toAbsolutePath().normalize()));
                }
            }
            options.add(image == null ? "--docker" : "--docker=" + image);
            if (runtime != null) {
                options.add("--runtime=" + runtime);
            }
        }
        String mainClass = command == null ? null : command.mainClass();
        if (pin) {
            environment.out().accept(String.join(" ", installation.pinned(options, mainClass, remaining)));
            environment.out().accept(String.join(" ", docker == null
                                                 ? installation.command(mainClass, remaining)
                                                 : installation.command(mainClass, remaining, docker)));
            return 0;
        }
        int code = docker == null
                ? installation.launch(mainClass, remaining)
                : installation.launch(mainClass, remaining, docker);
        Path cache = environment.path("jpx.cache", Setting.COMMAND);
        if (aot && cache != null) {
            train(cache, environment.err());
        }
        return code;
    }

    private static void train(Path cache, Consumer<String> err) throws IOException, InterruptedException {
        String modulepath = System.getProperty("jdk.module.path");
        if (modulepath == null || !cache.getFileName().toString().endsWith(".aot")) {
            throw new IllegalStateException("jenesis.jpx.cache names the .aot file of a jpx that runs from a module path"
                    + " and is set by its start script: " + cache);
        }
        Path home = Files.createTempDirectory("jpx-");
        try {
            List<String> identities = new ArrayList<>(List.of(AotCache.identity(Path.of(System.getProperty("java.home"))
                    .resolve("lib")
                    .resolve("modules"))));
            for (String folder : modulepath.split(Pattern.quote(File.pathSeparator))) {
                try (Stream<Path> files = Files.walk(Path.of(folder), 1)) {
                    for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                        identities.add(AotCache.identity(file));
                    }
                }
            }
            new AotCache(cache.getParent(),
                    cache.getFileName().toString().replaceFirst("\\.aot$", ""),
                    new Installation(home, new HashDigestFunction("SHA-256")).java(),
                    null,
                    err).train(String.join("\n", identities), List.of("-Duser.home=" + home,
                    "-p",
                    modulepath,
                    "-m",
                    "build.jenesis/" + Jpx.class.getName(),
                    "--compile",
                    Files.writeString(home.resolve("Training.java"), "void main() {}").toString()));
        } catch (IOException e) {
            err.accept("jpx: no AOT cache was created for jpx itself: " + e);
        } finally {
            clear(home);
            Files.delete(home);
        }
    }

    public Installation install(String target) throws IOException {
        return install(Command.parse(target));
    }

    private Path layout(Command command) {
        if (command.name().indexOf(':') >= 0) {
            return storage.resolve("maven");
        }
        return storage.resolve(placement == PathPlacement.MODULE_PATH ? "modular" : "modular_to_maven");
    }

    public Installation install(Command command) throws IOException {
        if (command.version() == null) {
            Installation installed = latestInstalled(command.name()).orElse(null);
            if (installed != null) {
                return installed;
            }
        } else {
            Path folder = layout(command).resolve(command.folder(command.version()));
            if (Files.isRegularFile(folder.resolve(PROPERTIES))) {
                return new Installation(folder, hashFunction);
            }
        }
        return install(layout(command), (executor, repositories) -> {
            Resolver.Resolution resolution;
            String version = command.version(), root;
            int colon = command.name().indexOf(':');
            if (colon < 0) {
                SAFE_SEGMENT.accept("module name", command.name());
                String head = "module/" + command.name();
                SequencedMap<String, String> versions = new LinkedHashMap<>();
                if (version != null) {
                    versions.put(command.name(), version);
                }
                resolution = resolvers.get("module").dependencies(executor,
                        "module",
                        repositories,
                        new LinkedHashMap<>(Map.of(command.name(), Collections.emptyNavigableSet())),
                        versions,
                        Collections.emptyNavigableMap(),
                        Map.of(),
                        DependencyScope.RUNTIME);
                root = null;
                for (String coordinate : resolution.artifacts().sequencedKeySet()) {
                    if (coordinate.equals(head) || coordinate.startsWith(head + "/")) {
                        root = coordinate;
                        break;
                    }
                }
                if (root == null) {
                    throw new IllegalStateException("Resolution did not retain a root entry for " + command.name());
                }
                if (version == null) {
                    int slash = root.lastIndexOf('/');
                    version = slash < head.length() ? null : root.substring(slash + 1);
                }
                if (version == null) {
                    throw new IllegalStateException("Cannot determine a version for " + command.name()
                            + " - specify one as " + command.name() + "@<version>");
                }
            } else {
                String groupId = command.name().substring(0, colon), artifactId = command.name().substring(colon + 1);
                SAFE_SEGMENT.accept("group", groupId);
                SAFE_SEGMENT.accept("artifact", artifactId);
                if (version == null) {
                    version = MavenDefaultVersionNegotiator.maven().get().resolve(executor,
                            MavenRepository.of(repositories.get("maven")),
                            groupId,
                            artifactId,
                            "jar",
                            null,
                            "RELEASE");
                }
                resolution = resolvers.get("maven").dependencies(executor,
                        "maven",
                        repositories,
                        new LinkedHashMap<>(Map.of(groupId + "/" + artifactId, Collections.emptyNavigableSet())),
                        new LinkedHashMap<>(Map.of(groupId + "/" + artifactId, version)),
                        Collections.emptyNavigableMap(),
                        Map.of(),
                        DependencyScope.RUNTIME);
                root = "maven/" + groupId + "/" + artifactId + "/" + version;
                if (!resolution.artifacts().containsKey(root)) {
                    throw new IllegalStateException("Resolution did not retain a root entry for " + command.name());
                }
            }
            SAFE_SEGMENT.accept("version", version);
            SequencedProperties properties = new SequencedProperties();
            properties.setProperty("name", command.name());
            properties.setProperty("version", version);
            return new Target(command.folder(version),
                    command.name(),
                    colon < 0 ? placement : PathPlacement.CLASS_PATH,
                    resolution,
                    resolution.artifacts().get(root).file(),
                    properties);
        });
    }

    public Installation install(SourceInfo source) throws IOException {
        Resolver resolver = resolvers.get("module");
        SequencedMap<String, String> versions = new LinkedHashMap<>();
        for (String prefix : Stream.concat(Stream.of("module"), resolver.managedPrefixes().stream()).toList()) {
            source.versions().forEach((key, version) -> {
                if (key.startsWith(prefix + "/")) {
                    versions.putIfAbsent(key.substring(prefix.length() + 1), version);
                }
            });
        }
        List<String> lines = new ArrayList<>(List.of(placement.toString()));
        lines.addAll(new TreeSet<>(source.imports()));
        new TreeMap<>(versions).forEach((key, version) -> lines.add(key + " " + version));
        String name = hashFunction.hash(lines);
        Path installations = storage.resolve("source"), folder = installations.resolve(name);
        if (Files.isRegularFile(folder.resolve(PROPERTIES))) {
            return new Installation(folder, hashFunction).source(source);
        }
        return install(installations, (executor, repositories) -> {
            SequencedMap<String, SequencedSet<String>> coordinates = new LinkedHashMap<>();
            source.imports().forEach(module -> coordinates.put(module, Collections.emptyNavigableSet()));
            Resolver.Resolution resolution = resolver.dependencies(executor,
                    "module",
                    repositories,
                    coordinates,
                    versions,
                    Collections.emptyNavigableMap(),
                    Map.of(),
                    DependencyScope.RUNTIME);
            List<String> modules = new ArrayList<>();
            for (String module : source.imports()) {
                Resolver.Vertex vertex = resolution.vertices().values().stream()
                        .filter(candidate -> module.equals(candidate.module()))
                        .findFirst()
                        .orElseThrow(() -> new IllegalStateException("The jar resolved for module " + module
                                + " declares no module of that name, so that " + source.file() + " cannot import it"));
                if (vertex.resolvedVersion() == null) {
                    throw new IllegalStateException("Cannot determine a version for " + module + " imported by "
                            + source.file() + " - pin one as @jenesis.pin " + module + " <version>");
                }
                modules.add(module + "@" + vertex.resolvedVersion());
            }
            SequencedProperties properties = new SequencedProperties();
            if (!modules.isEmpty()) {
                properties.setProperty("modules", String.join(",", modules));
            }
            return new Target(name, null, placement, resolution, null, properties);
        }).source(source);
    }

    public SourceInfo identify(SourceInfoParser parser, Path file) throws IOException {
        return program(file).identify(parser, file);
    }

    public Installation compile(Installation installation) throws IOException, InterruptedException {
        return installation.classes(program(installation.source().file()).compile(installation));
    }

    private SourceProgram program(Path file) {
        return new SourceProgram(storage.resolve("program")
                .resolve(hashFunction.hash(List.of(file.toAbsolutePath().normalize().toString()))), hashFunction);
    }

    private Installation install(Path installations, Resolving resolving) throws IOException {
        Path staging = Files.createTempDirectory(Files.createDirectories(installations), "staging-");
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Map<String, Repository> repositories = new LinkedHashMap<>();
            this.repositories.forEach((name, repository) -> repositories.put(name, repository.spilled(staging)));
            Target target = resolving.resolve(executor, repositories);
            Installation installation = new Installation(installations.resolve(target.folder()), hashFunction);
            if (!Files.isRegularFile(installation.folder().resolve(PROPERTIES))) {
                try (FileChannel channel = FileChannel.open(installations.resolve(target.folder() + ".lock"),
                        StandardOpenOption.CREATE,
                        StandardOpenOption.WRITE); FileLock _ = channel.lock()) {
                    if (!Files.isRegularFile(installation.folder().resolve(PROPERTIES))) {
                        materialize(target, staging, installation);
                    }
                }
            }
            return installation;
        } finally {
            if (Files.exists(staging)) {
                clear(staging);
                Files.delete(staging);
            }
        }
    }

    private void materialize(Target target, Path staging, Installation installation) throws IOException {
        Path folder = installation.folder();
        if (Files.exists(folder)) {
            clear(folder);
            Files.delete(folder);
        }
        Files.move(staging, folder);
        Path root = target.root();
        if (root != null && root.startsWith(staging)) {
            root = folder.resolve(root.getFileName());
        }
        SequencedMap<String, Path> jars = new TreeMap<>();
        SequencedMap<String, String> tokens = new LinkedHashMap<>(), names = new LinkedHashMap<>();
        SequencedMap<Path, String> renamed = new LinkedHashMap<>();
        for (Map.Entry<String, Resolver.Resolved> entry : target.resolution().artifacts().entrySet()) {
            String dependency = entry.getKey();
            Path file = entry.getValue().file();
            Path source = file.startsWith(staging) ? folder.resolve(file.getFileName()) : file;
            String coordinate = dependency.substring(dependency.indexOf('/') + 1);
            String name = renamed.get(source);
            if (name == null) {
                ModuleDescriptor identity = PathPlacement.moduleDescriptor(source);
                name = identity == null
                        ? PathPlacement.fileName(coordinate)
                        : PathPlacement.fileName(coordinate, identity.name(), true);
                Path jar = folder.resolve(name);
                if (jars.putIfAbsent(name, jar) != null) {
                    throw new IllegalStateException(dependency
                            + " and another artifact are both installed as "
                            + name
                            + " within "
                            + folder.getFileName());
                }
                if (!source.equals(jar)) {
                    if (source.startsWith(folder)) {
                        Files.move(source, jar, StandardCopyOption.REPLACE_EXISTING);
                    } else {
                        BuildStep.linkOrCopy(jar, source);
                    }
                }
                renamed.put(source, name);
                if (source.equals(root)) {
                    root = jar;
                }
            } else if (source.equals(root)) {
                root = folder.resolve(name);
            }
            names.putIfAbsent(dependency, name);
            int last = coordinate.lastIndexOf('/');
            if (last > 0) {
                tokens.putIfAbsent(coordinate.substring(0, last), dependency);
            }
        }
        root = rename(jars, tokens, names, folder, root);
        SequencedProperties properties = target.properties();
        ModuleGraph graph = new ModuleGraph();
        if (root == null) {
            graph.unnamed();
        } else {
            ModuleDescriptor descriptor = PathPlacement.moduleDescriptor(root);
            if (target.placement() != PathPlacement.CLASS_PATH
                    && (descriptor == null || !descriptor.name().equals(target.name()))) {
                throw new IllegalStateException("The jar resolved for module " + target.name() + " is named "
                        + (descriptor == null ? "nothing" : descriptor.name())
                        + " - the repository mapping appears stale");
            }
            String mainClass = descriptor == null || descriptor.mainClass().isEmpty()
                    ? PathPlacement.mainClass(root)
                    : descriptor.mainClass().get();
            if (mainClass != null) {
                properties.setProperty("mainClass", mainClass);
            }
            if (target.placement().modular() && descriptor != null) {
                properties.setProperty("mainModule", descriptor.name());
            }
        }
        List<String> modulepath = new ArrayList<>(), classpath = new ArrayList<>();
        SequencedMap<String, Boolean> placed = new LinkedHashMap<>();
        for (Map.Entry<String, Path> entry : jars.entrySet()) {
            boolean module = graph.place(target.placement(), folder.resolve(entry.getKey()));
            (module ? modulepath : classpath).add(entry.getKey());
            placed.put(entry.getKey(), module);
        }
        for (String token : root == null ? Collections.<String>emptyNavigableSet() : PathPlacement.nativeAccess(root)) {
            int slash = token.indexOf('/');
            String name = null;
            if (slash < 0) {
                for (String candidate : jars.sequencedKeySet()) {
                    ModuleDescriptor named = PathPlacement.moduleDescriptor(folder.resolve(candidate));
                    if (name == null && named != null && named.name().equals(token)) {
                        name = candidate;
                    }
                }
            } else {
                String dependency = tokens.get(token.indexOf('/', slash + 1) < 0
                        ? "maven/" + token
                        : token.substring(slash + 1));
                name = dependency == null ? null : names.get(dependency);
            }
            if (name != null && placed.containsKey(name)) {
                graph.enableNativeAccess(folder.resolve(name), placed.get(name));
            }
        }
        if (!modulepath.isEmpty()) {
            properties.setProperty("modulepath", String.join(",", modulepath));
        }
        graph.store(properties);
        if (!classpath.isEmpty()) {
            properties.setProperty("classpath", String.join(",", classpath));
        }
        properties.setProperty("checksum", hashFunction.encoded(installation.checksum(jars.sequencedKeySet())));
        Path temporary = Files.createTempFile(folder, PROPERTIES, ".tmp");
        properties.store(temporary);
        Files.move(temporary, folder.resolve(PROPERTIES), StandardCopyOption.ATOMIC_MOVE);
    }

    private static Path rename(SequencedMap<String, Path> jars,
                               SequencedMap<String, String> tokens,
                               SequencedMap<String, String> names,
                               Path folder,
                               Path root) throws IOException {
        SequencedMap<String, String> aliased = new LinkedHashMap<>();
        for (Map.Entry<String, Path> entry : jars.entrySet()) {
            String origin = entry.getKey();
            for (Map.Entry<String, String> declaration : PathPlacement.aliases(entry.getValue()).entrySet()) {
                String alias = declaration.getKey(), dependency = tokens.get(declaration.getValue());
                if (dependency == null || !jars.containsKey(names.get(dependency))) {
                    throw new IllegalStateException(origin
                            + " aliases "
                            + alias
                            + " to "
                            + declaration.getValue()
                            + ", which this installation does not contain");
                }
                String previous = aliased.putIfAbsent(alias, dependency);
                if (previous != null && !previous.equals(dependency)) {
                    throw new IllegalStateException("Module alias "
                            + alias
                            + " is declared for "
                            + previous
                            + " and for "
                            + dependency
                            + " within "
                            + folder.getFileName());
                }
            }
        }
        SequencedMap<String, String> owners = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : aliased.entrySet()) {
            String alias = entry.getKey(), dependency = entry.getValue();
            String previous = owners.putIfAbsent(dependency, alias);
            if (previous != null) {
                throw new IllegalStateException(dependency
                        + " is aliased as both "
                        + previous
                        + " and "
                        + alias
                        + " - a jar can carry only one module name");
            }
            String coordinate = dependency.substring(dependency.indexOf('/') + 1);
            String name = PathPlacement.fileName(coordinate, alias, false);
            if (jars.containsKey(name)) {
                throw new IllegalStateException("Module alias "
                        + alias
                        + " collides with "
                        + name
                        + " within "
                        + folder.getFileName()
                        + " - require it directly");
            }
            Path source = folder.resolve(names.get(dependency)), target = folder.resolve(name);
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            jars.remove(names.get(dependency));
            jars.put(name, target);
            names.put(dependency, name);
            PathPlacement.aliased(target, alias, dependency);
            Files.writeString(PathPlacement.declaration(target), alias);
            if (source.equals(root)) {
                root = target;
            }
        }
        return root;
    }

    public Optional<Installation> latestInstalled(String name) throws IOException {
        Path root = layout(new Command(name, null, null));
        if (!Files.isDirectory(root)) {
            return Optional.empty();
        }
        String prefix = new Command(name, null, null).folder("");
        Path latest = null;
        FileTime time = null;
        try (DirectoryStream<Path> folders = Files.newDirectoryStream(root)) {
            for (Path folder : folders) {
                if (!folder.getFileName().toString().startsWith(prefix) || !Files.isRegularFile(folder.resolve(PROPERTIES))) {
                    continue;
                }
                FileTime candidate = Files.getLastModifiedTime(folder.resolve(PROPERTIES));
                if (time == null || candidate.compareTo(time) > 0) {
                    latest = folder;
                    time = candidate;
                }
            }
        }
        return latest == null ? Optional.empty() : Optional.of(new Installation(latest, hashFunction));
    }

    static void clear(Path folder) throws IOException {
        Files.walkFileTree(folder, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException exception) throws IOException {
                if (exception != null) {
                    throw exception;
                }
                if (!directory.equals(folder)) {
                    Files.delete(directory);
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static String requireValidChecksum(String checksum) {
        String normalized = checksum.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("sha-256/")) {
            normalized = normalized.substring("sha-256/".length());
        }
        if (normalized.length() < MINIMUM_CHECKSUM_LENGTH) {
            throw new IllegalArgumentException("A checksum requires at least " + MINIMUM_CHECKSUM_LENGTH
                    + " hex characters to remain secure, but got " + normalized.length() + ": " + normalized);
        }
        if (!normalized.chars().allMatch(character -> character >= '0' && character <= '9'
                || character >= 'a' && character <= 'f')) {
            throw new IllegalArgumentException("Not a hexadecimal checksum: " + normalized);
        }
        return normalized;
    }
}
