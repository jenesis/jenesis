package build.jenesis.test;

import module java.base;
import module jdk.httpserver;
import module org.junit.jupiter.api;
import build.jenesis.Environment;
import build.jenesis.HashDigestFunction;
import build.jenesis.Jpx;
import build.jenesis.ModuleGraph;
import build.jenesis.PathPlacement;
import build.jenesis.Platform;
import build.jenesis.Repository;
import build.jenesis.RepositoryItem;
import build.jenesis.Resolver;
import build.jenesis.SequencedProperties;
import build.jenesis.docker.DockerizedJava;
import build.jenesis.maven.MavenDefaultRepository;
import build.jenesis.maven.MavenModuleResolver;
import build.jenesis.maven.MavenPomResolver;
import build.jenesis.module.JenesisModuleRepository;
import build.jenesis.module.ModularJarResolver;
import build.jenesis.module.SourceInfo;
import build.jenesis.module.SourceInfoParser;
import java.util.jar.Attributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class JpxTest {

    private static final String LIB_SOURCE = """
            package toollib;
            public class Lib {
                public static String value() {
                    return "from-lib";
                }
                public static void main(String[] arguments) throws Exception {
                    java.nio.file.Files.writeString(java.nio.file.Path.of(arguments[0]), value());
                    System.exit(9);
                }
            }
            """;

    private static final String MAIN_SOURCE = """
            package toolmain;
            public class Main {
                public static void main(String[] arguments) throws Exception {
                    java.nio.file.Files.writeString(java.nio.file.Path.of(arguments[0]), toollib.Lib.value());
                    System.exit(7);
                }
            }
            """;

    private static final String PLAIN_SOURCE = """
            package plaintool;
            public class Main {
                public static void main(String[] arguments) throws Exception {
                    java.nio.file.Files.writeString(java.nio.file.Path.of(arguments[0]), "plain");
                    System.exit(5);
                }
            }
            """;

    private static final String COMPACT_SOURCE = """
            import module tool.main;
            import module tool.lib;

            /**%s*/
            void main(String[] arguments) throws Exception {
                Files.writeString(Path.of(arguments[0]), "compact " + Lib.value());
                System.exit(3);
            }
            """;

    @TempDir
    private Path storage;

    @TempDir
    private Path mavenRepoFolder;

    @TempDir
    private Path jenesisRepoFolder;

    @TempDir
    private Path work;

    private Path libJar, toolJar, plainJar;

    private int counter;

    @BeforeEach
    public void setUp() throws IOException {
        Path libClasses = compile("toollib/Lib.java", LIB_SOURCE);
        libJar = jar("tool-lib-1.0.jar", ClassFile.of().buildModule(ModuleAttribute.of(
                ModuleDesc.of("tool.lib"),
                builder -> {
                    builder.moduleVersion("1.0");
                    builder.requires(ModuleRequireInfo.of(ModuleDesc.of("java.base"), 0, null));
                    builder.exports(ModuleExportInfo.of(PackageDesc.of("toollib"), 0));
                })), null, libClasses);
        toolJar = jar("tool-main-1.0.jar",
                ClassFile.of().buildModule(ModuleAttribute.of(
                        ModuleDesc.of("tool.main"),
                        builder -> {
                            builder.moduleVersion("1.0");
                            builder.requires(ModuleRequireInfo.of(ModuleDesc.of("java.base"), 0, null));
                            builder.requires(ModuleRequireInfo.of(ModuleDesc.of("tool.lib"), 0, "1.0"));
                        }),
                classBuilder -> classBuilder.with(ModuleMainClassAttribute.of(ClassDesc.of("toolmain.Main")))),
                null,
                compile("toolmain/Main.java", MAIN_SOURCE, libClasses));
        plainJar = jar("plain-tool.jar", null, "plaintool.Main", compile("plaintool/Main.java", PLAIN_SOURCE));
    }

    @Test
    public void installs_and_launches_maven_coordinates() throws IOException, InterruptedException {
        addMavenTool();
        Jpx jpx = jpx();

        Jpx.Installation installation = jpx.install("org.example:tool-main@1.0");

        assertThat(installation.folder().getFileName().toString()).isEqualTo("org.example--tool-main@1.0");
        SequencedProperties properties = installation.properties();
        assertThat(properties.getProperty("name")).isEqualTo("org.example:tool-main");
        assertThat(properties.getProperty("version")).isEqualTo("1.0");
        assertThat(properties.getProperty("mainModule"))
                .as("a coordinate names an artifact, not a module, so the run has no main module")
                .isNull();
        assertThat(properties.getProperty("mainClass")).isEqualTo("toolmain.Main");
        assertThat(properties.getProperty("classpath"))
                .as("coordinates run on the class path in full, modular jars included")
                .isEqualTo("tool.lib-1.0.jar,tool.main-1.0.jar");
        assertThat(properties.getProperty("modulepath")).isNull();
        assertThat(properties.getProperty(ModuleGraph.JAVA_OPTIONS))
                .as("nothing is on the module path, so nothing has to be added to the graph")
                .isNull();
        assertThat(properties.getProperty("checksum")).startsWith("SHA-256/");

        Path marker = work.resolve("marker.txt");
        assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(7);
        assertThat(marker).hasContent("from-lib");
    }

    @Test
    public void resolves_latest_release_without_version() throws IOException, InterruptedException {
        addPlainTool("2.0");
        addMavenMetadata("plain-tool", "2.0", "1.0", "2.0");
        Jpx jpx = jpx();

        Jpx.Installation installation = jpx.install("org.example:plain-tool");

        assertThat(installation.folder().getFileName().toString()).isEqualTo("org.example--plain-tool@2.0");
        SequencedProperties properties = installation.properties();
        assertThat(properties.getProperty("mainModule")).isNull();
        assertThat(properties.getProperty("mainClass")).isEqualTo("plaintool.Main");
        assertThat(properties.getProperty("classpath")).isEqualTo("org.example~plain-tool~2.0.jar");

        Path marker = work.resolve("marker.txt");
        assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(5);
        assertThat(marker).hasContent("plain");
    }

    @Test
    public void installs_and_launches_module_name() throws IOException, InterruptedException {
        addMavenTool();
        addDiscoveryPom(null);
        Jpx jpx = jpx();

        Jpx.Installation installation = jpx.install("tool.main");

        assertThat(installation.folder().getFileName().toString()).isEqualTo("tool.main@1.0");
        SequencedProperties properties = installation.properties();
        assertThat(properties.getProperty("mainModule")).isEqualTo("tool.main");
        assertThat(properties.getProperty("modulepath")).isEqualTo("tool.lib-1.0.jar,tool.main-1.0.jar");

        Path marker = work.resolve("marker.txt");
        assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(7);
        assertThat(marker).hasContent("from-lib");
    }

    @Test
    public void grants_the_native_access_the_launched_program_names() throws IOException, InterruptedException {
        Path named = work.resolve("named.jar");
        try (JarFile source = new JarFile(toolJar.toFile())) {
            Manifest manifest = new Manifest();
            manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
            manifest.getMainAttributes().putValue(PathPlacement.NATIVE_ACCESS, "tool.lib");
            try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(named), manifest)) {
                for (JarEntry entry : Collections.list(source.entries())) {
                    output.putNextEntry(new JarEntry(entry.getName()));
                    try (InputStream input = source.getInputStream(entry)) {
                        input.transferTo(output);
                    }
                    output.closeEntry();
                }
            }
        }
        Files.move(named, toolJar, StandardCopyOption.REPLACE_EXISTING);
        addMavenTool();
        addDiscoveryPom(null);

        Jpx.Installation installation = jpx().install("tool.main");

        assertThat(installation.properties().getProperty(ModuleGraph.JAVA_OPTIONS))
                .as("the program that runs names what it needs, and a dependency's own names are not read")
                .isEqualTo("--enable-native-access=tool.lib");
        Path marker = work.resolve("marker.txt");
        assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(7);
    }

    @Test
    public void module_name_infers_the_placement_of_every_jar() throws IOException, InterruptedException {
        addMavenTool();
        addPlainTool("1.0");
        addDiscoveryPom(null, true);
        Jpx jpx = jpx();

        Jpx.Installation installation = jpx.install("tool.main");

        SequencedProperties properties = installation.properties();
        assertThat(properties.getProperty("mainModule")).isEqualTo("tool.main");
        assertThat(properties.getProperty("modulepath")).isEqualTo("tool.lib-1.0.jar,tool.main-1.0.jar");
        assertThat(properties.getProperty("classpath"))
                .as("a module name infers the placement jar by jar, so a plain dependency stays unnamed")
                .isEqualTo("org.example~plain-tool~1.0.jar");

        Path marker = work.resolve("marker.txt");
        assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(7);
        assertThat(marker).hasContent("from-lib");
    }

    @Test
    public void module_placement_takes_every_jar_onto_the_module_path() throws IOException, InterruptedException {
        addMavenTool();
        addDiscoveryPom(null);
        Jpx jpx = jpx(PathPlacement.MODULE_PATH);

        Jpx.Installation installation = jpx.install("tool.main");

        SequencedProperties properties = installation.properties();
        assertThat(properties.getProperty("mainModule")).isEqualTo("tool.main");
        assertThat(properties.getProperty("modulepath"))
                .as("a placement that names the module path takes the closure there, jar by jar")
                .isEqualTo("tool.lib-1.0.jar,tool.main-1.0.jar");
        assertThat(properties.getProperty("classpath")).isNull();

        Path marker = work.resolve("marker.txt");
        assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(7);
        assertThat(marker).hasContent("from-lib");
    }

    @Test
    public void coordinates_run_on_the_class_path_whatever_the_placement() throws IOException {
        addMavenTool();
        Jpx jpx = jpx(PathPlacement.MODULE_PATH);

        Jpx.Installation installation = jpx.install("org.example:tool-main@1.0");

        SequencedProperties properties = installation.properties();
        assertThat(properties.getProperty("classpath"))
                .as("coordinates name an artifact rather than a module, module path or not")
                .isEqualTo("tool.lib-1.0.jar,tool.main-1.0.jar");
        assertThat(properties.getProperty("modulepath")).isNull();
        assertThat(properties.getProperty("mainModule")).isNull();
    }

    @Test
    public void installs_and_launches_pure_modular() throws IOException, InterruptedException {
        addModularJars(true);
        Jpx jpx = modularJpx();

        Jpx.Installation installation = jpx.install("tool.main@1.0");

        assertThat(installation.folder().getFileName().toString()).isEqualTo("tool.main@1.0");
        SequencedProperties properties = installation.properties();
        assertThat(properties.getProperty("mainModule")).isEqualTo("tool.main");
        assertThat(properties.getProperty("modulepath")).isEqualTo("tool.lib-1.0.jar,tool.main-1.0.jar");
        assertThat(properties.getProperty(ModuleGraph.JAVA_OPTIONS)).isNull();

        Path marker = work.resolve("marker.txt");
        assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(7);
        assertThat(marker).hasContent("from-lib");
    }

    @Test
    public void pure_modular_uses_declared_version_without_pin() throws IOException {
        addModularJars(false);
        Jpx jpx = modularJpx();

        Jpx.Installation installation = jpx.install("tool.main");

        assertThat(installation.folder().getFileName().toString()).isEqualTo("tool.main@1.0");
    }

    @Test
    public void prefers_latest_installed_without_version() throws IOException {
        addPlainTool("1.0");
        addPlainTool("2.0");
        Jpx jpx = jpx();
        Path older = jpx.install("org.example:plain-tool@2.0").folder();
        Path newer = jpx.install("org.example:plain-tool@1.0").folder();
        Files.setLastModifiedTime(newer.resolve(Jpx.PROPERTIES), FileTime.from(Instant.now().plusSeconds(60)));
        Repository offline = (_, coordinate, _) -> {
            throw new IOException("Offline, but fetched: " + coordinate);
        };
        Jpx offlineJpx = new Jpx(storage,
                Map.of("maven", offline, "module", offline),
                Map.of("maven", MavenPomResolver.ofEnvironment(Environment.NONE)),
                new HashDigestFunction("SHA-256"),
                PathPlacement.INFERRED);

        assertThat(offlineJpx.install("org.example:plain-tool").folder()).isEqualTo(newer);
        assertThat(older).isNotEqualTo(newer);
    }

    @Test
    public void installs_without_local_maven_repository() throws IOException, InterruptedException {
        addMavenTool();
        Repository streaming = new MavenDefaultRepository(mavenRepoFolder.toUri(), null, Map.of(), null);
        Jpx jpx = new Jpx(storage,
                Map.of("maven", streaming),
                Map.of("maven", MavenPomResolver.ofEnvironment(Environment.NONE)),
                new HashDigestFunction("SHA-256"),
                PathPlacement.INFERRED);

        Jpx.Installation installation = jpx.install("org.example:tool-main@1.0");

        assertThat(installation.properties().getProperty("classpath")).isEqualTo("tool.lib-1.0.jar,tool.main-1.0.jar");
        try (Stream<Path> entries = Files.list(storage)) {
            assertThat(entries.filter(entry -> entry.getFileName().toString().startsWith("staging-"))).isEmpty();
        }
        Path marker = work.resolve("marker.txt");
        assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(7);
        assertThat(marker).hasContent("from-lib");
    }

    @Test
    public void redoes_broken_installation() throws IOException, InterruptedException {
        addMavenTool();
        Jpx jpx = jpx();
        Jpx.Installation installation = jpx.install("org.example:tool-main@1.0");
        Files.delete(installation.folder().resolve(Jpx.PROPERTIES));

        assertThat(jpx.install("org.example:tool-main@1.0")).isEqualTo(installation);
        assertThat(installation.folder().resolve(Jpx.PROPERTIES)).isRegularFile();

        Path marker = work.resolve("marker.txt");
        assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(7);
    }

    @Test
    public void verifies_checksum_prefix_and_rejects_mismatch() throws IOException {
        addMavenTool();
        Jpx jpx = jpx();
        Jpx.Installation installation = jpx.install("org.example:tool-main@1.0");
        String checksum = installation.properties()
                .getProperty("checksum")
                .substring("SHA-256/".length());

        assertThat(jpx.install("org.example:tool-main@1.0").verify(checksum.substring(0, 32)))
                .isEqualTo(installation);
        assertThatThrownBy(() -> installation.verify("0".repeat(32)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Checksum mismatch");
    }

    @Test
    public void rejects_insecure_or_malformed_checksum() throws IOException {
        addPlainTool("1.0");
        Jpx.Installation installation = jpx().install("org.example:plain-tool@1.0");

        assertThatThrownBy(() -> installation.verify("0".repeat(31)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least 32 hex characters");
        assertThatThrownBy(() -> installation.verify("x".repeat(32)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Not a hexadecimal checksum");
    }

    @Test
    @EnabledIf("dockerAvailable")
    public void launches_in_docker() throws IOException, InterruptedException {
        addMavenTool();
        Jpx jpx = jpx();
        Jpx.Installation installation = jpx.install("org.example:tool-main@1.0");

        Path marker = work.resolve("marker.txt");
        assertThat(installation.launch(null, List.of(marker.toString()), new DockerizedJava(work))).isEqualTo(7);
        assertThat(marker).hasContent("from-lib");
    }

    static boolean dockerAvailable() {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
            return false;
        }
        try {
            Process process = new ProcessBuilder("docker", "info")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            return process.waitFor() == 0;
        } catch (IOException | InterruptedException _) {
            return false;
        }
    }

    @Test
    public void placement_selects_the_default_wiring() {
        assertThat(new Jpx(PathPlacement.INFERRED).storage())
                .as("the placement-only constructor is the command line's, so it installs under the home folder")
                .isEqualTo(Path.of(System.getProperty("user.home")).resolve(".jenesis").resolve("jpx"));
        assertThat(new Jpx(PathPlacement.INFERRED).resolvers().get("module"))
                .isInstanceOf(MavenModuleResolver.class);
        assertThat(new Jpx(PathPlacement.MODULE_PATH).resolvers().get("module"))
                .as("a module path throughout is resolved over module descriptors")
                .isInstanceOf(ModularJarResolver.class);
    }

    @Test
    public void installs_without_main_class_and_launches_an_override() throws IOException, InterruptedException {
        addMavenTool();
        Jpx jpx = jpx();

        Jpx.Installation installation = jpx.install("org.example:tool-lib@1.0");
        assertThat(installation.properties().getProperty("mainClass")).isNull();
        assertThatThrownBy(() -> installation.launch(List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No main class");

        Jpx.Command command = Jpx.Command.parse("org.example:tool-lib@1.0/toollib.Lib");
        assertThat(command.name()).isEqualTo("org.example:tool-lib");
        assertThat(command.version()).isEqualTo("1.0");
        assertThat(command.mainClass()).isEqualTo("toollib.Lib");
        Path marker = work.resolve("marker.txt");
        assertThat(installation.launch(command.mainClass(), List.of(marker.toString()))).isEqualTo(9);
        assertThat(marker).hasContent("from-lib");
    }

    @Test
    public void installs_modular_without_materializing_repository() throws IOException, InterruptedException {
        addModularJars(true);
        Repository streaming = streaming(JenesisModuleRepository.ofEnvironment(Environment.NONE, jenesisRepoFolder.toUri()));
        Jpx jpx = new Jpx(storage,
                Map.of("module", streaming),
                Map.of("module", ModularJarResolver.ofEnvironment(Environment.NONE, false)),
                new HashDigestFunction("SHA-256"),
                PathPlacement.MODULE_PATH);

        Jpx.Installation installation = jpx.install("tool.main@1.0");

        assertThat(installation.properties().getProperty("modulepath")).isNotNull();
        try (Stream<Path> entries = Files.list(storage)) {
            assertThat(entries.filter(entry -> entry.getFileName().toString().startsWith("staging-"))).isEmpty();
        }
        Path marker = work.resolve("marker.txt");
        assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(7);
        assertThat(marker).hasContent("from-lib");
    }

    @Test
    public void a_layout_keeps_its_own_installations() throws IOException, InterruptedException {
        addMavenTool();
        addPlainTool("1.0");
        addDiscoveryPom(null);

        Jpx.Installation named = jpx().install("tool.main");
        Jpx.Installation modular = jpx(PathPlacement.MODULE_PATH).install("tool.main");
        Jpx.Installation coordinate = jpx().install("org.example:tool-main@1.0");

        assertThat(named.folder().getParent().getFileName()).hasToString("modular_to_maven");
        assertThat(modular.folder().getParent().getFileName())
                .as("a module resolved over descriptors is not the one resolved over poms")
                .hasToString("modular");
        assertThat(coordinate.folder().getParent().getFileName())
                .as("a coordinate names an artifact, not a module, and installs apart")
                .hasToString("maven");
        assertThat(modular.properties().getProperty("modulepath"))
                .isNotEqualTo(named.properties().getProperty("classpath"));
    }

    @Test
    public void skips_materialization_when_installation_appears_during_resolution() throws IOException {
        addMavenTool();
        Path folder = storage.resolve("maven").resolve("org.example--tool-main@1.0");
        Repository mavenRepository = new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null);
        Resolver delegate = MavenPomResolver.ofEnvironment(Environment.NONE);
        Resolver racing = (executor, prefix, repositories, coordinates, versions, managedExclusions, scopes, scope) -> {
            Files.createDirectories(folder);
            Files.writeString(folder.resolve(Jpx.PROPERTIES), "name=SENTINEL\n");
            return delegate.dependencies(executor, prefix, repositories, coordinates, versions, managedExclusions, scopes, scope);
        };
        Jpx jpx = new Jpx(storage,
                Map.of("maven", mavenRepository),
                Map.of("maven", racing),
                new HashDigestFunction("SHA-256"),
                PathPlacement.INFERRED);

        Jpx.Installation installation = jpx.install("org.example:tool-main@1.0");

        assertThat(installation.folder()).isEqualTo(folder);
        assertThat(installation.properties().getProperty("name")).isEqualTo("SENTINEL");
        try (Stream<Path> entries = Files.list(storage.resolve("maven"))) {
            assertThat(entries.filter(entry -> entry.getFileName().toString().startsWith("staging-"))).isEmpty();
        }
    }

    @Test
    public void spill_deletes_temporary_and_rethrows_on_failure() throws IOException {
        Path folder = Files.createDirectories(work.resolve("spill-failure"));
        Path target = folder.resolve("failing.jar");
        RepositoryItem failing = () -> {
            throw new IOException("boom");
        };

        assertThatThrownBy(() -> failing.spill(target))
                .isInstanceOf(IOException.class)
                .hasMessage("boom");
        assertThat(target).doesNotExist();
        try (Stream<Path> entries = Files.list(folder)) {
            assertThat(entries).isEmpty();
        }
    }

    @Test
    public void docker_launch_mounts_installation_read_only_and_forwards_java_arguments()
            throws IOException, InterruptedException {
        addMavenTool();
        Jpx jpx = jpx();
        Jpx.Installation installation = jpx.install("org.example:tool-main@1.0");
        RecordingDocker docker = new RecordingDocker(work);

        int code = installation.launch(null, List.of("argument"), docker);

        assertThat(code).isEqualTo(42);
        assertThat(docker.host).isEqualTo(installation.folder());
        assertThat(docker.container).isEqualTo(installation.folder().toString());
        assertThat(docker.readOnly).isTrue();
        assertThat(docker.javaArgs.getFirst())
                .as("the paths travel as an @-file, written inside the mounted installation so the container reads"
                        + " it at the same path")
                .startsWith("@" + installation.folder().resolve("jpx."))
                .endsWith(".args");
        assertThat(docker.javaArgs)
                .as("a coordinate runs on the class path, so its main class is named directly")
                .containsSubsequence("toolmain.Main", "argument");
        assertThat(docker.javaArgs).doesNotContain("-m", "--add-modules", "-p", "-cp");
        try (Stream<Path> entries = Files.list(installation.folder())) {
            assertThat(entries.filter(entry -> entry.getFileName().toString().endsWith(".args")))
                    .as("the argument file is a temporary one, removed once the launch returned")
                    .isEmpty();
        }
    }

    @Test
    public void java_arguments_splice_the_stored_java_options() throws IOException {
        Path folder = Files.createDirectories(work.resolve("crafted@1.0"));
        SequencedProperties properties = new SequencedProperties();
        properties.setProperty("mainModule", "tool.main");
        properties.setProperty("mainClass", "toolmain.Main");
        properties.setProperty("modulepath", "tool-main.jar");
        properties.setProperty(ModuleGraph.JAVA_OPTIONS,
                "--add-modules=ALL-MODULE-PATH --add-reads=tool.main=ALL-UNNAMED");
        properties.setProperty("classpath", "legacy.jar");
        properties.store(folder.resolve(Jpx.PROPERTIES));
        Jpx.Installation installation = new Jpx.Installation(folder, new HashDigestFunction("SHA-256"));

        List<String> arguments = installation.javaArguments(null, List.of("run"), folder.resolve("jpx.args"));

        assertThat(arguments)
                .as("the installation carries ready-made options"
                        + ", so the launch splices them without interpreting them")
                .containsSubsequence(
                        "@" + folder.resolve("jpx.args"),
                        "--add-modules=ALL-MODULE-PATH",
                        "--add-reads=tool.main=ALL-UNNAMED",
                        "-m", "tool.main/toolmain.Main",
                        "run");
        assertThat(folder.resolve("jpx.args"))
                .as("both paths are in the file rather than on the command line")
                .content()
                .contains("-p", folder.resolve("tool-main.jar").toString().replace("\\", "\\\\"),
                        "-cp", folder.resolve("legacy.jar").toString().replace("\\", "\\\\"));
    }

    @Test
    public void command_spells_out_the_paths_instead_of_writing_an_argument_file() throws IOException {
        Path folder = Files.createDirectories(work.resolve("crafted@1.0"));
        SequencedProperties properties = new SequencedProperties();
        properties.setProperty("mainModule", "tool.main");
        properties.setProperty("mainClass", "toolmain.Main");
        properties.setProperty("modulepath", "tool-main.jar");
        properties.setProperty("classpath", "legacy.jar");
        properties.store(folder.resolve(Jpx.PROPERTIES));
        Jpx.Installation installation = new Jpx.Installation(folder, new HashDigestFunction("SHA-256"));

        List<String> command = installation.command(List.of("run"));

        assertThat(command.getFirst())
                .as("a printed command names the JVM that would run it")
                .isEqualTo(Path.of(System.getProperty("java.home"),
                        "bin",
                        File.separatorChar == '\\' ? "java.exe" : "java").toString());
        assertThat(command)
                .as("a command that is only printed cannot lean on a temporary argument file")
                .containsSubsequence(
                        "-p", folder.resolve("tool-main.jar").toString(),
                        "-cp", folder.resolve("legacy.jar").toString(),
                        "-m", "tool.main/toolmain.Main",
                        "run");
        try (Stream<Path> entries = Files.list(folder)) {
            assertThat(entries.filter(entry -> entry.getFileName().toString().endsWith(".args")))
                    .as("nothing is written for a command that is not run")
                    .isEmpty();
        }
    }

    @Test
    public void command_runs_the_java_of_the_jdk_the_installation_names() throws IOException {
        Path folder = Files.createDirectories(work.resolve("crafted@1.0"));
        SequencedProperties properties = new SequencedProperties();
        properties.setProperty("mainClass", "toolmain.Main");
        properties.store(folder.resolve(Jpx.PROPERTIES));
        Path home = work.resolve("jdk");

        List<String> command = new Jpx.Installation(folder, new HashDigestFunction("SHA-256"))
                .home(home)
                .command(List.of("run"));

        assertThat(command.getFirst())
                .as("--java selects the JDK a program runs on, in place of the one running jpx")
                .isEqualTo(home.resolve("bin").resolve(File.separatorChar == '\\' ? "java.exe" : "java").toString());
    }

    @Test
    public void command_hands_its_jvm_options_to_the_java_that_runs_the_program() throws IOException {
        Path folder = Files.createDirectories(work.resolve("crafted@1.0"));
        SequencedProperties properties = new SequencedProperties();
        properties.setProperty("mainClass", "toolmain.Main");
        properties.store(folder.resolve(Jpx.PROPERTIES));

        List<String> command = new Jpx.Installation(folder, new HashDigestFunction("SHA-256"))
                .options(List.of("-Xmx64m"))
                .command(List.of("run"));

        assertThat(command.subList(1, command.size())).containsExactly("-Xmx64m", "toolmain.Main", "run");
    }

    @Test
    public void refuses_a_j_that_names_no_option() throws IOException, InterruptedException {
        List<String> errors = new ArrayList<>();
        assertThat(Jpx.run(Environment.NONE.err(errors::add), "-J", "org.example:tool-main")).isEqualTo(64);
        assertThat(errors).first().isEqualTo("Unknown option: -J");
    }

    @Test
    public void docker_command_mounts_the_jdk_the_installation_names() throws IOException, InterruptedException {
        addMavenTool();
        Path home = work.resolve("jdk");
        Jpx.Installation installation = jpx().install("org.example:tool-main@1.0").home(home);
        RecordingDocker docker = new RecordingDocker(work);

        installation.command(null, List.of("argument"), docker);

        assertThat(docker.home).isEqualTo(home);
    }

    @Test
    public void docker_command_mounts_the_installation_and_spells_out_the_paths()
            throws IOException, InterruptedException {
        addMavenTool();
        Jpx.Installation installation = jpx().install("org.example:tool-main@1.0");
        RecordingDocker docker = new RecordingDocker(work);

        List<String> command = installation.command(null, List.of("argument"), docker);

        assertThat(docker.host).isEqualTo(installation.folder());
        assertThat(docker.readOnly).isTrue();
        assertThat(command).startsWith("docker", "run", "recording-image");
        assertThat(docker.javaArgs).containsSubsequence("-cp", "toolmain.Main", "argument");
        try (Stream<Path> entries = Files.list(installation.folder())) {
            assertThat(entries.filter(entry -> entry.getFileName().toString().endsWith(".args")))
                    .as("nothing is written for a command that is not run")
                    .isEmpty();
        }
    }

    @Test
    public void pinned_command_names_the_resolved_version_and_the_installed_digest() throws IOException {
        addPlainTool("2.0");
        addMavenMetadata("plain-tool", "2.0", "1.0", "2.0");
        Jpx.Installation installation = jpx().install("org.example:plain-tool");

        List<String> pinned = installation.pinned(List.of("run"));

        assertThat(pinned)
                .as("a target that named no version pins the one it resolved to, so the command repeats")
                .containsExactly("jpx",
                        "--hash=" + installation.properties().getProperty("checksum"),
                        "org.example:plain-tool@2.0",
                        "run");
    }

    @Test
    public void pinned_command_carries_the_options_and_the_named_entry_point() throws IOException {
        addMavenTool();
        Jpx.Installation installation = jpx().install("org.example:tool-main@1.0");

        List<String> pinned = installation.pinned(List.of("--docker"), "other.Main", List.of("run"));

        assertThat(pinned).containsExactly("jpx",
                "--docker",
                "--hash=" + installation.properties().getProperty("checksum"),
                "org.example:tool-main@1.0/other.Main",
                "run");
    }

    @Test
    public void java_arguments_add_all_module_path_for_a_legacy_installation() throws IOException {
        Path folder = Files.createDirectories(work.resolve("crafted@1.0"));
        SequencedProperties properties = new SequencedProperties();
        properties.setProperty("mainModule", "tool.main");
        properties.setProperty("mainClass", "toolmain.Main");
        properties.setProperty("modulepath", "tool-main.jar");
        properties.setProperty("selfContainedModuleGraph", "false");
        properties.setProperty("classpath", "legacy.jar");
        properties.store(folder.resolve(Jpx.PROPERTIES));
        Jpx.Installation installation = new Jpx.Installation(folder, new HashDigestFunction("SHA-256"));

        List<String> arguments = installation.javaArguments(null, List.of("run"), folder.resolve("jpx.args"));

        assertThat(arguments)
                .as("an installation written before javaOptions existed still gets its module path rooted")
                .containsSubsequence(
                        "@" + folder.resolve("jpx.args"),
                        "--add-modules=ALL-MODULE-PATH",
                        "-m", "tool.main/toolmain.Main",
                        "run");
        assertThat(folder.resolve("jpx.args"))
                .content()
                .contains("-p", folder.resolve("tool-main.jar").toString().replace("\\", "\\\\"),
                        "-cp", folder.resolve("legacy.jar").toString().replace("\\", "\\\\"));
    }

    @Test
    public void command_parse_rejects_malformed_targets() {
        assertThatThrownBy(() -> Jpx.Command.parse("tool@"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Empty version");
        assertThatThrownBy(() -> Jpx.Command.parse("@1.0"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Empty name");
        assertThatThrownBy(() -> Jpx.Command.parse("tool/bad.class."))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Not a class name");
        assertThatThrownBy(() -> Jpx.Command.parse("tool/not identifier"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Not a class name");
    }

    @Test
    public void latest_installed_is_empty_without_storage_directory() throws IOException {
        Jpx jpx = new Jpx(storage.resolve("absent"),
                Map.of(),
                Map.of(),
                new HashDigestFunction("SHA-256"),
                PathPlacement.INFERRED);

        assertThat(jpx.latestInstalled("tool.main")).isEmpty();
    }

    @Test
    public void default_repositories_reach_the_configured_remote() throws IOException {
        List<String> requested = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            requested.add(exchange.getRequestURI().getPath());
            byte[] body = "remote".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        try {
            assertThat(read(Jpx.ofEnvironment(new Environment(Map.of("repository.insecure", "true", "module.uri", "http://localhost:" + server.getAddress().getPort() + "/", "module.local", jenesisRepoFolder.toString())), PathPlacement.INFERRED).repositories()
                    .get("module")
                    .fetch(Runnable::run, "tool.main:pom")
                    .orElseThrow())).isEqualTo("remote");
            assertThat(read(Jpx.ofEnvironment(new Environment(Map.of("repository.insecure", "true", "module.uri", "http://localhost:" + server.getAddress().getPort() + "/", "module.local", jenesisRepoFolder.toString())), PathPlacement.MODULE_PATH).repositories()
                    .get("module")
                    .fetch(Runnable::run, "tool.main/1.0")
                    .orElseThrow())).isEqualTo("remote");
            assertThat(requested).containsExactly(
                    "/artifact/tool.main/tool.main.pom",
                    "/module/tool.main/1.0/tool.main.jar");
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void default_repositories_prefer_the_local_export() throws IOException {
        List<String> requested = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            requested.add(exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        try {
            Files.createDirectories(jenesisRepoFolder.resolve("tool.main").resolve("1.0"));
            Files.writeString(jenesisRepoFolder.resolve("tool.main").resolve("1.0").resolve("tool.main.jar"), "local");

            assertThat(read(Jpx.ofEnvironment(new Environment(Map.of("repository.insecure", "true", "module.uri", "http://localhost:" + server.getAddress().getPort() + "/", "module.local", jenesisRepoFolder.toString())), PathPlacement.MODULE_PATH).repositories()
                    .get("module")
                    .fetch(Runnable::run, "tool.main/1.0")
                    .orElseThrow())).isEqualTo("local");
            assertThat(requested).isEmpty();
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void launches_a_source_file_over_the_modules_it_imports() throws IOException, InterruptedException {
        addMavenTool();
        addDiscoveryPom(null);
        addLibraryDiscoveryPom();

        Jpx.Installation installation = jpx().install(source("Compact.java", COMPACT_SOURCE.formatted("")));

        SequencedProperties properties = installation.properties();
        assertThat(installation.folder().getParent()).isEqualTo(storage.resolve("source"));
        assertThat(properties.getProperty("modules")).isEqualTo("tool.main@1.0,tool.lib@1.0");
        assertThat(properties.getProperty("modulepath")).isEqualTo("tool.lib-1.0.jar,tool.main-1.0.jar");
        assertThat(properties.getProperty("mainModule")).isNull();
        assertThat(properties.getProperty(ModuleGraph.JAVA_OPTIONS))
                .as("the source is compiled into the unnamed module, which roots no module by itself")
                .isEqualTo("--add-modules=ALL-MODULE-PATH,ALL-DEFAULT");
        Path marker = work.resolve("marker.txt");
        assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(3);
        assertThat(marker).hasContent("compact from-lib");
    }

    @Test
    public void launches_a_source_file_with_the_modules_of_the_files_it_refers_to()
            throws IOException, InterruptedException {
        addMavenTool();
        addDiscoveryPom(null);
        addLibraryDiscoveryPom();
        Files.writeString(work.resolve("Helper.java"), """
                import module tool.lib;
                class Helper { static String value() { return "helped " + Lib.value(); } }
                """);

        Jpx.Installation installation = jpx().install(source("Program.java", """
                void main(String[] arguments) throws Exception {
                    Files.writeString(Path.of(arguments[0]), Helper.value());
                    System.exit(6);
                }
                """));

        assertThat(installation.properties().getProperty("modules")).isEqualTo("tool.lib@1.0");
        Path marker = work.resolve("marker.txt");
        assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(6);
        assertThat(marker).hasContent("helped from-lib");
    }

    @Test
    public void launches_a_source_file_over_a_pure_module_resolution() throws IOException, InterruptedException {
        addModularJars(true);

        Jpx.Installation installation = modularJpx().install(source("Compact.java", COMPACT_SOURCE.formatted("""

                 * @jenesis.pin tool.main 1.0
                 * @jenesis.pin tool.lib 1.0
                """)));

        Path marker = work.resolve("marker.txt");
        assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(3);
        assertThat(marker).hasContent("compact from-lib");
    }

    @Test
    public void launches_a_source_file_that_imports_no_module_without_resolving() throws IOException, InterruptedException {
        Path marker = work.resolve("marker.txt");

        assertThat(jpx().install(source("Plain.java", """
                void main(String[] arguments) throws Exception {
                    Files.writeString(Path.of(arguments[0]), "plain");
                    System.exit(4);
                }
                """)).launch(List.of(marker.toString()))).isEqualTo(4);
        assertThat(marker).hasContent("plain");
    }

    @Test
    public void source_files_that_import_alike_share_an_installation() throws IOException {
        addMavenTool();
        addDiscoveryPom(null);
        addDiscoveryPom("1.0");
        Jpx jpx = jpx();
        Path folder = jpx.install(source("First.java", "import module tool.main; void main() {}")).folder();

        assertThat(jpx.install(source("Second.java", "import module tool.main; void main() { }")).folder())
                .isEqualTo(folder);
        assertThat(jpx.install(source("Third.java", """
                import module tool.main;
                /** @jenesis.pin tool.main 1.0 */
                void main() {}
                """)).folder())
                .as("a pin is part of what is asked for, whatever an unpinned import resolved to")
                .isNotEqualTo(folder);
    }

    @Test
    public void a_pin_that_reads_as_two_shares_no_installation_with_them() throws IOException {
        addMavenTool();
        addDiscoveryPom("1.0");
        String source = "import module tool.main;\n/**\n%s */\nvoid main() {}\n";
        Jpx jpx = jpx();
        jpx.install(source("Two.java", source.formatted(" * @jenesis.pin tool.main 1.0\n * @jenesis.pin tool.other x/y\n")));

        assertThatThrownBy(() -> jpx.install(source("One.java",
                source.formatted(" * @jenesis.pin tool.main 1.0, tool.other=x/y\n"))))
                .as("a version that does not exist is resolved, and fails, rather than found installed")
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    public void a_source_file_resolves_the_version_it_pins() throws IOException {
        addMavenTool();
        addDiscoveryPom("1.0");
        String source = "import module tool.main;\n%svoid main() {}\n";

        assertThatThrownBy(() -> jpx().install(source("Unpinned.java", source.formatted(""))))
                .as("only the version the pin names is discoverable")
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(jpx().install(source("Pinned.java",
                source.formatted("/** @jenesis.pin tool.main 1.0 */\n")))
                .properties()
                .getProperty("modules")).isEqualTo("tool.main@1.0");
    }

    @Test
    public void a_source_file_refuses_a_jar_that_a_pinned_checksum_does_not_match() throws IOException {
        addMavenTool();
        addDiscoveryPom("1.0");
        SourceInfo source = source("Pinned.java", """
                import module tool.main;
                /** @jenesis.pin tool.main 1.0 SHA-256/%s */
                void main() {}
                """.formatted("00".repeat(32)));

        assertThatThrownBy(() -> jpx().install(source)).hasStackTraceContaining("Mismatched digest");
        try (Stream<Path> entries = Files.list(storage.resolve("source"))) {
            assertThat(entries).isEmpty();
        }
    }

    @Test
    public void pinned_command_of_a_source_file_names_the_pins_it_lacks() throws IOException {
        addMavenTool();
        addDiscoveryPom(null);
        addDiscoveryPom("1.0");
        addLibraryDiscoveryPom();
        Jpx.Installation unpinned = jpx().install(source("Compact.java",
                COMPACT_SOURCE.formatted(" @jenesis.pin tool.main 1.0 ")));

        assertThatThrownBy(() -> unpinned.pinned(List.of("run")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageEndingWith("/**\n * @jenesis.pin tool.lib 1.0\n */");

        SourceInfo source = source("Pinned.java", """
                import module tool.main;
                /** @jenesis.pin tool.main 1.0 */
                void main() {}
                """);
        Jpx.Installation pinned = jpx().install(source);
        assertThat(pinned.pinned(List.of("run"))).containsExactly("jpx",
                "--hash=" + pinned.properties().getProperty("checksum"),
                source.file().toString(),
                "run");
        assertThat(pinned.command(List.of("run"))).endsWith(source.file().toString(), "run");
    }

    @Test
    public void reads_a_target_that_ends_in_java_as_a_source_file() {
        assertThatThrownBy(() -> Jpx.run(Environment.NONE, work.resolve("Missing.java").toString()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("No source file");
    }

    @Test
    public void keeps_the_classes_of_a_source_file_until_it_changes() throws IOException, InterruptedException {
        addMavenTool();
        addDiscoveryPom(null);
        addLibraryDiscoveryPom();
        Path helper = Files.writeString(work.resolve("Helper.java"), """
                import module tool.lib;
                class Helper { static String value() { return "helped " + Lib.value(); } }
                """), program = Files.writeString(work.resolve("Program.java"), """
                void main(String[] arguments) throws Exception {
                    Files.writeString(Path.of(arguments[0]), Helper.value());
                    System.exit(6);
                }
                """), marker = work.resolve("marker.txt");

        Path compiled = compiled(program).classes();
        Jpx.Installation again = compiled(program);

        assertThat(again.classes()).isEqualTo(compiled);
        assertThat(again.command(List.of())).contains("Program").doesNotContain(program.toString());
        assertThat(again.launch(List.of(marker.toString()))).isEqualTo(6);
        assertThat(marker).hasContent("helped from-lib");

        Files.writeString(helper, "class Helper { static String value() { return \"changed\"; } }");
        Jpx.Installation changed = compiled(program);

        assertThat(changed.properties().getProperty("modules"))
                .as("the file is read again, and imports no module any longer")
                .isNull();
        assertThat(changed.classes()).isNotEqualTo(compiled);
        assertThat(compiled).as("the classes of the earlier sources are replaced").doesNotExist();
        assertThat(changed.launch(List.of(marker.toString()))).isEqualTo(6);
        assertThat(marker).hasContent("changed");
    }

    @Test
    public void reads_a_source_file_again_once_a_file_appears_beside_it() throws IOException {
        Path program = Files.writeString(work.resolve("Program.java"), "void main() { new Properties(); }");
        Jpx jpx = jpx();
        assertThat(jpx.identify(new SourceInfoParser(new Platform()), program).files()).hasSize(1);
        assertThat(jpx.identify(new SourceInfoParser(new Platform()), program))
                .isEqualTo(new SourceInfoParser(new Platform()).identify(program));

        Files.writeString(work.resolve("Properties.java"), "class Properties {}");

        assertThat(jpx.identify(new SourceInfoParser(new Platform()), program).files())
                .as("a class of the program goes before one of an imported module")
                .hasSize(2);
    }

    @Test
    public void reports_what_the_compiler_finds_and_keeps_nothing() throws IOException {
        List<String> errors = new ArrayList<>();
        Path program = Files.writeString(work.resolve("Broken.java"), "void main() { int value = \"text\"; }");
        Jpx jpx = jpx();
        Jpx.Installation installation = jpx.install(jpx.identify(new SourceInfoParser(new Platform()), program))
                .err(errors::add);

        assertThatThrownBy(() -> jpx.compile(installation))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Compilation of " + program + " failed");

        assertThat(errors).singleElement().asString().contains("Broken.java:1: error: incompatible types");
        try (Stream<Path> files = Files.walk(storage.resolve("program"))) {
            assertThat(files.filter(Files::isRegularFile)).extracting(file -> file.getFileName().toString())
                    .containsExactly("source.properties");
        }
    }

    @Test
    public void refuses_to_compile_a_file_of_a_module() throws IOException {
        Files.writeString(work.resolve("module-info.java"), "module sample {}");
        Path program = Files.writeString(work.resolve("Program.java"), "void main() {}");

        assertThatThrownBy(() -> compiled(program))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("build the module as a project");
    }

    @Test
    public void refuses_to_compile_a_target_that_is_compiled_already() {
        assertThatThrownBy(() -> Jpx.run(Environment.NONE, "--compile", "tool.main"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("use --aot");
    }

    @Test
    public void trains_an_aot_cache_by_the_first_run_and_starts_from_it_after()
            throws IOException, InterruptedException {
        addMavenTool();
        addDiscoveryPom("1.0");
        Path loaded = work.resolve("loaded.txt"), marker = work.resolve("marker.txt"), caches = work.resolve("aot");
        Jpx.Installation module = jpx().install("tool.main@1.0"), coordinate = jpx().install("org.example:tool-main@1.0");

        for (Jpx.Installation installation : List.of(module, coordinate)) {
            Jpx.Installation cached = installation.caches(caches)
                    .options(List.of("-Xlog:class+load:file=\"" + loaded + "\""));

            assertThat(cached.launch(List.of(marker.toString())))
                    .as("the exit code is the program's own")
                    .isEqualTo(7);
            assertThat(loaded).content()
                    .as("the log is that of the run rather than of the process that creates the cache")
                    .contains("toolmain.Main source: ")
                    .doesNotContain("toolmain.Main source: shared objects file");
            assertThat(cached.launch(List.of(marker.toString()))).isEqualTo(7);
            assertThat(loaded).content().contains("toolmain.Main source: shared objects file");
        }
        assertThat(files(caches, ".aot")).as("each target has a cache of its own").hasSize(2);
        assertThat(files(caches, ".conf")).isEmpty();
    }

    @Test
    public void starts_a_compiled_source_file_from_an_aot_cache() throws IOException, InterruptedException {
        Path loaded = work.resolve("loaded.txt"), caches = work.resolve("aot");
        Jpx.Installation installation = compiled(Files.writeString(work.resolve("Program.java"),
                "void main() { System.exit(4); }"))
                .caches(caches)
                .options(List.of("-Xlog:class+load:file=\"" + loaded + "\""));

        assertThat(installation.launch(List.of())).isEqualTo(4);
        assertThat(installation.launch(List.of())).isEqualTo(4);

        assertThat(loaded).content().contains("Program source: shared objects file");
    }

    @Test
    public void completes_the_aot_cache_that_an_interrupted_run_recorded() throws IOException, InterruptedException {
        addMavenTool();
        Path loaded = work.resolve("loaded.txt"), marker = work.resolve("marker.txt"), caches = work.resolve("aot");
        Jpx.Installation installation = jpx().install("org.example:tool-main@1.0")
                .caches(caches)
                .options(List.of("-Xlog:class+load:file=\"" + loaded + "\""));
        installation.launch(List.of(marker.toString()));
        Path cache = files(caches, ".aot").getFirst();
        String state = cache.getFileName().toString().replace(".aot", "");
        Files.delete(cache);
        List<String> recording = new ArrayList<>(installation.command(List.of(marker.toString())));
        recording.addAll(1, List.of("-XX:AOTMode=record",
                "-XX:AOTConfiguration=" + cache.resolveSibling(state + "-stopped.conf")));
        assertThat(new ProcessBuilder(recording).redirectErrorStream(true)
                .redirectOutput(work.resolve("recorded.txt").toFile()).start().waitFor()).isEqualTo(7);
        Files.writeString(cache.resolveSibling(state + "-broken.conf"), "broken");

        assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(7);

        assertThat(loaded).content()
                .as("the run starts from the cache rather than recording anew")
                .contains("toolmain.Main source: shared objects file");
        assertThat(files(caches, ".conf")).isEmpty();
    }

    @Test
    public void runs_without_an_aot_cache_while_another_run_trains_it() throws IOException, InterruptedException {
        addMavenTool();
        Path marker = work.resolve("marker.txt"), caches = work.resolve("aot");
        Jpx.Installation installation = jpx().install("org.example:tool-main@1.0").caches(caches);
        installation.launch(List.of(marker.toString()));
        Files.delete(files(caches, ".aot").getFirst());
        Path lock = files(caches, ".lock").getFirst();

        try (FileChannel channel = FileChannel.open(lock, StandardOpenOption.WRITE); FileLock _ = channel.lock()) {
            assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(7);
            assertThat(files(caches, ".aot")).isEmpty();
        }
        assertThat(installation.launch(List.of(marker.toString()))).isEqualTo(7);
        assertThat(files(caches, ".aot")).hasSize(1);
    }

    @Test
    public void a_container_trains_an_aot_cache_of_its_own() throws IOException, InterruptedException {
        addMavenTool();
        Path marker = work.resolve("marker.txt"), caches = work.resolve("aot");
        Jpx.Installation installation = jpx().install("org.example:tool-main@1.0").caches(caches);
        installation.launch(List.of(marker.toString()));
        Path host = files(caches, ".aot").getFirst().getParent();
        List<String> mounts = new ArrayList<>();
        LocalDocker docker = new LocalDocker(work, mounts);

        assertThat(installation.launch(null, List.of(marker.toString()), docker)).isEqualTo(7);

        Path container = files(caches, ".aot").stream().map(Path::getParent)
                .filter(folder -> !folder.equals(host))
                .findFirst().orElseThrow();
        assertThat(mounts)
                .as("nothing of a run in a container is trained outside of it")
                .containsExactly(installation.folder() + " read-only", container + " writable", container + " writable");
        mounts.clear();
        assertThat(installation.launch(null, List.of(marker.toString()), docker)).isEqualTo(7);
        assertThat(mounts)
                .as("a program cannot change the cache it starts from")
                .containsExactly(installation.folder() + " read-only", container + " read-only");
    }

    private Jpx.Installation compiled(Path program) throws IOException, InterruptedException {
        Jpx jpx = jpx();
        return jpx.compile(jpx.install(jpx.identify(new SourceInfoParser(new Platform()), program)));
    }

    private static List<Path> files(Path folder, String suffix) throws IOException {
        try (Stream<Path> files = Files.walk(folder)) {
            return files.filter(file -> file.getFileName().toString().endsWith(suffix)).sorted().toList();
        }
    }

    private static String read(RepositoryItem item) throws IOException {
        try (InputStream stream = item.toInputStream()) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Repository streaming(Repository delegate) {
        return (executor, coordinate, _) -> {
            Optional<RepositoryItem> candidate = delegate.fetch(executor, coordinate);
            RepositoryItem item = candidate.orElse(null);
            if (item == null || item.file().isEmpty()) {
                return candidate;
            }
            Path file = item.file().get();
            return Optional.of(() -> Files.newInputStream(file));
        };
    }

    private static final class LocalDocker extends DockerizedJava {

        private final List<String> mounts;

        private LocalDocker(Path workingDirectory, List<String> mounts) {
            super(workingDirectory, "local-image");
            this.mounts = mounts;
        }

        @Override
        public DockerizedJava home(Path home) {
            return this;
        }

        @Override
        public DockerizedJava mount(Path host, String container, boolean readOnly) {
            mounts.add(host + (readOnly ? " read-only" : " writable"));
            return this;
        }

        @Override
        public List<String> command(List<String> javaArgs) {
            List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString()));
            command.addAll(javaArgs);
            return command;
        }
    }

    private static final class RecordingDocker extends DockerizedJava {

        private Path host;
        private String container;
        private boolean readOnly;
        private List<String> javaArgs;
        private Path home;

        private RecordingDocker(Path workingDirectory) {
            super(workingDirectory, "recording-image");
        }

        @Override
        public DockerizedJava home(Path home) {
            this.home = home;
            return this;
        }

        @Override
        public DockerizedJava mount(Path host, String container, boolean readOnly) {
            this.host = host;
            this.container = container;
            this.readOnly = readOnly;
            return this;
        }

        @Override
        public int execute(List<String> javaArgs) {
            this.javaArgs = javaArgs;
            return 42;
        }

        @Override
        public List<String> command(List<String> javaArgs) {
            this.javaArgs = javaArgs;
            List<String> command = new ArrayList<>(List.of("docker", "run", image()));
            command.addAll(javaArgs);
            return command;
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Windows does not tell a process its arguments")
    public void the_agent_resolves_what_a_source_file_run_by_java_imports() throws IOException, InterruptedException {
        addMavenTool();
        addDiscoveryPom(null);
        addLibraryDiscoveryPom();
        source("Agent.java", """
                import module tool.lib;
                void main(String[] arguments) {
                    IO.println(String.join("|", arguments) + " " + Lib.class.getModule() + " " + ProcessHandle.current().pid());
                    System.exit(3);
                }
                """);

        Process process = agent(null, "Agent.java", "one", "two words");
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor()).as(output).isEqualTo(3);
        assertThat(output)
                .as("the program runs in the process of java itself")
                .contains("one|two words module tool.lib " + process.pid());
    }

    @Test
    public void the_agent_ends_as_java_does() throws IOException, InterruptedException {
        addMavenTool();
        addDiscoveryPom(null);
        addLibraryDiscoveryPom();
        source("Failing.java", """
                import module tool.lib;
                void main() {
                    new Thread(() -> {
                        LockSupport.parkNanos(500_000_000);
                        IO.println("then " + Lib.value());
                    }).start();
                    throw new IllegalStateException("failed first");
                }
                """);

        Process process = agent(null, "Failing.java");
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor()).as(output).isEqualTo(1);
        assertThat(output)
                .contains("Exception in thread \"main\" java.lang.IllegalStateException: failed first")
                .as("a thread that is no daemon is waited for")
                .contains("then from-lib")
                .as("no frame names how the program was started")
                .doesNotContain("JpxAgent");
    }

    @Test
    public void the_agent_leaves_a_source_file_that_lacks_no_module_to_java() throws IOException, InterruptedException {
        source("Plain.java", """
                void main(String[] arguments) {
                    IO.println(String.join("|", arguments) + " by " + StackWalker.getInstance(
                            StackWalker.Option.SHOW_REFLECT_FRAMES).walk(frames -> frames
                                    .map(StackWalker.StackFrame::getClassName)
                                    .filter(name -> name.endsWith("SourceLauncher"))
                                    .count()));
                }
                """);

        Process process = agent(null, "Plain.java", "one", "two words");
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor()).as(output).isZero();
        assertThat(output).contains("one|two words by ").doesNotContain("by 0");
        assertThat(storage.resolve(".jenesis/jpx/source")).doesNotExist();
    }

    @Test
    public void the_agent_reports_a_module_that_it_cannot_resolve() throws IOException, InterruptedException {
        source("Missing.java", "import module tool.absent;\nvoid main() { }\n");

        Process process = agent(null, "Missing.java");
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor()).as(output).isEqualTo(1);
        assertThat(output).contains("jpx: ").contains("tool.absent").doesNotContain("FATAL ERROR");
    }

    @Test
    public void the_agent_keeps_the_classes_of_any_source_file_where_asked_to() throws IOException, InterruptedException {
        source("Plain.java", """
                import module java.compiler;
                void main() {
                    IO.println("from " + getClass().getProtectionDomain().getCodeSource().getLocation()
                            + " by " + getClass().getClassLoader().getClass().getName()
                            + " of " + System.getProperty("jdk.launcher.sourcefile")
                            + " with " + build.jenesis.Jpx.value());
                }
                """);
        Files.writeString(Files.createDirectories(work.resolve("build/jenesis")).resolve("Jpx.java"), """
                package build.jenesis;
                public class Jpx { public static String value() { return "its own class"; } }
                """);

        for (int run = 0; run < 2; run++) {
            Process process = agent("compile", work.resolve("Plain.java").toString());
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

            assertThat(process.waitFor()).as(output).isZero();
            assertThat(output)
                    .as("a program finds what it finds when java runs it, and no class of the agent before its own")
                    .contains("from " + work.resolve("Plain.java").toUri().toURL()
                            + " by build.jenesis.JpxAgent$SourceLoader of " + work.resolve("Plain.java")
                            + " with its own class");
            try (Stream<Path> kept = Files.walk(storage.resolve(".jenesis/jpx/program"))) {
                assertThat(kept.filter(file -> file.toString().endsWith(".jar"))).hasSize(1);
            }
        }
    }

    @Test
    public void the_agent_leaves_what_it_cannot_compile_to_java() throws IOException, InterruptedException {
        source("Broken.java", "void main() { absent(); }");

        Process process = agent("compile", "Broken.java");
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor()).as(output).isEqualTo(1);
        assertThat(output).containsOnlyOnce("cannot find symbol");
    }

    @Test
    public void the_agent_refuses_an_argument_it_does_not_know() throws IOException, InterruptedException {
        source("Plain.java", "void main() { }");

        Process process = agent("keep", "Plain.java");
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor()).as(output).isEqualTo(1);
        assertThat(output).contains("Unknown argument of the jpx agent: keep").contains("-javaagent:<jar>=compile");
    }

    private Process agent(String argument, String... command) throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().putValue("Premain-Class", "build.jenesis.JpxAgent");
        manifest.getMainAttributes().put(Attributes.Name.CLASS_PATH,
                Jpx.class.getProtectionDomain().getCodeSource().getLocation().toString());
        for (String module : List.of("tool.main", "tool.lib")) {
            Path pom = jenesisRepoFolder.resolve(module).resolve(module + ".pom");
            if (Files.exists(pom)) {
                Files.copy(pom, Files.createDirectories(jenesisRepoFolder.resolve("artifact").resolve(module))
                        .resolve(module + ".pom"));
            }
        }
        Path agent = work.resolve("agent.jar");
        new JarOutputStream(Files.newOutputStream(agent), manifest).close();
        return new ProcessBuilder(Stream.concat(
                Stream.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-javaagent:" + agent + (argument == null ? "" : "=" + argument),
                        "-Duser.home=" + storage,
                        "-Djenesis.maven.uri=" + mavenRepoFolder.toUri(),
                        "-Djenesis.maven.local=",
                        "-Djenesis.module.uri=" + jenesisRepoFolder.toUri()),
                Stream.of(command)).toList()).directory(work.toFile()).redirectErrorStream(true).start();
    }

    private Jpx jpx() {
        return jpx(PathPlacement.INFERRED);
    }

    private Jpx jpx(PathPlacement placement) {
        MavenPomResolver maven = MavenPomResolver.ofEnvironment(Environment.NONE);
        Repository mavenRepository = new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null);
        Repository jenesisRepository = JenesisModuleRepository.ofEnvironment(Environment.NONE, jenesisRepoFolder.toUri());
        return new Jpx(storage,
                Map.of("maven", mavenRepository, "module", jenesisRepository),
                Map.of("maven", maven, "module", new MavenModuleResolver("maven", maven, jenesisRepository)),
                new HashDigestFunction("SHA-256"),
                placement);
    }

    private Jpx modularJpx() {
        Repository jenesisRepository = JenesisModuleRepository.ofEnvironment(Environment.NONE, jenesisRepoFolder.toUri());
        return new Jpx(storage,
                Map.of("module", jenesisRepository),
                Map.of("module", ModularJarResolver.ofEnvironment(Environment.NONE, false)),
                new HashDigestFunction("SHA-256"),
                PathPlacement.MODULE_PATH);
    }

    private void addMavenTool() throws IOException {
        addToMavenRepository("org.example", "tool-lib", "1.0", libJar, """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>tool-lib</artifactId>
                    <version>1.0</version>
                </project>""");
        addToMavenRepository("org.example", "tool-main", "1.0", toolJar, """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>tool-main</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.example</groupId>
                            <artifactId>tool-lib</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>""");
    }

    private void addPlainTool(String version) throws IOException {
        addToMavenRepository("org.example", "plain-tool", version, plainJar, """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>plain-tool</artifactId>
                    <version>%s</version>
                </project>""".formatted(version));
    }

    private void addToMavenRepository(String groupId, String artifactId, String version, Path jar, String pom) throws IOException {
        Path folder = Files.createDirectories(mavenRepoFolder
                .resolve(groupId.replace('.', '/') + "/" + artifactId + "/" + version));
        Files.writeString(folder.resolve(artifactId + "-" + version + ".pom"), pom);
        Files.copy(jar, folder.resolve(artifactId + "-" + version + ".jar"));
    }

    private void addMavenMetadata(String artifactId, String release, String... versions) throws IOException {
        Files.writeString(Files.createDirectories(mavenRepoFolder.resolve("org/example/" + artifactId))
                .resolve("maven-metadata.xml"), """
                <metadata>
                    <groupId>org.example</groupId>
                    <artifactId>%s</artifactId>
                    <versioning>
                        <latest>%s</latest>
                        <release>%s</release>
                        <versions>
                %s        </versions>
                    </versioning>
                </metadata>""".formatted(artifactId, release, release, Arrays.stream(versions)
                .map(version -> "            <version>" + version + "</version>\n")
                .collect(Collectors.joining())));
    }

    private void addDiscoveryPom(String version) throws IOException {
        addDiscoveryPom(version, false);
    }

    private void addDiscoveryPom(String version, boolean plain) throws IOException {
        Path folder = Files.createDirectories(version == null
                ? jenesisRepoFolder.resolve("tool.main")
                : jenesisRepoFolder.resolve("tool.main/" + version));
        Files.writeString(folder.resolve("tool.main.pom"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>tool-main</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.example</groupId>
                            <artifactId>tool-lib</artifactId>
                            <version>1.0</version>
                        </dependency>
                %s    </dependencies>
                </project>""".formatted(plain ? """
                            <dependency>
                                <groupId>org.example</groupId>
                                <artifactId>plain-tool</artifactId>
                                <version>1.0</version>
                            </dependency>
                """ : ""));
    }

    private void addLibraryDiscoveryPom() throws IOException {
        Files.writeString(Files.createDirectories(jenesisRepoFolder.resolve("tool.lib")).resolve("tool.lib.pom"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>tool-lib</artifactId>
                    <version>1.0</version>
                </project>""");
    }

    private SourceInfo source(String name, String content) throws IOException {
        return new SourceInfoParser(new Platform()).identify(Files.writeString(work.resolve(name), content));
    }

    private void addModularJars(boolean versioned) throws IOException {
        Files.copy(toolJar, Files.createDirectories(versioned
                ? jenesisRepoFolder.resolve("tool.main/1.0")
                : jenesisRepoFolder.resolve("tool.main")).resolve("tool.main.jar"));
        Files.copy(libJar, Files.createDirectories(jenesisRepoFolder.resolve("tool.lib/1.0")).resolve("tool.lib.jar"));
    }

    private Path compile(String file, String source, Path... classpath) throws IOException {
        Path sources = Files.createDirectories(work.resolve("sources-" + counter));
        Path classes = Files.createDirectories(work.resolve("classes-" + counter++));
        Path java = sources.resolve(file);
        Files.createDirectories(java.getParent());
        Files.writeString(java, source);
        List<String> arguments = new ArrayList<>(List.of("-d", classes.toString()));
        if (classpath.length > 0) {
            arguments.add("-cp");
            arguments.add(Arrays.stream(classpath).map(Path::toString).collect(Collectors.joining(File.pathSeparator)));
        }
        arguments.add(java.toString());
        StringWriter errors = new StringWriter();
        int result = ToolProvider.findFirst("javac").orElseThrow().run(
                new PrintWriter(Writer.nullWriter()),
                new PrintWriter(errors),
                arguments.toArray(String[]::new));
        if (result != 0) {
            throw new IllegalStateException("Compilation failed: " + errors);
        }
        return classes;
    }

    private Path jar(String name, byte[] moduleInfo, String mainClass, Path classes) throws IOException {
        Path file = work.resolve(name);
        JarOutputStream output;
        if (mainClass == null) {
            output = new JarOutputStream(Files.newOutputStream(file));
        } else {
            Manifest manifest = new Manifest();
            manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
            manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, mainClass);
            output = new JarOutputStream(Files.newOutputStream(file), manifest);
        }
        try (output) {
            if (moduleInfo != null) {
                output.putNextEntry(new JarEntry("module-info.class"));
                output.write(moduleInfo);
                output.closeEntry();
            }
            try (Stream<Path> stream = Files.walk(classes)) {
                for (Path path : stream.filter(Files::isRegularFile).toList()) {
                    output.putNextEntry(new JarEntry(classes.relativize(path).toString().replace(File.separatorChar, '/')));
                    output.write(Files.readAllBytes(path));
                    output.closeEntry();
                }
            }
        }
        return file;
    }
}
