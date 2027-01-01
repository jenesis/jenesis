package build.jenesis.test;

import module java.base;
import module jdk.httpserver;
import module org.junit.jupiter.api;
import build.jenesis.BuildExecutor;
import build.jenesis.BuildExecutorCache;
import build.jenesis.BuildExecutorCallback;
import build.jenesis.BuildExecutorFileCache;
import build.jenesis.BuildExecutorModule;
import build.jenesis.BuildStep;
import build.jenesis.BuildStepArgument;
import build.jenesis.BuildStepContext;
import build.jenesis.BuildStepHashFunction;
import build.jenesis.BuildStepResult;
import build.jenesis.Discovery;
import build.jenesis.Environment;
import build.jenesis.Execution;
import build.jenesis.HashDigestFunction;
import build.jenesis.Make;
import build.jenesis.Environment.Setting;
import build.jenesis.Project;
import build.jenesis.SequencedProperties;
import build.jenesis.Toolchain;
import build.jenesis.maven.MavenDefaultRepository;
import build.jenesis.maven.MavenRepositoryRelease;
import build.jenesis.module.JenesisModuleRepository;
import build.jenesis.module.JenesisModuleRepositoryExport;
import build.jenesis.module.JenesisModuleRepositoryRelease;
import build.jenesis.module.JenesisRepository;
import build.jenesis.project.AssemblyDescriptor;
import build.jenesis.project.AssemblyRequirement;
import build.jenesis.project.InferredMultiProjectAssembler;
import build.jenesis.project.MultiProjectAssembler;
import build.jenesis.project.ProjectModuleDescriptor;
import build.jenesis.project.ProjectPlugins;
import build.jenesis.step.JarSigner;
import build.jenesis.step.Signatures;
import org.assertj.core.api.InstanceOfAssertFactories;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class ProjectTest {

    private final Map<String, String> settings = new HashMap<>();

    @TempDir
    private Path root, elsewhere;

    private Environment layered() throws IOException {
        return new Environment(Make.settings(root, settings).keys()).root(root);
    }

    @Test
    public void reads_the_tag_revision_and_tree_from_their_properties_and_keeps_empty_ones() {
        assertThat(Project.ofEnvironment(new Environment(settings), root).tag()).isNull();
        assertThat(Project.ofEnvironment(new Environment(settings), root).revision()).isNull();
        assertThat(Project.ofEnvironment(new Environment(settings), root).tree()).isNull();
        settings.put("project.tag", "v1.2.3");
        settings.put("project.revision", "0123abcd");
        settings.put("project.tree", "4b825dc642cb6eb9a060e54bf8d69288fbee4904");
        assertThat(Project.ofEnvironment(new Environment(settings), root).tag()).isEqualTo("v1.2.3");
        assertThat(Project.ofEnvironment(new Environment(settings), root).revision()).isEqualTo("0123abcd");
        assertThat(Project.ofEnvironment(new Environment(settings), root).tree()).isEqualTo("4b825dc642cb6eb9a060e54bf8d69288fbee4904");
        settings.put("project.tag", "");
        settings.put("project.revision", "");
        settings.put("project.tree", "");
        assertThat(Project.ofEnvironment(new Environment(settings), root).tag()).isEmpty();
        assertThat(Project.ofEnvironment(new Environment(settings), root).revision()).isEmpty();
        assertThat(Project.ofEnvironment(new Environment(settings), root).tree()).isEmpty();
    }

    @Test
    public void reads_every_setting_from_the_provider_it_is_given() {
        Project project = Project.ofEnvironment(new Environment(Map.of("project.version", "1.2.3",
                "project.target", "out",
                "project.sources", "",
                "project.digest", "SHA-512")), root);
        assertThat(project.version()).isEqualTo("1.2.3");
        assertThat(project.target()).isEqualTo(root.resolve("out"));
        assertThat(project.sources()).isTrue();
        assertThat(System.getProperty("jenesis.project.version"))
                .as("a caller configures a build by handing it a provider, never by setting a property"
                        + " the whole JVM shares")
                .isNull();
    }

    @Test
    public void takes_its_defaults_when_it_is_given_no_provider() {
        Project project = new Project(root);
        assertThat(project.version())
                .as("the environment configures the entry point's project, not every project a caller builds")
                .isNull();
        assertThat(project.target()).isEqualTo(root.resolve("target"));
        assertThat(Project.ofEnvironment(new Environment(Map.of("project.version", "9.9.9", "project.target", "elsewhere")), root).version()).isEqualTo("9.9.9");
    }

    @Test
    public void records_no_scm_tag_for_a_version_alone() throws IOException {
        assertThat(metadataValues(Project.ofEnvironment(new Environment(settings), Path.of(".")).version("1.2.3")))
                .as("how a project names its release tags is not derived from its version")
                .containsEntry("version", "1.2.3")
                .doesNotContainKey("scm.tag");
    }

    @Test
    public void records_a_set_tag_and_revision() throws IOException {
        assertThat(metadataValues(Project.ofEnvironment(new Environment(settings), Path.of(".")).tag("v1.2.3").revision("0123abcd")
                .tree("4b825dc642cb6eb9a060e54bf8d69288fbee4904")))
                .containsEntry("scm.tag", "v1.2.3")
                .containsEntry("scm.revision", "0123abcd")
                .containsEntry("scm.tree", "4b825dc642cb6eb9a060e54bf8d69288fbee4904");
    }

    @Test
    public void records_an_empty_tag_and_revision_to_replace_declared_ones() throws IOException {
        assertThat(metadataValues(Project.ofEnvironment(new Environment(settings), Path.of(".")).tag("").revision("")))
                .as("an empty value overrides what a metadata file or a pom.xml declares")
                .containsEntry("scm.tag", "")
                .containsEntry("scm.revision", "");
    }

    @Test
    public void records_no_scm_tag_or_revision_unless_set() throws IOException {
        assertThat(metadataValues(Project.ofEnvironment(new Environment(settings), Path.of("."))))
                .as("what a metadata file or a pom.xml declares stays in force")
                .doesNotContainKeys("scm.tag", "scm.revision", "scm.tree");
    }

    @Test
    public void reads_project_properties_at_the_root_when_no_metadata_is_named() throws IOException {
        Files.writeString(root.resolve("project.properties"), "copyright=Copyright 2026 Example");
        assertThat(metadataValues(Project.ofEnvironment(new Environment(settings), Path.of("."))))
                .containsEntry("copyright", "Copyright 2026 Example");
    }

    @Test
    public void reads_no_project_properties_when_the_metadata_names_none() throws IOException {
        Files.writeString(root.resolve("project.properties"), "copyright=Copyright 2026 Example");
        Map<String, String> named = new HashMap<>(settings);
        named.put("project.metadata", "");
        assertThat(metadataValues(Project.ofEnvironment(new Environment(named), Path.of("."))))
                .doesNotContainKey("copyright");
    }

    @Test
    public void pin_keeps_what_pins_the_tool_of_a_project_plugin_and_drops_what_pins_no_plugin() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module example {}");
        Path pins = Files.writeString(root.resolve("jenesis.plugins.pin.properties"), """
                jreleaser\\:tool/maven/org.jreleaser/jreleaser-tool-provider=1.26.0 SHA-256/abc
                gone/maven/org.example/gone=1.0 SHA-256/def
                """);
        Project.ofEnvironment(new Environment(settings), root)
                .target(root.resolve("target"))
                .plugins(new ProjectPlugins().pins(pins).resolutions(new LinkedHashMap<>(Map.of(
                        "jreleaser", new Resolved("jreleaser/runtime/module/build.jenesis/0.16.0").asModule("jreleaser")))))
                .build(Project.PIN);

        SequencedProperties written = SequencedProperties.ofFiles(pins);
        assertThat(written.getProperty("jreleaser/module/build.jenesis"))
                .as("pin writes the closure of the plugin it resolved")
                .isEqualTo("0.16.0 SHA-256/xyz");
        assertThat(written.getProperty("jreleaser:tool/maven/org.jreleaser/jreleaser-tool-provider"))
                .as("a release plugin resolves its tool only when it releases, so pin keeps what pins it")
                .isEqualTo("1.26.0 SHA-256/abc");
        assertThat(written.stringPropertyNames())
                .as("a line of a group no plugin of the project resolves in goes")
                .doesNotContain("gone/maven/org.example/gone");
    }

    @Test
    public void pin_writes_nothing_where_an_update_names_what_the_project_does_not_resolve() throws IOException {
        Path declaration = Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), """
                /**
                 * @jenesis.pin gone 1.0
                 */
                module example {}
                """);
        String before = Files.readString(declaration);
        Map<String, String> named = new HashMap<>(settings);
        named.put("pin.retain", "none");
        Environment unnamed = new Environment(Map.copyOf(named));
        named.put("pin.update", "org.example/typo");

        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(named), root)
                .target(root.resolve("target"))
                .build(Project.PIN))
                .hasStackTraceContaining("No pin was written")
                .hasStackTraceContaining("org.example/typo");
        assertThat(declaration).hasContent(before);
        Project.ofEnvironment(unnamed, root).target(root.resolve("target")).build(Project.PIN);
        assertThat(Files.readString(declaration))
                .as("the same run without the update drops the pin nothing resolves")
                .doesNotContain("gone");
    }

    @Test
    public void pin_declares_the_release_of_a_module_unless_the_project_names_it() throws IOException {
        Path declaration = Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), """
                module example {}
                """);
        Map<String, String> named = new HashMap<>(settings);
        named.put("project.release", "21");

        Project.ofEnvironment(new Environment(named), root).target(root.resolve("target")).build(Project.PIN);
        assertThat(declaration).hasContent("module example {}\n");
        Project.ofEnvironment(new Environment(settings), root).target(root.resolve("target")).build(Project.PIN);
        assertThat(declaration).hasContent("""
                /**
                 * @jenesis.release %d
                 */
                module example {}
                """.formatted(Runtime.version().feature()));
    }

    @Test
    public void pin_runs_the_release_dry_and_pins_the_tool_a_release_plugin_resolved() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module example {}");
        Files.writeString(Files.createDirectories(root.resolve("build.jenesis")).resolve("plugin-jreleaser.properties"), "");
        Path pins = Files.writeString(root.resolve("jenesis.plugins.pin.properties"), """
                jreleaser\\:tool/maven/org.jreleaser/jreleaser-tool-provider=1.26.0 SHA-256/abc
                jreleaser\\:tool/maven/org.jreleaser/jreleaser-gone=1.26.0 SHA-256/def
                """);
        Project.ofEnvironment(new Environment(settings), root)
                .target(root.resolve("target"))
                .plugins(new ProjectPlugins().pins(pins)
                        .resolutions(new LinkedHashMap<>(Map.of(
                                "jreleaser", new Resolved("jreleaser/runtime/module/build.jenesis/0.16.0").asModule("jreleaser"))))
                        .release("jreleaser", new Resolved("jreleaser:tool/runtime/maven/org.jreleaser/jreleaser-tool-provider/1.27.0")))
                .build(Project.PIN);

        SequencedProperties written = SequencedProperties.ofFiles(pins);
        assertThat(written.getProperty("jreleaser:tool/maven/org.jreleaser/jreleaser-tool-provider"))
                .as("pin runs after the release, so it pins the tool the release plugin resolved")
                .isEqualTo("1.27.0 SHA-256/xyz");
        assertThat(written.stringPropertyNames())
                .as("a tool the release resolved is pinned as it resolved, so a line it no longer needs goes")
                .doesNotContain("jreleaser:tool/maven/org.jreleaser/jreleaser-gone");
    }

    @Test
    public void pin_pins_the_tool_a_transform_of_the_whole_project_resolved() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module example {}");
        Path pins = root.resolve("jenesis.plugins.pin.properties");
        Project.ofEnvironment(new Environment(settings), root)
                .target(root.resolve("target"))
                .plugins(new ProjectPlugins().pins(pins)
                        .resolutions(new LinkedHashMap<>(Map.of(
                                "docs", new Resolved("docs/runtime/module/build.jenesis/0.16.0").asModule("docs"))))
                        .transform("docs", (transform, _) -> transform.addModule("dependencies", (dependencies, _) ->
                                dependencies.addStep("resolve", new Resolved("docs:tool/runtime/maven/org.example/tool/2.0")))))
                .build(Project.PIN);

        assertThat(SequencedProperties.ofFiles(pins).getProperty("docs:tool/maven/org.example/tool"))
                .as("pin runs after the build, so it pins the tool a transform of the whole project resolved")
                .isEqualTo("2.0 SHA-256/xyz");
    }

    @Test
    public void pin_pins_the_tool_a_preprocessor_resolved_without_handing_it_to_the_modules() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module example {}");
        Path pins = root.resolve("jenesis.plugins.pin.properties");
        Project.ofEnvironment(new Environment(settings), root)
                .target(root.resolve("target"))
                .plugins(new ProjectPlugins().pins(pins)
                        .resolutions(new LinkedHashMap<>(Map.of(
                                "check", new Resolved("check/runtime/module/build.jenesis/0.16.0").asModule("check"))))
                        .preprocess("check", (preprocess, _) -> preprocess.addModule("dependencies", (dependencies, _) ->
                                dependencies.addStep("resolve", new Resolved("check:tool/runtime/maven/org.example/tool/3.0")))))
                .build(Project.PIN);

        assertThat(SequencedProperties.ofFiles(pins).getProperty("check:tool/maven/org.example/tool"))
                .as("pin pins the tool a preprocessor resolved")
                .isEqualTo("3.0 SHA-256/xyz");
        List<String> arguments;
        try (Stream<Path> walk = Files.walk(root.resolve("target/build/modules"))) {
            arguments = walk.filter(path -> path.getFileName().toString().equals("arguments.properties"))
                    .map(path -> {
                        try {
                            return Files.readString(path);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    })
                    .toList();
        }
        assertThat(arguments)
                .as("the modules are built after the preprocessor, but are not handed what it resolved")
                .isNotEmpty()
                .noneMatch(argument -> argument.contains("preprocess"));
    }

    @Test
    public void refuses_asciidoctor_properties_that_name_no_documents_naming_the_key() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("build.jenesis")).resolve("asciidoctor.properties"), "");

        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(settings), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("names no documents")
                .hasMessageContaining("documents=../docs");
    }

    @Test
    public void switches_asciidoctor_on_by_its_properties_alone_never_by_the_documents() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("docs")).resolve("index.adoc"), "= Index\n");

        assertThat(Project.ofEnvironment(new Environment(settings), root).plugins().transforms())
                .as("documents alone switch nothing on")
                .doesNotContainKey("asciidoctor");

        Files.writeString(Files.createDirectories(root.resolve("build.jenesis")).resolve("asciidoctor.properties"),
                "documents=../docs\n");
        assertThat(Project.ofEnvironment(new Environment(settings), root).plugins().transforms())
                .as("the properties switch Asciidoctor on")
                .containsKey("asciidoctor");
    }

    @Test
    public void switches_the_gradle_plugin_markers_on_by_their_properties_in_a_configuration_folder() throws IOException {
        Files.createDirectories(root.resolve("src/main/resources/META-INF/gradle-plugins"))
                .resolve("com.example.greet.properties")
                .toFile()
                .createNewFile();

        assertThat(Project.ofEnvironment(new Environment(settings), root).plugins().supplements())
                .as("a plugin descriptor among the resources switches nothing on")
                .doesNotContainKey("gradleplugin");

        Files.writeString(Files.createDirectories(root.resolve("build.jenesis")).resolve("gradleplugin.properties"), "");
        assertThat(Project.ofEnvironment(new Environment(settings), root).plugins().supplements())
                .as("the properties stage the markers after the stock staging")
                .containsKey("gradleplugin");

        Map<String, String> switchedOff = new HashMap<>(settings);
        switchedOff.put("gradleplugin.artifact", "false");
        assertThat(Project.ofEnvironment(new Environment(switchedOff), root).plugins().supplements())
                .as("jenesis.gradleplugin.artifact switches the markers off")
                .doesNotContainKey("gradleplugin");
    }

    @Test
    public void switches_jreleaser_on_by_a_configuration_folder_never_by_the_project_root() throws IOException {
        Files.writeString(root.resolve("jreleaser.yml"), "project:\n  name: example\n");

        assertThat(Project.ofEnvironment(new Environment(settings), root).plugins().releasers())
                .as("a jreleaser.yml at the root is JReleaser's own, so it switches nothing on")
                .doesNotContainKey("jreleaser");

        Files.writeString(Files.createDirectories(root.resolve("build.jenesis")).resolve("jreleaser.yml"),
                "project:\n  name: example\n");
        assertThat(Project.ofEnvironment(new Environment(settings), root).plugins().releasers())
                .as("one in a configuration folder switches JReleaser on")
                .containsKey("jreleaser");
    }

    @Test
    public void switches_an_official_plugin_off_by_the_setting_named_after_its_part_of_the_build() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("build.jenesis")).resolve("jreleaser.yml"),
                "project:\n  name: example\n");
        Map<String, String> switchedOff = new HashMap<>(settings);
        switchedOff.put("jreleaser.release", "false");

        assertThat(Project.ofEnvironment(new Environment(switchedOff), root).plugins().releasers())
                .as("an official plugin is switched off by jenesis.<name>.<part>")
                .doesNotContainKey("jreleaser");
    }

    @Test
    public void switches_a_declared_plugin_by_its_declared_setting_never_by_the_official_one_of_its_name() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), "pmd+postprocess/transform=./linter\n");
        Files.createDirectories(root.resolve("linter"));
        Map<String, String> official = new HashMap<>(settings), declared = new HashMap<>(settings);
        official.put("pmd.check", "false");
        declared.put("plugin.pmd", "false");

        assertThat(Project.ofEnvironment(new Environment(official), root).plugins().transforms())
                .as("the official plugin's switch leaves a declared plugin of its name in")
                .containsKey("plugin.pmd");
        assertThat(Project.ofEnvironment(new Environment(declared), root).plugins().transforms())
                .as("a declared plugin is switched by jenesis.plugin.<name>")
                .doesNotContainKey("plugin.pmd");
    }

    @Test
    public void runs_an_official_and_a_declared_plugin_of_one_name_side_by_side() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), "jreleaser+release=./releaser\n");
        Files.createDirectories(root.resolve("releaser"));
        Files.writeString(Files.createDirectories(root.resolve("build.jenesis")).resolve("jreleaser.yml"),
                "project:\n  name: example\n");

        Project project = Project.ofEnvironment(new Environment(settings), root);
        assertThat(project.plugins().releasers())
                .as("the declared plugin is plugin.jreleaser, so it takes nothing from the official one")
                .containsOnlyKeys("jreleaser", "plugin.jreleaser");
        assertThat(project.plugins().resolutions())
                .as("each resolves and pins in a group of its own")
                .containsOnlyKeys("jreleaser", "plugin.jreleaser");
    }

    @Test
    public void refuses_jreleaser_properties_that_name_no_configuration_naming_the_key() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("build.jenesis")).resolve("jreleaser.properties"),
                "JRELEASER_GITHUB_TOKEN=unused\n");

        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(settings), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("names no configuration")
                .hasMessageContaining("configuration=../jreleaser.yml");
    }

    @Test
    public void reads_no_asciidoctor_properties_once_asciidoctor_is_switched_off() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("build.jenesis")).resolve("asciidoctor.properties"), "");
        Map<String, String> switched = new HashMap<>(settings);
        switched.put("asciidoctor.documentation", "false");

        assertThat(Project.ofEnvironment(new Environment(switched), root)).isNotNull();
    }

    private record Resolved(String dependency) implements BuildStep {

        @Override
        public CompletionStage<BuildStepResult> apply(Executor executor,
                                                      BuildStepContext context,
                                                      SequencedMap<String, BuildStepArgument> arguments) throws IOException {
            SequencedProperties dependencies = new SequencedProperties();
            dependencies.setProperty(dependency, "missing.jar SHA-256/xyz");
            dependencies.store(context.next().resolve(BuildStep.DEPENDENCIES));
            return CompletableFuture.completedStage(new BuildStepResult());
        }
    }

    private SequencedProperties metadataValues(Project project) throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module example {}");
        Path target = root.resolve("target");
        project.root(root).target(target).build(Project.METADATA);
        SequencedProperties values = new SequencedProperties();
        try (Stream<Path> walk = Files.walk(target)) {
            for (Path file : walk.filter(path -> path.getFileName().toString().equals(BuildStep.METADATA)).toList()) {
                values.putAll(SequencedProperties.ofFiles(file));
            }
        }
        return values;
    }

    @Test
    public void auto_detects_maven_from_pom_xml() throws IOException {
        Files.writeString(root.resolve("pom.xml"), "<project/>");
        assertThat(Project.Layout.of(root)).isSameAs(Project.Layout.MAVEN);
    }

    @Test
    public void auto_detects_modular_from_module_info() throws IOException {
        Path sources = Files.createDirectory(root.resolve("sources"));
        Files.writeString(sources.resolve("module-info.java"), "module example {}");
        assertThat(Project.Layout.of(root)).isSameAs(Project.Layout.MODULAR_TO_MAVEN);
    }

    @Test
    public void auto_prefers_maven_when_both_are_present() throws IOException {
        Files.writeString(root.resolve("pom.xml"), "<project/>");
        Path sources = Files.createDirectory(root.resolve("sources"));
        Files.writeString(sources.resolve("module-info.java"), "module example {}");
        assertThat(Project.Layout.of(root)).isSameAs(Project.Layout.MAVEN);
    }

    @Test
    public void auto_detects_no_layout_when_neither_descriptor_is_present() throws IOException {
        assertThat(Project.Layout.of(root)).isSameAs(Project.Layout.UNDESCRIBED);
    }

    @Test
    public void auto_skips_module_info_under_a_nested_build_marker() throws IOException {
        Path nested = Files.createDirectory(root.resolve("nested"));
        Files.createFile(nested.resolve(BuildExecutor.SKIP_MARKER));
        Files.writeString(nested.resolve("module-info.java"), "module hidden {}");
        Files.writeString(root.resolve("pom.xml"), "<project/>");
        assertThat(Project.Layout.of(root)).isSameAs(Project.Layout.MAVEN);
    }

    @Test
    public void build_throws_when_no_descriptor_is_detected() {
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(settings), root).target(root.resolve("target")).build())
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .rootCause()
                .hasMessageContaining("No build descriptor found")
                .hasMessageContaining("skill/migrate");
    }

    @Test
    public void prints_the_briefing_before_a_descriptor_is_written() throws IOException {
        List<String> printed = new CopyOnWriteArrayList<>();
        Project.ofEnvironment(new Environment(settings).out(printed::add), root)
                .target(root.resolve("target"))
                .build(Project.SKILL + "/migrate", Project.HELP);
        assertThat(String.join("\n", printed))
                .contains("Migrate a Maven or Gradle build")
                .contains("no pom.xml or module-info.java yet");
    }

    @Test
    public void prints_the_migration_task_a_user_hands_an_agent_apart_from_the_briefing() throws IOException {
        List<String> prompt = new ArrayList<>();
        Project.ofEnvironment(new Environment(settings).out(prompt::add), root)
                .target(root.resolve("target"))
                .build(Project.PROMPT + "/migrate");
        assertThat(prompt)
                .as("the task is printed as one plain text")
                .filteredOn(line -> line.startsWith("Migrate the build of this project to Jenesis"))
                .singleElement(InstanceOfAssertFactories.STRING)
                .contains("java build/jenesis/Make.java skill/migrate", "summary of the migration", "shading")
                .doesNotContain("\u001B");
        List<String> briefing = new CopyOnWriteArrayList<>();
        Project.ofEnvironment(new Environment(settings).out(briefing::add), root)
                .target(root.resolve("target"))
                .build(Project.SKILL);
        assertThat(briefing)
                .as("an agent reading the briefing is not handed the task")
                .noneMatch(page -> page.startsWith("Migrate the build of this project"));
    }

    @Test
    public void every_page_and_demo_a_skill_page_names_exists() throws IOException {
        List<String> printed = new CopyOnWriteArrayList<>();
        Project.ofEnvironment(new Environment(settings).out(printed::add), root)
                .target(root.resolve("target"))
                .build(Project.SKILL);
        String pages = String.join("\n", printed);
        SequencedSet<String> named = Pattern.compile("skill/([a-z]+)").matcher(pages).results()
                .map(match -> match.group(1))
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(named).contains("start", "migrate", "demos");
        for (String page : named) {
            List<String> single = new ArrayList<>();
            Project.ofEnvironment(new Environment(settings).out(single::add), root)
                    .target(root.resolve("target"))
                    .build(Project.SKILL + "/" + page);
            assertThat(single)
                    .as("skill/%s names a page that is printed on its own", page)
                    .anyMatch(text -> text.startsWith("# Jenesis "));
        }
        Path demo = Path.of("demo");
        assertThat(demo).as("the tests run from the root of the repository, beside its demos").isDirectory();
        SequencedSet<String> folders;
        try (Stream<Path> listed = Files.list(demo)) {
            folders = listed.map(folder -> folder.getFileName().toString())
                    .filter(folder -> folder.matches("demo-\\d{2}-.+"))
                    .collect(Collectors.toCollection(TreeSet::new));
        }
        Set<String> numbers = folders.stream().map(folder -> folder.substring(5, 7)).collect(Collectors.toSet());
        Pattern.compile("\\((\\d{2}(?:, \\d{2})*)\\)").matcher(pages).results()
                .flatMap(match -> Stream.of(match.group(1).split(", ")))
                .forEach(number -> assertThat(numbers).as("demo %s, named in parentheses", number).contains(number));
        Pattern.compile("demo-(\\d{2})((?:-[a-z0-9]+)*)").matcher(pages).results()
                .forEach(match -> assertThat(folders)
                        .as("%s, named by its folder", match.group())
                        .anyMatch(folder -> folder.equals(match.group()) || folder.startsWith(match.group() + "-")));
        String recipes = printed.stream().filter(page -> page.startsWith("# Jenesis - Copy a demo")).findFirst().orElseThrow();
        Matcher count = Pattern.compile("(\\d+) demos under `demo/`").matcher(recipes);
        assertThat(count.find()).isTrue();
        assertThat(Integer.parseInt(count.group(1))).as("the demos the page counts").isEqualTo(folders.size());
        String listing = recipes.substring(count.end());
        Pattern.compile("\\b(\\d{2})\\b").matcher(listing).results()
                .forEach(match -> assertThat(numbers).as("demo %s of skill/demos", match.group(1)).contains(match.group(1)));
        Pattern.compile("(?<!, )\\b(\\d{2}) ([a-z][a-z0-9-]*[a-z0-9])\\b(?![*-])").matcher(listing).results()
                .forEach(match -> assertThat(folders)
                        .as("demo %s of skill/demos is named for its folder", match.group(1))
                        .contains("demo-" + match.group(1) + "-" + match.group(2)));
    }

    @Test
    public void packages_only_the_compiled_sources_of_a_maven_source_directory_beside_its_resources() throws IOException {
        Files.writeString(root.resolve("pom.xml"), """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>demo</groupId>
                    <artifactId>templated</artifactId>
                    <version>1</version>
                </project>
                """);
        Path sources = Files.createDirectories(root.resolve("src/main/java/demo"));
        Files.writeString(sources.resolve("Hello.java"), "package demo; public class Hello { }\n");
        Files.writeString(sources.resolve("Hello.java.in"), "template");
        Files.writeString(Files.createDirectories(root.resolve("src/main/resources/demo")).resolve("hello.txt"), "hello");
        Path target = root.resolve("target");
        Project.ofEnvironment(new Environment(settings), root)
                .target(target)
                .layout(Project.Layout.MAVEN)
                .build(Project.BUILD);
        Path jar;
        try (Stream<Path> files = Files.walk(target)) {
            jar = files.filter(file -> file.toString().endsWith(".jar") && file.getParent().endsWith("output/artifacts"))
                    .findFirst()
                    .orElseThrow();
        }
        try (JarFile file = new JarFile(jar.toFile())) {
            assertThat(file.stream().map(JarEntry::getName).toList())
                    .contains("demo/Hello.class", "demo/hello.txt")
                    .as("a file of the source directory that no compiler reads stays out of the jar, as with Maven")
                    .doesNotContain("demo/Hello.java.in");
        }
    }

    @Test
    public void runs_transform_and_inspect_without_a_plugin_in_each_concrete_layout() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module demo.empty { }\n");
        Files.writeString(root.resolve("pom.xml"), """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>demo</groupId>
                    <artifactId>empty</artifactId>
                    <version>1</version>
                </project>
                """);
        for (Project.Layout layout : List.of(Project.Layout.MAVEN, Project.Layout.MODULAR, Project.Layout.MODULAR_TO_MAVEN)) {
            SequencedMap<String, Path> outputs = Project.ofEnvironment(new Environment(settings), root)
                    .target(root.resolve("target-" + layout.hashCode()))
                    .layout(layout)
                    .build(Project.BUILD + "/" + ProjectPlugins.POSTPROCESS);
            assertThat(outputs.keySet())
                    .as("build/postprocess is a selector of every layout, and adds nothing without a transform or an inspection")
                    .noneMatch(key -> key.startsWith(Project.BUILD + "/" + ProjectPlugins.POSTPROCESS + "/"));
        }
    }

    @Test
    public void runs_each_hook_of_the_whole_project_where_it_belongs_in_each_concrete_layout() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module demo.empty { }\n");
        Files.writeString(root.resolve("pom.xml"), """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>demo</groupId>
                    <artifactId>empty</artifactId>
                    <version>1</version>
                </project>
                """);
        for (Project.Layout layout : List.of(Project.Layout.MAVEN, Project.Layout.MODULAR, Project.Layout.MODULAR_TO_MAVEN)) {
            Project project = Project.ofEnvironment(new Environment(settings), root)
                    .target(root.resolve("target-" + layout.hashCode()))
                    .layout(layout);
            assertThatThrownBy(() -> project.plugins(new ProjectPlugins().preprocess("gate", (_, _, _) -> {
                throw new IllegalStateException("the gate refuses");
            })).build(Project.BUILD))
                    .as("a preprocessor runs as part of build and stops it")
                    .rootCause()
                    .hasMessage("the gate refuses");
            assertThat(project.plugins(new ProjectPlugins().release("announce", (_, _, _) ->
                    CompletableFuture.completedStage(new BuildStepResult()))).build(Project.RELEASE).keySet())
                    .as("a releaser runs within release")
                    .anyMatch(key -> key.startsWith(Project.RELEASE + "/" + ProjectPlugins.CUSTOM + "/announce"));
            SequencedMap<String, Path> staged = project.plugins(new ProjectPlugins().transform("site", (_, context, _) -> {
                Path page = context.next().resolve("project/site/index.html");
                Files.createDirectories(page.getParent());
                Files.writeString(page, "site");
                return CompletableFuture.completedStage(new BuildStepResult());
            })).build(Project.STAGE);
            assertThat(staged.get(Project.STAGE + "/" + ProjectPlugins.PROJECT).resolve("site/index.html"))
                    .as("what a transform places in the project is staged as it stands")
                    .hasContent("site");
            Project benched = project.plugins(new ProjectPlugins().goal("bench", (_, _, _) ->
                    CompletableFuture.completedStage(new BuildStepResult())));
            assertThat(benched.build().keySet())
                    .as("a goal runs only when it is named")
                    .noneMatch(key -> key.startsWith(Project.PLUGIN + "/"));
            SequencedMap<String, Path> summed = project.plugins(new ProjectPlugins().supplement("checksums", (_, context, _) -> {
                Files.writeString(Files.createDirectories(context.next().resolve("project")).resolve("SHA256SUMS"), "sums");
                return CompletableFuture.completedStage(new BuildStepResult());
            })).build(Project.STAGE);
            assertThat(summed.get(Project.STAGE + "/" + ProjectPlugins.PROJECT).resolve("SHA256SUMS"))
                    .as("what a transform of stage adds joins the staged tree it names")
                    .hasContent("sums");
            assertThat(benched.build(Project.PLUGIN + "/bench").keySet())
                    .anyMatch(key -> key.startsWith(Project.PLUGIN + "/bench"));
        }
    }

    @Test
    public void layout_setter_round_trips_each_concrete_layout() {
        for (Project.Layout layout : List.of(Project.Layout.MAVEN, Project.Layout.MODULAR, Project.Layout.MODULAR_TO_MAVEN)) {
            assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).layout(layout).layout()).isSameAs(layout);
        }
    }

    @Test
    public void system_property_picks_each_concrete_layout() {
        Map<String, Project.Layout> cases = Map.of(
                "maven", Project.Layout.MAVEN,
                "modular", Project.Layout.MODULAR,
                "modular_to_maven", Project.Layout.MODULAR_TO_MAVEN);
        cases.forEach((name, layout) -> {
            assertThat(Project.ofEnvironment(new Environment(Map.of("project.layout", name)), Path.of(".")).layout())
                    .as("layout=%s", name)
                    .isSameAs(layout);
        });
    }

    @Test
    public void explicit_layout_overrides_system_property() {
        assertThat(Project.ofEnvironment(new Environment(Map.of("project.layout", "maven")), Path.of(".")).layout(Project.Layout.MODULAR).layout())
                .isSameAs(Project.Layout.MODULAR);
    }

    @Test
    public void system_property_rejects_unknown_layout() {
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(Map.of("project.layout", "nonsense")), Path.of(".")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown layout");
    }

    @Test
    public void skip_tests_setter_skips_tests() {
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).tests(false).tests()).isFalse();
    }

    @Test
    public void defaults_keep_tests_enabled() {
        Project project = Project.ofEnvironment(new Environment(settings), Path.of("."));
        assertThat(project.tests()).isTrue();
    }

    @Test
    public void default_target_is_build() {
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).defaultTarget()).containsExactly("build");
    }

    @Test
    public void lists_every_setting_in_force_as_it_forwards_them_into_a_container() {
        List<String> printed = new ArrayList<>();
        Project.perform(new Environment(Map.of("platform.fips", "true", "project.version", "1")).out(printed::add),
                root,
                new LinkedHashSet<>(),
                Project.PROPERTIES);
        assertThat(printed)
                .as("a setting named by a pattern is in force as much as one the catalogue lists")
                .contains("jenesis.platform.fips=true", "jenesis.project.version=1");
    }

    @Test
    public void help_sends_a_coding_agent_to_the_briefing_before_anything_else() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module example {}");
        List<String> printed = new ArrayList<>();
        assertThat(Project.perform(new Environment(Map.of("project.target", root.resolve("target").toString())).out(printed::add), root, new LinkedHashSet<>(), Project.HELP)).isEmpty();
        String help = String.join("\n", printed);
        assertThat(help.indexOf("skill/start"))
                .as("an agent reads help from the top, so the way to its own briefing comes before the configuration")
                .isPositive()
                .isLessThan(help.indexOf("Active configuration:"));
    }

    @Test
    public void skill_start_prints_an_overview_that_names_the_pages_rather_than_their_contents() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module example {}");
        List<String> printed = new ArrayList<>();
        assertThat(Project.perform(new Environment(Map.of("project.target", root.resolve("target").toString())).out(printed::add), root, new LinkedHashSet<>(), Project.SKILL + "/start")).isEmpty();
        assertThat(String.join("\n", printed))
                .contains("## Essentials", "skill/tags", "skill/plugins")
                .as("the overview is what every task needs, so a page's depth stays on the page")
                .doesNotContain("@jenesis.layer <name>");
    }

    @Test
    public void skill_start_leads_to_the_quiet_loop_on_one_module_and_one_test_class() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module example {}");
        List<String> printed = new ArrayList<>();
        assertThat(Project.perform(new Environment(Map.of("project.target", root.resolve("target").toString(),
                "print.progress", "false")).out(printed::add), root, new LinkedHashSet<>(), Project.SKILL + "/start")).isEmpty();
        String briefing = String.join("\n", printed);
        assertThat(briefing.substring(briefing.indexOf("## Essentials"), briefing.indexOf("## Pages")))
                .as("an agent acts on the quiet one-module loop without opening another page")
                .contains("java -Djenesis.print.progress=false -Djenesis.test.summary \\",
                        "build/jenesis/Make.java +<module>",
                        "-Djenesis.test.filter='.*GreeterTest' \\",
                        "[TESTS]     greeter: 12 tests found, 12 successful, 0 failed, 0 skipped, 0 aborted in 1.48 seconds",
                        "exits 0",
                        "exits 1",
                        "builds the modules it needs without",
                        "-Djenesis.test.force=true runs a",
                        "end with one");
        assertThat(briefing.getBytes(StandardCharsets.UTF_8).length)
                .as("the page is handed to an agent in full before it starts, so every line of it costs")
                .isLessThan(4096);
    }

    @Test
    public void skill_prints_every_page_its_overview_names() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module example {}");
        List<String> overview = new ArrayList<>();
        Project.perform(new Environment(Map.of("project.target", root.resolve("target").toString())).out(overview::add), root, new LinkedHashSet<>(), Project.SKILL + "/start");
        List<String> pages = String.join("\n", overview).lines()
                .map(String::strip)
                .filter(line -> line.startsWith(Project.SKILL + "/"))
                .map(line -> line.split("\\s+")[0])
                .toList();
        assertThat(pages).hasSizeGreaterThan(5);
        for (String page : pages) {
            List<String> printed = new ArrayList<>();
            assertThat(Project.perform(new Environment(Map.of("project.target", root.resolve("target").toString())).out(printed::add), root, new LinkedHashSet<>(), page))
                    .as(page)
                    .isEmpty();
            assertThat(printed).as(page).anyMatch(text -> text.startsWith("# Jenesis - "));
            assertThat(String.join("\n", printed)).as(page).doesNotContain("## Essentials");
        }
    }

    @Test
    public void a_source_that_does_not_compile_is_reported_without_a_stack_trace() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module example {}");
        Files.writeString(Files.createDirectories(root.resolve("sources/example")).resolve("Broken.java"), "package example; class Broken { int value = missing; }");
        List<String> errors = new ArrayList<>();
        assertThat(Project.perform(new Environment(Map.of("project.target", root.resolve("target").toString())).err(errors::add), root, new LinkedHashSet<>()))
                .isNull();
        assertThat(errors)
                .anyMatch(line -> line.startsWith("Failed to execute "))
                .anyMatch(line -> line.contains("Broken.java") && line.contains("error:"))
                .as("a process that fails is answered by its report, as a frame of the engine says nothing about the project")
                .noneMatch(line -> line.startsWith("\tat "));
    }

    @Test
    public void a_module_selector_naming_a_folder_with_a_slash_is_refused_naming_its_spelling() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module example {}");
        Files.createDirectories(root.resolve("plugins/rest"));
        List<String> errors = new ArrayList<>();
        assertThat(Project.perform(new Environment(Map.of("project.target", root.resolve("target").toString())).err(errors::add), root, new LinkedHashSet<>(), "+plugins/rest+plugins/other"))
                .isNull();
        assertThat(errors)
                .anyMatch(line -> line.contains("names the folder plugins/rest with a /") && line.contains("as +plugins+rest"))
                .as("a selector that cannot be read is answered by what to write, without a stack trace")
                .noneMatch(line -> line.startsWith("\tat "));
    }

    @Test
    public void skill_names_its_pages_when_one_does_not_exist() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module example {}");
        List<String> errors = new ArrayList<>();
        assertThat(Project.perform(new Environment(Map.of("project.target", root.resolve("target").toString())).err(errors::add), root, new LinkedHashSet<>(), "skill/nonsense"))
                .isNull();
        assertThat(errors).anyMatch(line -> line.contains("Unknown selector: nonsense - expected one of [start, invoke, layout"));
    }

    @Test
    public void a_failed_build_ends_by_naming_help_as_the_way_on() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module example {}");
        List<String> errors = new ArrayList<>();
        assertThat(Project.perform(new Environment(Map.of("project.target", root.resolve("target").toString())).err(errors::add), root, new LinkedHashSet<>(), "nonsense"))
                .isNull();
        assertThat(errors)
                .as("help names the briefing of a coding agent in its second line, so the failure needs to name help alone")
                .last()
                .isEqualTo("The build failed with the error above; `help` explains how to run Jenesis.");
    }

    @Test
    public void skill_alone_prints_every_page() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module example {}");
        List<String> printed = new CopyOnWriteArrayList<>();
        assertThat(Project.perform(new Environment(Map.of("project.target", root.resolve("target").toString())).out(printed::add), root, new LinkedHashSet<>(), Project.SKILL))
                .isEmpty();
        assertThat(printed.stream().filter(page -> page.startsWith("# Jenesis - ")))
                .as("each page is printed as one text, so pages printed at once never tear one another")
                .hasSize(15)
                .allMatch(page -> page.strip().endsWith("java build/jenesis/Make.java skill/start"));
        assertThat(String.join("\n", printed)).contains("## Essentials");
    }

    @Test
    public void skill_registry_names_what_replaces_a_maven_plugin_and_its_gradle_counterpart() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module example {}");
        List<String> printed = new ArrayList<>();
        assertThat(Project.perform(new Environment(Map.of("project.target", root.resolve("target").toString())).out(printed::add), root, new LinkedHashSet<>(), Project.SKILL + "/registry")).isEmpty();
        assertThat(String.join("\n", printed))
                .as("a migrating build is read plugin by plugin, so each line starts from the plugin it replaces")
                .contains("maven-checkstyle-plugin / checkstyle -> checkstyle.properties (38)", "skill/extend");
    }

    @Test
    public void configuration_defaults_to_build_jenesis_under_the_root() {
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).configuration())
                .containsExactly(Path.of(".").resolve("build.jenesis"));
    }

    @Test
    public void empty_configuration_property_skips_the_global_configuration() {
        assertThat(Project.ofEnvironment(new Environment(Map.of("project.configuration", "")), Path.of(".")).configuration()).isEmpty();
    }

    @Test
    public void boms_default_to_the_configuration() {
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).boms())
                .containsExactly(Path.of(".").resolve("build.jenesis"));
        settings.put("project.configuration", "config");
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).boms()).containsExactly(Path.of("config"));
    }

    @Test
    public void boms_property_overrides_the_configuration() {
        settings.put("project.boms", "platform");
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).boms()).containsExactly(Path.of("platform"));
        settings.put("project.boms", "");
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).boms()).isEmpty();
    }

    @Test
    public void boms_wither_replaces_the_locations() {
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).boms(Path.of("platform")).boms()).containsExactly(Path.of("platform"));
    }

    @Test
    public void configuration_reference_splices_the_default() {
        assertThat(Project.ofEnvironment(new Environment(Map.of("project.configuration", "shared,@")), Path.of(".")).configuration())
                .containsExactly(Path.of("shared"), Path.of(".").resolve("build.jenesis"));
    }

    @Test
    public void configuration_named_reference_splices_a_property_value() {
        assertThat(Project.ofEnvironment(new Environment(Map.of("test.sample.key", "shared,extra", "project.configuration", "@test.sample.key,@")), Path.of(".")).configuration())
                .containsExactly(Path.of("shared"),
                        Path.of("extra"),
                        Path.of(".").resolve("build.jenesis"));
    }

    @Test
    public void configuration_fails_on_unresolved_reference() {
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(Map.of("project.configuration", "@test.sample.unset")), Path.of(".")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unresolved location reference: @test.sample.unset");
    }

    @Test
    public void configuration_fails_on_circular_reference() {
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(Map.of("test.sample.a", "@test.sample.b", "test.sample.b", "@test.sample.a", "project.configuration", "@test.sample.a")), Path.of(".")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Circular location reference: @test.sample.a");
    }

    @Test
    public void boms_reference_splices_the_configuration() {
        assertThat(Project.ofEnvironment(new Environment(Map.of("project.configuration", "config", "project.boms", "platform,@")), Path.of(".")).boms())
                .containsExactly(Path.of("platform"), Path.of("config"));
    }

    @Test
    public void scoped_configuration_folders_precede_the_module_and_project_folders() throws IOException {
        Path scoped = Files.createDirectories(root.resolve("module/src/main/build.jenesis"));
        Path module = Files.createDirectories(root.resolve("module/build.jenesis"));
        Path shared = Files.createDirectories(root.resolve("config"));
        SequencedSet<Path> folders = Project.Layout.configurations(
                Arrays.asList(
                        root.resolve("module/src/main/build.jenesis"),
                        root.resolve("module/src/main/missing"),
                        root.resolve("module/build.jenesis"),
                        null),
                new LinkedHashSet<>(List.of(shared)),
                Collections.emptyNavigableSet());
        assertThat(folders).containsExactly(
                scoped.toAbsolutePath().normalize(),
                module.toAbsolutePath().normalize(),
                shared.toAbsolutePath().normalize());
    }

    @Test
    public void configuration_folders_are_absolute_deduplicated_and_must_exist() throws IOException {
        Path existing = Files.createDirectories(root.resolve("module").resolve("config"));
        SequencedSet<Path> folders = Project.Layout.configurations(
                root.resolve("module").resolve("config"),
                new LinkedHashSet<>(Arrays.asList(
                        root.resolve("module/config"),
                        root.resolve("missing"),
                        null)),
                Collections.emptyNavigableSet());
        assertThat(folders).hasSize(1);
        Path only = folders.getFirst();
        assertThat(only.isAbsolute()).isTrue();
        assertThat(only).isEqualTo(existing.toAbsolutePath().normalize());
    }

    @Test
    public void profiles_are_the_selected_profile_names() throws IOException {
        settings.put("make.profiles", "release, supply-chain.properties");
        assertThat(Make.settings(root, settings).profiles())
                .containsExactly(Path.of("release"), Path.of("supply-chain"));
    }

    @Test
    public void profiles_default_to_empty_without_a_selection() {
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).profiles()).isEmpty();
    }

    @Test
    public void profiles_wither_round_trips() {
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).profiles(Path.of("release"), Path.of("ci")).profiles())
                .containsExactly(Path.of("release"), Path.of("ci"));
    }

    @Test
    public void profile_folders_precede_plain_folders_module_before_root() throws IOException {
        Path moduleConfig = Files.createDirectories(root.resolve("module").resolve("config"));
        Path rootConfig = Files.createDirectories(root.resolve("root"));
        Path moduleProfile = Files.createDirectories(moduleConfig.resolve("release"));
        Path rootProfile = Files.createDirectories(rootConfig.resolve("release"));
        SequencedSet<Path> folders = Project.Layout.configurations(
                moduleConfig,
                new LinkedHashSet<>(List.of(rootConfig)),
                new LinkedHashSet<>(List.of(Path.of("release"))));
        assertThat(folders).containsExactly(
                moduleProfile.toAbsolutePath().normalize(),
                rootProfile.toAbsolutePath().normalize(),
                moduleConfig.toAbsolutePath().normalize(),
                rootConfig.toAbsolutePath().normalize());
    }

    @Test
    public void default_target_can_be_overridden() {
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).defaultTarget("foo", "bar").defaultTarget())
                .containsExactly("foo", "bar");
    }

    @Test
    public void a_project_is_built_from_the_folder_it_is_given() {
        assertThat(Project.ofEnvironment(new Environment(settings), root).root()).isEqualTo(root);
    }

    @Test
    public void system_property_overrides_target() {
        assertThat(Project.ofEnvironment(new Environment(Map.of("project.target", "custom-target")), Path.of(".")).target()).isEqualTo(Path.of("custom-target"));
    }

    @Test
    public void target_is_absolute_where_processes_run_in_another_folder(@TempDir Path directory) {
        assertThat(Project.ofEnvironment(new Environment(Map.of("process.directory", directory.toString())), Path.of(".")).target())
                .as("a process started in another folder resolves a relative path against that folder")
                .isEqualTo(Path.of("target").toAbsolutePath().normalize());
    }

    @Test
    public void target_is_relative_where_processes_run_in_the_working_directory() {
        assertThat(Project.ofEnvironment(new Environment(Map.of("process.directory", ".")), Path.of(".")).target()).isEqualTo(Path.of("target"));
    }

    @Test
    public void system_property_overrides_artifacts() {
        assertThat(Project.ofEnvironment(new Environment(Map.of("project.artifacts", "custom-artifacts")), Path.of(".")).artifacts()).isEqualTo(Path.of("custom-artifacts"));
    }

    @Test
    public void local_build_cache_is_disabled_by_default() {
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).cache()).isNull();
    }

    @Test
    public void local_build_cache_rejects_a_uri_value() {
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(Map.of("project.cache", "file:///tmp/cache")), Path.of("."))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    public void empty_property_enables_local_build_cache_at_default_location() {
        BuildExecutorCache cache = Project.ofEnvironment(new Environment(Map.of("make.root", root.toString(), "project.cache", "")), Path.of(".")).cache();
        assertThat(cache).isInstanceOf(BuildExecutorFileCache.class);
        assertThat(((BuildExecutorFileCache) cache).root().endsWith(Path.of(".jenesis", "cache"))).isTrue();
    }

    @Test
    public void system_property_overrides_local_build_cache_location() {
        BuildExecutorCache cache = Project.ofEnvironment(new Environment(Map.of("make.root", root.toString(), "project.cache", "custom-cache")), Path.of(".")).cache();
        assertThat(cache).isInstanceOf(BuildExecutorFileCache.class);
        assertThat(((BuildExecutorFileCache) cache).root().endsWith(Path.of("custom-cache"))).isTrue();
    }

    @Test
    public void default_digest_is_sha_256() {
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).hashFunction()).isEqualTo(new HashDigestFunction("SHA-256"));
    }

    @Test
    public void system_property_overrides_digest() {
        assertThat(Project.ofEnvironment(new Environment(Map.of("project.digest", "SHA-512")), Path.of(".")).hashFunction())
                .isEqualTo(new HashDigestFunction("SHA-512"));
    }

    @Test
    public void digest_can_be_overridden() {
        HashDigestFunction digest = new HashDigestFunction("SHA-512");
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).hashFunction(digest).hashFunction()).isSameAs(digest);
    }

    @Test
    public void default_assembler_is_set() {
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).assembler()).isNotNull();
    }

    @Test
    public void assembler_can_be_overridden() {
        MultiProjectAssembler<ProjectModuleDescriptor> custom = (_, _, _) -> AssemblyDescriptor.of((_, _) -> {}, AssemblyRequirement.of().upstream(AssemblyDescriptor.BUILD));
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).assembler(custom).assembler()).isSameAs(custom);
    }

    @Test
    public void default_layout_is_auto() {
        assertThat(Project.ofEnvironment(new Environment(settings), Path.of(".")).layout()).isSameAs(Project.Layout.AUTO);
    }

    @Test
    public void maven_layout_resolver_maps_named_and_unnamed_modules() throws IOException {
        Path target = Files.createDirectory(root.resolve("target"));
        Project project = Project.ofEnvironment(new Environment(settings), root).target(target);
        Function<String, Project.Layout.Selection> resolver = Project.Layout.MAVEN.apply(
                BuildExecutor.of(target,
                        Duration.ZERO,
                        new HashDigestFunction("MD5"),
                        BuildStepHashFunction.ofSerializationDigest("MD5"),
                        BuildExecutorCallback.nop(),
                        BuildExecutorCache.nop(),
                        false,
                        false,
                        0),
                project,
                new InferredMultiProjectAssembler());
        assertThat(resolver.apply("sources"))
                .as("a pom.xml module's tests are a module of their own, which its selector reaches where it exists,"
                        + " as mvn test -pl does")
                .isEqualTo(new Project.Layout.Selection(List.of("build/maven/compose/module/build-module-sources"),
                        List.of("build/maven/compose/module/build-testmodule-sources")));
        assertThat(resolver.apply("")).isEqualTo(new Project.Layout.Selection(List.of("build/maven/compose/module/build-module-"),
                List.of("build/maven/compose/module/build-testmodule-")));
        assertThat(resolver.apply("parent+child")).isEqualTo(new Project.Layout.Selection(
                List.of("build/maven/compose/module/build-module-parent+child"),
                List.of("build/maven/compose/module/build-testmodule-parent+child")));
    }

    @Test
    public void modular_layout_resolver_maps_named_and_unnamed_modules() throws IOException {
        Path target = Files.createDirectory(root.resolve("target"));
        Project project = Project.ofEnvironment(new Environment(settings), root).target(target);
        Function<String, Project.Layout.Selection> resolver = Project.Layout.MODULAR.apply(
                BuildExecutor.of(target,
                        Duration.ZERO,
                        new HashDigestFunction("MD5"),
                        BuildStepHashFunction.ofSerializationDigest("MD5"),
                        BuildExecutorCallback.nop(),
                        BuildExecutorCache.nop(),
                        false,
                        false,
                        0),
                project,
                new InferredMultiProjectAssembler());
        assertThat(resolver.apply("sources")).isEqualTo(Project.Layout.Selection.of("build/modules/compose/module/build-module-sources"));
        assertThat(resolver.apply("")).isEqualTo(Project.Layout.Selection.of("build/modules/compose/module/build-module-"));
        assertThat(resolver.apply("api+client/compile")).isEqualTo(Project.Layout.Selection.of("build/modules/compose/module/build-module-api+client/compile"));
    }

    @Test
    public void maven_layout_resolver_preserves_step_path_after_slash() throws IOException {
        Path target = Files.createDirectory(root.resolve("target"));
        Project project = Project.ofEnvironment(new Environment(settings), root).target(target);
        Function<String, Project.Layout.Selection> resolver = Project.Layout.MAVEN.apply(
                BuildExecutor.of(target,
                        Duration.ZERO,
                        new HashDigestFunction("MD5"),
                        BuildStepHashFunction.ofSerializationDigest("MD5"),
                        BuildExecutorCallback.nop(),
                        BuildExecutorCache.nop(),
                        false,
                        false,
                        0),
                project,
                new InferredMultiProjectAssembler());
        assertThat(resolver.apply("sources/compile/dependencies/artifacts"))
                .isEqualTo(Project.Layout.Selection.of("build/maven/compose/module/build-module-sources/compile/dependencies/artifacts"));
        assertThat(resolver.apply("/compile"))
                .isEqualTo(Project.Layout.Selection.of("build/maven/compose/module/build-module-/compile"));
    }

    @Test
    public void modular_layout_resolver_preserves_step_path_after_slash() throws IOException {
        Path target = Files.createDirectory(root.resolve("target"));
        Project project = Project.ofEnvironment(new Environment(settings), root).target(target);
        Function<String, Project.Layout.Selection> resolver = Project.Layout.MODULAR.apply(
                BuildExecutor.of(target,
                        Duration.ZERO,
                        new HashDigestFunction("MD5"),
                        BuildStepHashFunction.ofSerializationDigest("MD5"),
                        BuildExecutorCallback.nop(),
                        BuildExecutorCache.nop(),
                        false,
                        false,
                        0),
                project,
                new InferredMultiProjectAssembler());
        assertThat(resolver.apply("sources/compile/dependencies/artifacts"))
                .isEqualTo(Project.Layout.Selection.of("build/modules/compose/module/build-module-sources/compile/dependencies/artifacts"));
        assertThat(resolver.apply("/compile"))
                .isEqualTo(Project.Layout.Selection.of("build/modules/compose/module/build-module-/compile"));
    }

    @Test
    public void modular_to_maven_layout_resolver_preserves_step_path_after_slash() throws IOException {
        Path target = Files.createDirectory(root.resolve("target"));
        Project project = Project.ofEnvironment(new Environment(settings), root).target(target);
        Function<String, Project.Layout.Selection> resolver = Project.Layout.MODULAR_TO_MAVEN.apply(
                BuildExecutor.of(target,
                        Duration.ZERO,
                        new HashDigestFunction("MD5"),
                        BuildStepHashFunction.ofSerializationDigest("MD5"),
                        BuildExecutorCallback.nop(),
                        BuildExecutorCache.nop(),
                        false,
                        false,
                        0),
                project,
                new InferredMultiProjectAssembler());
        assertThat(resolver.apply("sources/compile/dependencies/artifacts"))
                .isEqualTo(Project.Layout.Selection.of("build/modules/compose/module/build-module-sources/compile/dependencies/artifacts"));
        assertThat(resolver.apply("/compile"))
                .isEqualTo(Project.Layout.Selection.of("build/modules/compose/module/build-module-/compile"));
    }

    @Test
    public void releases_the_staged_modular_tree_into_the_module_repository_it_names() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module demo.empty { }\n");
        List<String> put = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            put.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(201, -1);
            exchange.close();
        });
        server.start();
        try {
            settings.put("release.uri", "http://localhost:" + server.getAddress().getPort() + "/repository/");
            settings.put("release.publish", "true");
            settings.put("repository.insecure", "true");
            for (Project.Layout layout : List.of(Project.Layout.MODULAR, Project.Layout.MODULAR_TO_MAVEN)) {
                put.clear();
                List<String> printed = new ArrayList<>();
                Project.ofEnvironment(new Environment(settings).out(printed::add), root)
                        .target(root.resolve("target-" + layout.hashCode()))
                        .version("1.0.0")
                        .layout(layout)
                        .build(Project.RELEASE);
                assertThat(put).containsExactly("PUT /repository/module/demo.empty/1.0.0/demo.empty.jar");
                assertThat(printed).anyMatch(line -> line.contains("[RELEASED]"));
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void refuses_to_release_into_a_module_repository_without_a_version() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module demo.empty { }\n");
        settings.put("release.uri", "https://repository.invalid/repository/");
        Project project = Project.ofEnvironment(new Environment(settings), root)
                .target(root.resolve("target"))
                .layout(Project.Layout.MODULAR);
        assertThatThrownBy(() -> project.build(Project.RELEASE))
                .rootCause()
                .hasMessageContaining("jenesis.project.version");
    }

    @Test
    public void refuses_to_release_into_a_module_repository_from_a_layout_that_stages_no_modular_tree() throws IOException {
        Files.writeString(root.resolve("pom.xml"), """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>demo</groupId>
                    <artifactId>empty</artifactId>
                    <version>1</version>
                </project>
                """);
        settings.put("release.uri", "https://repository.invalid/repository/");
        Project project = Project.ofEnvironment(new Environment(settings), root)
                .target(root.resolve("target"))
                .layout(Project.Layout.MAVEN);
        assertThatThrownBy(() -> project.build(Project.RELEASE))
                .rootCause()
                .hasMessageContaining("jenesis.release.uri");
    }

    @Test
    public void releases_the_staged_maven_tree_into_the_maven_repository_it_names() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module demo.empty { }\n");
        List<String> requests = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(exchange.getRequestMethod().equals("GET") ? 404 : 201, -1);
            exchange.close();
        });
        server.start();
        try {
            settings.put("deploy.uri", "http://localhost:" + server.getAddress().getPort() + "/repository/");
            settings.put("release.publish", "true");
            settings.put("repository.insecure", "true");
            List<String> printed = new ArrayList<>();
            Project.ofEnvironment(new Environment(settings).out(printed::add), root)
                    .target(root.resolve("target"))
                    .version("1.0.0")
                    .layout(Project.Layout.MODULAR_TO_MAVEN)
                    .build(Project.RELEASE);
            assertThat(requests)
                    .contains("PUT /repository/demo/empty/demo.empty/1.0.0/demo.empty-1.0.0.jar",
                            "PUT /repository/demo/empty/demo.empty/1.0.0/demo.empty-1.0.0.jar.sha1",
                            "PUT /repository/demo/empty/demo.empty/1.0.0/demo.empty-1.0.0.pom",
                            "GET /repository/demo/empty/demo.empty/maven-metadata.xml",
                            "PUT /repository/demo/empty/demo.empty/maven-metadata.xml");
            assertThat(printed).anyMatch(line -> line.contains("[RELEASED]"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void refuses_to_release_into_a_maven_repository_from_a_layout_that_stages_no_maven_tree() throws IOException {
        Files.writeString(Files.createDirectories(root.resolve("sources")).resolve("module-info.java"), "module demo.empty { }\n");
        settings.put("deploy.uri", "https://repository.invalid/repository/");
        Project project = Project.ofEnvironment(new Environment(settings), root)
                .target(root.resolve("target"))
                .version("1.0.0")
                .layout(Project.Layout.MODULAR);
        assertThatThrownBy(() -> project.build(Project.RELEASE))
                .rootCause()
                .hasMessageContaining("jenesis.deploy.uri");
    }

    @Test
    public void modular_layout_registers_export_step() throws IOException {
        Path target = Files.createDirectory(root.resolve("target"));
        Project project = Project.ofEnvironment(new Environment(settings), root).target(target);
        BuildExecutor executor = BuildExecutor.of(target,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);

        Project.Layout.MODULAR.apply(executor, project, new InferredMultiProjectAssembler());

        executor.replaceStep(Project.EXPORT, new JenesisModuleRepositoryExport(target.resolve("module-repository")));
    }

    @Test
    public void modular_to_maven_layout_resolver_maps_named_and_unnamed_modules() throws IOException {
        Path target = Files.createDirectory(root.resolve("target"));
        Project project = Project.ofEnvironment(new Environment(settings), root).target(target);
        Function<String, Project.Layout.Selection> resolver = Project.Layout.MODULAR_TO_MAVEN.apply(
                BuildExecutor.of(target,
                        Duration.ZERO,
                        new HashDigestFunction("MD5"),
                        BuildStepHashFunction.ofSerializationDigest("MD5"),
                        BuildExecutorCallback.nop(),
                        BuildExecutorCache.nop(),
                        false,
                        false,
                        0),
                project,
                new InferredMultiProjectAssembler());
        assertThat(resolver.apply("sources")).isEqualTo(Project.Layout.Selection.of("build/modules/compose/module/build-module-sources"));
        assertThat(resolver.apply("")).isEqualTo(Project.Layout.Selection.of("build/modules/compose/module/build-module-"));
    }

    @Test
    public void build_returns_paths_for_the_default_target() throws IOException {
        Path target = Files.createDirectory(root.resolve("target"));
        Path source = Files.createDirectory(root.resolve("source"));
        Project.Layout layout = (executor, _, _) -> {
            executor.addSource(Project.BUILD, source);
            return Project.Layout.Selection::of;
        };
        SequencedMap<String, Path> result = Project.ofEnvironment(new Environment(settings), Path.of("."))
                .root(root)
                .target(target)
                .layout(layout)
                .build();
        assertThat(result).containsExactly(Map.entry(Project.BUILD, source));
    }

    @Test
    public void build_returns_paths_for_explicit_selectors() throws IOException {
        Path target = Files.createDirectory(root.resolve("target"));
        Path alpha = Files.createDirectory(root.resolve("alpha"));
        Path beta = Files.createDirectory(root.resolve("beta"));
        Project.Layout layout = (executor, _, _) -> {
            executor.addSource("alpha", alpha);
            executor.addSource("beta", beta);
            return Project.Layout.Selection::of;
        };
        SequencedMap<String, Path> result = Project.ofEnvironment(new Environment(settings), Path.of("."))
                .root(root)
                .target(target)
                .layout(layout)
                .build("beta");
        assertThat(result).containsExactly(Map.entry("beta", beta));
    }

    @Test
    public void pin_starts_the_file_it_writes_where_the_project_has_none() throws IOException {
        Path file = root.resolve("build.jenesis/pin-first.properties");
        List<Boolean> found = new ArrayList<>();
        Project.Layout layout = (executor, _, _) -> {
            executor.addModule("pin", (_, _) -> found.add(Files.exists(file)));
            executor.addModule("other", (_, _) -> found.add(Files.exists(file)));
            return Project.Layout.Selection::of;
        };
        Project project = Project.ofEnvironment(
                        new Environment(Map.of("pin.file", "build.jenesis/pin-first.properties")).root(root),
                        root)
                .target(Files.createDirectory(root.resolve("target")))
                .layout(layout);
        project.build("other");
        project.build("pin");
        assertThat(found).as("only the selector that writes the file starts it").containsExactly(false, true);
        assertThat(file).exists();
    }

    @Test
    public void a_failed_pin_leaves_no_empty_file_behind() throws IOException {
        Path file = root.resolve("build.jenesis/pin-first.properties");
        Project.Layout layout = (executor, _, _) -> {
            executor.addModule("pin", (_, _) -> {
                throw new IllegalStateException("No pin is written");
            });
            return Project.Layout.Selection::of;
        };
        Project project = Project.ofEnvironment(
                        new Environment(Map.of("pin.file", "build.jenesis/pin-first.properties")).root(root),
                        root)
                .target(Files.createDirectory(root.resolve("target")))
                .layout(layout);
        assertThatThrownBy(() -> project.build("pin")).hasStackTraceContaining("No pin is written");
        assertThat(file).as("a later build would import an empty file without a word").doesNotExist();
    }

    @Test
    public void a_pinned_bill_of_materials_is_a_pin_file_and_the_only_file_written() {
        for (Map.Entry<Map<String, String>, String> refused : List.of(
                Map.entry(Map.of("pin.bom", "flaten"), "expected keep, flatten or the path of a pin-<name>.properties file"),
                Map.entry(Map.of("pin.bom", "build.jenesis/pin-first.properties", "pin.file", "pins.properties"),
                        "Both jenesis.pin.bom and jenesis.pin.file"))) {
            Project project = Project.ofEnvironment(new Environment(refused.getKey()).root(root), root)
                    .target(root.resolve("target"))
                    .layout((_, _, _) -> Project.Layout.Selection::of);
            assertThatThrownBy(() -> project.build("pin"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(refused.getValue());
        }
    }

    @Test
    public void build_resolves_plus_prefixed_selectors_via_the_layout() throws IOException {
        Path target = Files.createDirectory(root.resolve("target"));
        Path source = Files.createDirectory(root.resolve("source"));
        Project.Layout layout = (executor, _, _) -> {
            executor.addSource("resolved", source);
            return _ -> Project.Layout.Selection.of("resolved");
        };
        SequencedMap<String, Path> result = Project.ofEnvironment(new Environment(settings), Path.of("."))
                .root(root)
                .target(target)
                .layout(layout)
                .build("+anything");
        assertThat(result).containsExactly(Map.entry("resolved", source));
    }

    @Test
    public void build_runs_what_a_plus_prefixed_selector_resolves_to_and_its_optional_selectors_where_they_exist() throws IOException {
        Path target = Files.createDirectory(root.resolve("target"));
        Path main = Files.createDirectory(root.resolve("main")),
                tests = Files.createDirectory(root.resolve("tests")),
                other = Files.createDirectory(root.resolve("other"));
        Project.Layout layout = (executor, _, _) -> {
            executor.addSource("module-main", main);
            executor.addSource("testmodule-main", tests);
            executor.addSource("module-other", other);
            return name -> new Project.Layout.Selection(List.of("module-" + name), List.of("testmodule-" + name));
        };
        Project project = Project.ofEnvironment(new Environment(settings), Path.of("."))
                .root(root)
                .target(target)
                .layout(layout);
        assertThat(project.build("+main")).containsOnly(Map.entry("module-main", main), Map.entry("testmodule-main", tests));
        assertThat(project.build("+other"))
                .as("an optional selector that names nothing selects nothing, as a module without tests has no test module")
                .containsOnlyKeys("module-other");
    }

    @Test
    public void refuses_a_project_version_that_is_no_module_version() {
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(Map.of("project.version", "bd7698f")), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("jenesis.project.version is bd7698f")
                .hasMessageContaining("--module-version");
        assertThat(Project.ofEnvironment(new Environment(Map.of("project.version", "1.2.0-3-gbd7698f")), root).version())
                .isEqualTo("1.2.0-3-gbd7698f");
    }

    @Test
    public void refuses_an_empty_project_version() {
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(Map.of("project.version", "")), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("which is no module version");
    }

    @Test
    public void reads_the_plugins_named_beside_jenesis_properties() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), """
                lint+check=./lint@lint
                greeting+binary/generated=demo.greeting
                """);
        Project project = Project.ofEnvironment(new Environment(settings), root);
        assertThat(project.assembler()).isInstanceOfSatisfying(InferredMultiProjectAssembler.class,
                assembler -> assertThat(assembler.plugins()).containsOnlyKeys("lint+check", "greeting+binary/generated"));
    }

    @Test
    public void leaves_out_a_plugin_its_setting_switches_off() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), """
                lint+check=./lint
                greeting+binary/generated=demo.greeting
                """);
        Project project = Project.ofEnvironment(new Environment(Map.of("plugin.lint", "false")), root);
        assertThat(project.assembler()).isInstanceOfSatisfying(InferredMultiProjectAssembler.class,
                assembler -> assertThat(assembler.plugins()).containsOnlyKeys("greeting+binary/generated"));
    }

    @Test
    public void hands_the_plugins_of_every_project_hook_point_to_the_project() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), """
                greeting+binary/generated=demo.greeting
                headers+preprocess=./headers
                licenses+postprocess/transform=./licenses
                audit+postprocess/inspect=demo.audit@audit
                announce+release=./announce
                bench+plugin=./bench
                sums+stage/transform=./sums
                signed+stage/inspect=./signed
                """);
        Project project = Project.ofEnvironment(new Environment(settings), root);
        assertThat(project.assembler()).isInstanceOfSatisfying(InferredMultiProjectAssembler.class,
                assembler -> assertThat(assembler.plugins()).containsOnlyKeys("greeting+binary/generated"));
        assertThat(project.plugins().preprocessors()).containsOnlyKeys("plugin.headers");
        assertThat(project.plugins().transforms()).containsOnlyKeys("plugin.licenses");
        assertThat(project.plugins().inspections()).containsOnlyKeys("plugin.audit");
        assertThat(project.plugins().releasers()).containsOnlyKeys("plugin.announce");
        assertThat(project.plugins().goals()).containsOnlyKeys("plugin.bench");
        assertThat(project.plugins().supplements()).containsOnlyKeys("plugin.sums");
        assertThat(project.plugins().audits()).containsOnlyKeys("plugin.signed");
        assertThat(project.plugins().resolutions())
                .containsOnlyKeys("plugin.headers", "plugin.licenses", "plugin.audit", "plugin.announce", "plugin.bench", "plugin.sums", "plugin.signed");
        assertThat(project.plugins().pins()).isEqualTo(root.resolve("jenesis.plugins.pin.properties"));
    }

    @Test
    public void refuses_a_plugin_of_export_which_installs_what_was_staged_and_has_no_hook_point() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), "publish+export=demo.publish\n");
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(settings), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Cannot add the plugin publish+export");
    }

    @Test
    public void still_resolves_a_plugin_of_transform_or_inspect_its_setting_switches_off() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), """
                licenses+postprocess/transform=./licenses
                audit+postprocess/inspect=demo.audit
                """);
        Project project = Project.ofEnvironment(new Environment(Map.of("plugin.audit", "false")), root);
        assertThat(project.plugins().transforms()).containsOnlyKeys("plugin.licenses");
        assertThat(project.plugins().inspections()).isEmpty();
        assertThat(project.plugins().resolutions())
                .as("pin must capture a plugin that only a profile switches on")
                .containsOnlyKeys("plugin.licenses", "plugin.audit");
    }

    @Test
    public void leaves_out_every_plugin_when_plugins_are_switched_off() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), """
                greeting+binary/generated=demo.greeting
                licenses+postprocess/transform=./licenses
                audit+postprocess/inspect=demo.audit
                """);
        Project project = Project.ofEnvironment(new Environment(Map.of("project.plugins", "false")), root);
        assertThat(project.assembler()).isInstanceOfSatisfying(InferredMultiProjectAssembler.class,
                assembler -> assertThat(assembler.plugins()).isEmpty());
        assertThat(project.plugins().transforms()).isEmpty();
        assertThat(project.plugins().inspections()).isEmpty();
        assertThat(project.plugins().resolutions())
                .as("pin still pins the plugins it leaves out")
                .containsOnlyKeys("plugin.licenses", "plugin.audit");
    }

    @Test
    public void refuses_a_plugin_of_inspect_that_shares_its_name_with_a_module_plugin() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), """
                audit+check=./audit
                audit+postprocess/inspect=./audit
                """);
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(settings), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("The plugin audit")
                .hasMessageContaining("takes a name of its own");
    }

    @Test
    public void refuses_a_plugin_of_transform_whose_name_holds_a_dot() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), "the.licenses+postprocess/transform=./licenses\n");
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(settings), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("holding no /, . or +");
    }

    @Test
    public void refuses_a_plugin_named_for_both_transform_and_inspect() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), """
                audit+postprocess/transform=./audit
                audit+postprocess/inspect=./audit
                """);
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(settings), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Cannot add the plugin audit+postprocess/inspect")
                .hasMessageContaining("takes a name of its own");
    }

    @Test
    public void binds_an_input_a_plugin_names_inside_the_project() throws IOException {
        Files.createDirectories(root.resolve("contracts"));
        assertThat(plugin("@schemas/xjc", "contracts")).isNotNull();
    }

    @Test
    public void reads_a_key_escaped_with_two_at_signs_as_a_value() throws IOException {
        assertThat(plugin("@@header", "generated"))
                .as("@@header is the value @header, not an input that must exist")
                .isNotNull();
    }

    @Test
    public void refuses_an_input_that_leaves_the_project() throws IOException {
        assertThatThrownBy(() -> plugin("@schemas", root.relativize(elsewhere).toString()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("The input @schemas of the plugin plugin.gen")
                .hasMessageContaining("lies outside the project");
    }

    @Test
    public void binds_a_file_outside_the_project_that_several_projects_share() throws IOException {
        Path shared = Files.writeString(elsewhere.resolve("checkstyle.xml"), "<module name=\"Checker\"/>");
        assertThat(plugin("@rules", root.relativize(shared).toString()))
                .as("a configuration file is shared between projects, a folder is not")
                .isNotNull();
    }

    @Test
    public void binds_an_input_that_a_variable_names() throws IOException {
        Path shared = Files.writeString(elsewhere.resolve("checkstyle.xml"), "<module name=\"Checker\"/>");
        settings.put("variable.rules", shared.toString());
        assertThat(plugin("@rules", "@rules")).isNotNull();
        settings.put("variable.rules", elsewhere.toString());
        assertThatThrownBy(() -> plugin("@rules", "@rules"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("lies outside the project");
    }

    @Test
    public void refuses_an_input_given_as_an_absolute_path_outside_the_project() {
        assertThatThrownBy(() -> plugin("@schemas", "/"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("lies outside the project");
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    public void refuses_an_input_that_leaves_the_project_through_a_symbolic_link() throws IOException {
        Files.createSymbolicLink(root.resolve("contracts"), elsewhere);
        assertThatThrownBy(() -> plugin("@schemas", "contracts"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("lies outside the project");
    }

    @Test
    public void refuses_an_input_that_does_not_exist() {
        assertThatThrownBy(() -> plugin("@schemas", "contracts"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("which does not exist");
    }

    @Test
    public void refuses_an_input_whose_target_leaves_the_input() throws IOException {
        Files.createDirectories(root.resolve("contracts"));
        assertThatThrownBy(() -> plugin("@schemas/../xjc", "contracts"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("name a relative folder inside the input, without ..");
    }

    @Test
    public void refuses_an_input_whose_target_starts_at_a_root() throws IOException {
        Files.createDirectories(root.resolve("contracts"));
        assertThatThrownBy(() -> plugin("@schemas//xjc", "contracts"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("name a relative folder inside the input, without ..");
    }

    @Test
    public void binds_several_files_into_one_input() throws IOException {
        Files.createDirectories(root.resolve("contracts"));
        Files.writeString(root.resolve("catalog.xml"), "<catalog/>");
        assertThat(plugin("@schemas", "contracts", "@schemas/xjc/catalog.xml", "catalog.xml")).isNotNull();
    }

    @Test
    public void refuses_two_bindings_of_an_input_at_one_target() throws IOException {
        Files.createDirectories(root.resolve("contracts"));
        Files.createDirectories(root.resolve("more"));
        assertThatThrownBy(() -> plugin("@schemas", "contracts", "@schemas/.", "more"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("places its files where another binding of @schemas places its own");
    }

    @Test
    public void refuses_an_input_whose_key_does_not_start_with_a_name() throws IOException {
        Files.createDirectories(root.resolve("contracts"));
        assertThatThrownBy(() -> plugin("@sch:emas", "contracts"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not start with a name");
    }

    @Test
    public void refuses_a_plugin_compiled_from_a_folder_outside_the_project() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), "gen+check=./../gen\n");
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(settings), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("The plugin gen+check")
                .hasMessageContaining("lies outside the project");
    }

    @Test
    public void refuses_a_plugin_location_that_is_neither_a_module_nor_a_folder() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), "gen+check=../gen\n");
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(settings), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("The plugin gen+check")
                .hasMessageContaining("neither a module name, nor a coordinate of a repository of [maven, module]");
    }

    @Test
    public void refuses_a_plugin_coordinate_of_a_repository_the_build_does_not_hold() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), "gen+check=nexus/org.example/gen\n");
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(settings), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("The plugin gen+check")
                .hasMessageContaining("maven/<groupId>/<artifactId>");
    }

    @Test
    public void refuses_a_plugin_named_by_a_maven_coordinate_under_the_modular_layout() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), "gen+postprocess/transform=maven/org.example/gen\n");
        Map<String, String> modular = new HashMap<>(settings);
        modular.put("project.layout", "modular");

        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(modular), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("a Maven coordinate, which loads on a class path")
                .hasMessageContaining("name the plugin by its module instead");
    }

    @Test
    public void resolves_a_plugin_by_the_coordinate_of_a_repository_its_line_names() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), """
                gen+postprocess/transform=maven/org.example/gen
                lint+postprocess/inspect=module/org.example.lint
                """);

        assertThat(Project.ofEnvironment(new Environment(settings), root).plugins().resolutions())
                .as("a coordinate of the maven or the module repository names a plugin as a module name does")
                .containsKeys("plugin.gen", "plugin.lint");
    }

    @Test
    public void refuses_a_plugin_value_naming_a_variable_that_is_not_set() {
        assertThatThrownBy(() -> plugin("level", "@level"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("The plugin plugin.gen sets level to @level, but jenesis.variable.level is not set");
    }

    @Test
    public void reads_a_plugin_value_naming_a_variable_from_the_setting() throws IOException {
        settings.put("variable.level", "strict");
        assertThat(plugin("level", "@level")).isNotNull();
    }

    private BuildExecutorModule plugin(String... declarations) throws IOException {
        Files.createDirectories(root.resolve("gen"));
        Files.writeString(root.resolve("jenesis.plugins.properties"), "gen+check=./gen\n");
        InferredMultiProjectAssembler assembler = (InferredMultiProjectAssembler) Project.ofEnvironment(new Environment(settings), root)
                .assembler();
        SequencedMap<String, String> values = new LinkedHashMap<>();
        for (int index = 0; index < declarations.length; index += 2) {
            values.put(declarations[index], declarations[index + 1]);
        }
        return assembler.plugins().get("gen+check").apply(root, values);
    }

    @Test
    public void places_the_project_resources_it_is_told_to_include() throws IOException {
        Files.writeString(root.resolve("NOTICE"), "notice");
        Files.writeString(root.resolve("LICENSE"), "licence");
        Project project = Project.ofEnvironment(new Environment(Map.of("project.resources",
                "NOTICE:META-INF/NOTICE, LICENSE:META-INF/LICENSE")), root);
        assertThat(project.assembler()).isInstanceOfSatisfying(InferredMultiProjectAssembler.class,
                assembler -> assertThat(assembler.resources()).containsExactly(
                        Map.entry(Path.of("META-INF/NOTICE"), root.toAbsolutePath().normalize().resolve("NOTICE")),
                        Map.entry(Path.of("META-INF/LICENSE"), root.toAbsolutePath().normalize().resolve("LICENSE"))));
    }

    @Test
    public void refuses_a_project_resource_without_a_target() throws IOException {
        Files.writeString(root.resolve("NOTICE"), "notice");
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(Map.of("project.resources", "NOTICE")), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("write <path>:<target>");
    }

    @Test
    public void refuses_a_project_resource_outside_the_project() {
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(Map.of("project.resources",
                root.relativize(elsewhere) + ":META-INF/NOTICE")), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("lies outside the project");
    }

    @Test
    public void refuses_a_project_resource_that_does_not_exist() {
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(Map.of("project.resources", "NOTICE:META-INF/NOTICE")), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("which does not exist");
    }

    @Test
    public void refuses_a_project_resource_placed_outside_the_resources() throws IOException {
        Files.writeString(root.resolve("NOTICE"), "notice");
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(Map.of("project.resources", "NOTICE:../NOTICE")), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("name a relative path among the resources");
    }

    @Test
    public void refuses_two_project_resources_at_one_target() throws IOException {
        Files.writeString(root.resolve("NOTICE"), "notice");
        Files.writeString(root.resolve("OTHER"), "other");
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(Map.of("project.resources",
                "NOTICE:META-INF/NOTICE,OTHER:META-INF/NOTICE")), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("where another resource of jenesis.project.resources is placed already");
    }

    @Test
    public void refuses_a_plugin_that_selects_a_provider_without_a_name() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), "lint+check=./lint@\n");
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(settings), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("The plugin lint+check")
                .hasMessageContaining("followed by @<name>");
    }

    @Test
    public void refuses_a_plugin_that_names_nothing() throws IOException {
        Files.writeString(root.resolve("jenesis.plugins.properties"), "lint+check=\n");
        assertThatThrownBy(() -> Project.ofEnvironment(new Environment(settings), root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("The plugin lint+check")
                .hasMessageContaining("names nothing");
    }

    @Test
    public void the_layered_settings_reads_a_file_from_root() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.test.sample.key=fromFile\n");
        assertThat(Make.settings(root, settings).keys().get("test.sample.key")).isEqualTo("fromFile");
    }

    @Test
    public void the_layered_settings_does_not_override_an_explicit_system_property() throws IOException {
        settings.put("test.sample.key", "fromCommandLine");
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.test.sample.key=fromFile\n");
        assertThat(Make.settings(root, settings).keys().get("test.sample.key")).isEqualTo("fromCommandLine");
    }

    @Test
    public void the_layered_settings_is_a_no_op_when_absent() throws IOException {
        assertThat(Make.settings(root, settings).keys().get("test.sample.key")).isNull();
    }

    @Test
    public void the_layered_settings_names_every_key_a_file_supplied() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"),
                "jenesis.test.sample.key=fromFile\njenesis.test.sample.other=also\n");
        assertThat(Make.settings(root, settings).declared())
                .as("a process the build hands a command line to - a container, the daemon - is given what"
                        + " the files supplied, which is why the keys they name can be enumerated")
                .contains("test.sample.key", "test.sample.other");
    }

    @Test
    public void the_layered_settings_chains_profile_files() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"),
                "jenesis.make.profiles=profile-a, profile-b\njenesis.test.sample.a=fromBase\n");
        Files.writeString(root.resolve("jenesis-profile-a.properties"),
                "jenesis.make.profiles=profile-c\njenesis.test.sample.b=fromA\n");
        Files.writeString(root.resolve("jenesis-profile-b.properties"), "jenesis.test.sample.c=fromB\n");
        Files.writeString(root.resolve("jenesis-profile-c.properties"), "jenesis.test.sample.d=fromC\n");
        assertThat(Make.settings(root, settings).keys().get("test.sample.a")).isEqualTo("fromBase");
        assertThat(Make.settings(root, settings).keys().get("test.sample.b")).isEqualTo("fromA");
        assertThat(Make.settings(root, settings).keys().get("test.sample.c")).isEqualTo("fromB");
        assertThat(Make.settings(root, settings).keys().get("test.sample.d")).isEqualTo("fromC");
    }

    @Test
    public void the_layered_settings_rejects_root_in_the_project_file() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.make.root=elsewhere\n");
        assertThatThrownBy(() -> Make.settings(root, settings))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.make.root cannot be set in");
    }

    @Test
    public void the_layered_settings_rejects_a_key_written_without_its_prefix() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "maven.uri=https://example.com/\n");
        assertThatThrownBy(() -> Make.settings(root, settings))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maven.uri in ")
                .hasMessageContaining("write jenesis.maven.uri");
    }

    @Test
    public void the_layered_settings_rejects_root_in_a_profile() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.make.profiles=ci\n");
        Files.writeString(root.resolve("jenesis-ci.properties"), "jenesis.make.root=elsewhere\n");
        assertThatThrownBy(() -> Make.settings(root, settings))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.make.root cannot be set in");
    }

    @Test
    public void the_layered_settings_rejects_global_in_a_profile() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.make.profiles=ci\n");
        Files.writeString(root.resolve("jenesis-ci.properties"), "jenesis.make.global=elsewhere\n");
        assertThatThrownBy(() -> Make.settings(root, settings))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.make.global cannot be set in");
    }

    @Test
    public void publishing_is_refused_where_the_project_file_or_the_user_global_file_names_it() throws IOException {
        settings.put("make.root", root.toString());
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.release.publish=true\n");
        assertThatThrownBy(() -> new Make("build.jenesis.Project", settings))
                .as("a project that could publish would publish with every pin")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.release.publish cannot be set in a file");
        Files.delete(root.resolve("jenesis.properties"));
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(home.resolve("jenesis.properties"), "jenesis.release.publish=true\n");
        settings.put("make.global", root.resolve("home").toString());
        assertThatThrownBy(() -> new Make("build.jenesis.Project", settings))
                .as("publishing is asked of one run, never settled for every run of a machine")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.release.publish cannot be set in a file");
    }

    @Test
    public void the_layered_settings_rejects_global_in_the_user_global_file() throws IOException {
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(home.resolve("jenesis.properties"), "jenesis.make.global=elsewhere\n");
        settings.put("make.global", root.resolve("home").toString());
        assertThatThrownBy(() -> Make.settings(root, settings))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.make.global cannot be set in");
    }

    @Test
    public void the_layered_settings_rejects_global_in_the_project_file() throws IOException {
        Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(root.resolve("jenesis.properties"),
                "jenesis.make.global=" + root.resolve("home").toString().replace('\\', '/') + "\n");
        assertThatThrownBy(() -> Make.settings(root, settings))
                .as("a project that could move the user-global folder could supply that file itself")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.make.global cannot be set in");
    }

    @Test
    public void the_layered_settings_accepts_global_from_the_command_line() throws IOException {
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(home.resolve("jenesis.properties"), "jenesis.test.sample.key=fromGlobal\n");
        settings.put("make.global", root.resolve("home").toString());
        assertThat(Make.settings(root, settings).keys().get("test.sample.key")).isEqualTo("fromGlobal");
    }

    @Test
    public void the_user_global_file_resolves_a_relative_path_against_its_own_folder() throws IOException {
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(home.resolve("jenesis.properties"), """
                jenesis.maven.local=m2
                jenesis.project.target=out
                jenesis.jarsigner.storepass=file secrets/storepass
                jenesis.make.profiles=machine
                """);
        Files.writeString(home.resolve("jenesis-machine.properties"), "jenesis.module.local=modules\n");
        settings.put("make.global", root.resolve("home").toString());
        Environment environment = layered();
        assertThat(environment.path("maven.local", Setting.MACHINE))
                .as("a folder the machine shares between projects means the same folder for every project")
                .isEqualTo(home.resolve("m2").toAbsolutePath().normalize());
        assertThat(environment.path("module.local", Setting.MACHINE))
                .isEqualTo(home.resolve("modules").toAbsolutePath().normalize());
        assertThat(environment.located("jarsigner.storepass", "secrets/storepass", Setting.MACHINE))
                .isEqualTo(home.resolve("secrets/storepass").toAbsolutePath().normalize());
        assertThat(environment.path("project.target", Setting.CONFINED))
                .as("a folder of the project named in your own file names that folder of every project")
                .isEqualTo(root.resolve("out"));
    }

    @Test
    public void the_user_global_file_keeps_an_absolute_path() throws IOException {
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Path repository = root.resolve("elsewhere/m2").toAbsolutePath();
        Files.writeString(home.resolve("jenesis.properties"),
                "jenesis.maven.local=" + repository.toString().replace('\\', '/') + "\n");
        settings.put("make.global", root.resolve("home").toString());
        assertThat(layered().path("maven.local", Setting.MACHINE)).isEqualTo(repository);
    }

    @Test
    public void the_toolchain_refuses_a_searchpath_the_project_file_names() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.toolchain.searchpath=~/.jdks/*\n");
        assertThatThrownBy(() -> Toolchain.ofKeys(Make.settings(root, settings).keys()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.toolchain.searchpath cannot be set in a file the project provides");
    }

    @Test
    public void the_toolchain_refuses_a_searchpath_a_profile_names() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.make.profiles=ci\n");
        Files.writeString(root.resolve("jenesis-ci.properties"), "jenesis.toolchain.searchpath=\n");
        assertThatThrownBy(() -> Toolchain.ofKeys(Make.settings(root, settings).keys()))
                .as("even an empty search path is the user's to set, so a project file never names one")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.toolchain.searchpath cannot be set in a file the project provides");
    }

    @Test
    public void the_toolchain_takes_a_searchpath_the_user_global_file_names() throws IOException {
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(home.resolve("jenesis.properties"), "jenesis.toolchain.searchpath=~/.jdks/*\n");
        settings.put("make.global", root.resolve("home").toString());
        Map<String, String> keys = Make.settings(root, settings).keys();
        assertThat(keys.get("toolchain.searchpath")).isEqualTo("~/.jdks/*");
        assertThat(Toolchain.ofKeys(keys)).isNotNull();
    }

    @Test
    public void the_toolchain_refuses_an_installer_the_project_file_names() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.toolchain.installer=/opt/tools/install-jdk\n");
        assertThatThrownBy(() -> Toolchain.ofKeys(Make.settings(root, settings).keys()))
                .as("a project that names the installer would choose a program the build runs")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.toolchain.installer cannot be set in a file the project provides");
    }

    @Test
    public void the_toolchain_refuses_an_installer_a_profile_names() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.make.profiles=ci\n");
        Files.writeString(root.resolve("jenesis-ci.properties"), "jenesis.toolchain.installer=jenesis-jdk\n");
        assertThatThrownBy(() -> Toolchain.ofKeys(Make.settings(root, settings).keys()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.toolchain.installer cannot be set in a file the project provides");
    }

    @Test
    public void the_toolchain_takes_an_installer_the_user_global_file_names() throws IOException {
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(home.resolve("jenesis.properties"), "jenesis.toolchain.installer=jenesis-jdk\n");
        settings.put("make.global", root.resolve("home").toString());
        Map<String, String> keys = Make.settings(root, settings).keys();
        assertThat(keys.get("toolchain.installer")).isEqualTo("jenesis-jdk");
        assertThat(Toolchain.ofKeys(keys)).isNotNull();
    }

    @Test
    public void a_container_the_project_file_switches_is_refused() throws IOException {
        settings.put("make.root", root.toString());
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.project.docker=false\n");
        assertThatThrownBy(() -> new Make("build.jenesis.Project", settings))
                .as("a project cannot switch off the isolation its user asked for")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.project.docker cannot be set in a file the project provides");
    }

    @Test
    public void a_container_a_profile_widens_is_refused() throws IOException {
        settings.put("execute.docker", "");
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.make.profiles=ci\n");
        Files.writeString(root.resolve("jenesis-ci.properties"), "jenesis.execute.writable=/\n");
        assertThatThrownBy(() -> Execution.Container.ofEnvironment(layered()))
                .as("the container the command line asks for keeps the boundary the user gives it")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.execute.writable cannot be set in a file the project provides");
    }

    @Test
    public void a_container_the_user_global_file_asks_for_is_honoured() throws IOException {
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(home.resolve("jenesis.properties"), "jenesis.project.docker=true\n");
        settings.put("make.global", root.resolve("home").toString());
        assertThat(layered().flag("project.docker", Setting.MACHINE)).isTrue();
    }

    @Test
    public void the_layered_settings_leave_the_running_jvm_untouched() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.test.sample.key=fromFile\n");
        assertThat(Make.settings(root, settings).keys().get("test.sample.key")).isEqualTo("fromFile");
        assertThat(System.getProperty("jenesis.test.sample.key"))
                .as("a build reads its settings off what it was handed, so reading a project's files"
                        + " no longer changes the properties of the JVM the build happens to run in")
                .isNull();
    }

    @Test
    public void the_layered_settings_records_the_settings_a_project_file_supplied() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.test.sample.a=fromProject\n");
        assertThat(Make.settings(root, settings).keys().get("make.provided"))
                .as("a repository url a project supplies is never handed a credential, so its keys are recorded")
                .isEqualTo("test.sample.a");
    }

    @Test
    public void the_layered_settings_records_nothing_a_project_file_only_repeated() throws IOException {
        settings.put("test.sample.a", "fromCommandLine");
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.test.sample.a=fromProject\n");
        Map<String, String> keys = Make.settings(root, settings).keys();
        assertThat(keys.get("test.sample.a")).isEqualTo("fromCommandLine");
        assertThat(keys.get("make.provided"))
                .as("the value in force is the one the command line set, so nothing was supplied")
                .isNull();
    }

    @Test
    public void a_credential_the_project_file_names_is_refused() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.maven.token=Bearer secret\n");
        assertThatThrownBy(() -> MavenDefaultRepository.ofEnvironment(layered()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.maven.token cannot be set in a file the project provides");
    }

    @Test
    public void the_release_token_a_project_file_names_is_refused() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.release.token=Bearer secret\n");
        assertThatThrownBy(() -> JenesisModuleRepositoryRelease.ofEnvironment(layered(), URI.create("https://example.com/")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.release.token cannot be set in a file the project provides");
    }

    @Test
    public void the_maven_release_token_a_project_file_names_is_refused() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.deploy.token=Basic c2VjcmV0\n");
        assertThatThrownBy(() -> MavenRepositoryRelease.ofEnvironment(layered(), URI.create("https://example.com/")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.deploy.token cannot be set in a file the project provides");
    }

    @Test
    public void a_program_the_project_file_names_is_refused() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.openpgp.command=./verify.sh\n");
        assertThatThrownBy(() -> Signatures.ofEnvironment(layered(), Map.of()))
                .as("a program the build runs is the machine's to name, never a file that travels with a clone")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.openpgp.command cannot be set in a file the project provides");
    }

    @Test
    public void a_shared_folder_the_project_file_names_is_refused() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.maven.local=/tmp/shared\n");
        assertThatThrownBy(() -> MavenDefaultRepository.ofEnvironment(layered()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.maven.local cannot be set in a file the project provides");
    }

    @Test
    public void the_time_discovery_keeps_an_answer_is_refused_where_the_project_file_names_it() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.discovery.ttl=100000\n");
        assertThatThrownBy(() -> Discovery.ofEnvironment(layered()))
                .as("what a domain answered is kept for every project of the machine, which a project cannot prolong")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.discovery.ttl cannot be set in a file the project provides");
    }

    @Test
    public void a_signing_setting_a_profile_names_is_refused() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.make.profiles=release\n");
        Files.writeString(root.resolve("jenesis-release.properties"), "jenesis.jarsigner.alias=release\n");
        assertThatThrownBy(() -> JarSigner.ofEnvironment(layered()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.jarsigner.alias cannot be set in a file the project provides");
    }

    @Test
    public void a_signing_setting_the_user_global_file_names_is_taken() throws IOException {
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(home.resolve("jenesis.properties"), "jenesis.jarsigner.alias=me\n");
        settings.put("make.global", root.resolve("home").toString());
        assertThat(layered().getProperty("jarsigner.alias", Setting.MACHINE)).isEqualTo("me");
        assertThat(JarSigner.ofEnvironment(layered())).isNotNull();
    }

    @Test
    public void the_layered_settings_records_what_the_user_global_file_and_the_command_line_supplied() throws IOException {
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(home.resolve("jenesis.properties"), "jenesis.test.sample.b=fromGlobal\n");
        settings.put("make.global", root.resolve("home").toString());
        settings.put("test.sample.c", "fromCommandLine");
        Map<String, String> keys = Make.settings(root, settings).keys();
        assertThat(keys.get("make.personal")).isEqualTo("test.sample.b");
        assertThat(keys.get("make.home")).isEqualTo(home.toAbsolutePath().normalize().toString());
        assertThat(keys.get("make.ambient"))
                .as("a path is resolved against the folder of the file or the command line that named it")
                .isEqualTo("make.global,test.sample.c");
    }

    @Test
    public void the_layered_settings_keep_where_a_handed_on_setting_was_written() throws IOException {
        settings.put("test.sample.a", "fromProject");
        settings.put("make.provided", "test.sample.a");
        Map<String, String> keys = Make.settings(root, settings).keys();
        assertThat(keys.get("make.provided"))
                .as("a daemon or a container is handed every setting on its command line, and still tells a"
                        + " project's from its user's")
                .isEqualTo("test.sample.a");
        assertThat(keys.get("make.ambient")).isNull();
    }

    @Test
    public void the_layered_settings_refuse_a_record_of_where_settings_were_written_in_a_file() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.make.personal=maven.local\n");
        assertThatThrownBy(() -> Make.settings(root, settings))
                .as("a project that could name its settings the user's own could set the user's settings")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.make.personal cannot be set in");
    }

    @Test
    public void a_target_outside_the_project_is_refused_where_the_project_file_names_it() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.project.target=../elsewhere\n");
        assertThatThrownBy(() -> Project.ofEnvironment(layered(), root))
                .as("the build writes to and may delete its target, so a project's file keeps it inside the project")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.project.target cannot name '../elsewhere'");
    }

    @Test
    public void an_absolute_folder_outside_the_project_is_refused_where_a_profile_names_it() throws IOException {
        settings.put("make.root", root.toString());
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.make.profiles=ci\n");
        Files.writeString(root.resolve("jenesis-ci.properties"),
                "jenesis.make.classes=" + elsewhere.toAbsolutePath().toString().replace('\\', '/') + "\n");
        assertThatThrownBy(() -> new Make("build.jenesis.Project", settings))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.make.classes cannot name");
    }

    @Test
    public void the_layered_settings_accepts_a_folder_inside_the_project() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.project.target=build/out/../output\n");
        assertThat(Make.settings(root, settings).keys().get("project.target")).isEqualTo("build/out/../output");
    }

    @Test
    public void the_layered_settings_accepts_a_folder_outside_the_project_from_the_command_line() throws IOException {
        settings.put("project.target", "../elsewhere");
        assertThat(Make.settings(root, settings).keys().get("project.target")).isEqualTo("../elsewhere");
    }

    @Test
    public void the_layered_settings_lets_the_user_global_file_outrank_the_project() throws IOException {
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(home.resolve("jenesis.properties"), "jenesis.dependency.pin=strict\n");
        Files.writeString(root.resolve("jenesis.properties"),
                "jenesis.make.profiles=lenient\njenesis.dependency.pin=ignore\n");
        Files.writeString(root.resolve("jenesis-lenient.properties"), "jenesis.dependency.pin=versions\n");
        settings.put("make.global", root.resolve("home").toString());
        assertThat(Make.settings(root, settings).keys().get("dependency.pin"))
                .as("what a machine settles holds for every project it builds, profiles included")
                .isEqualTo("strict");
    }

    @Test
    public void the_layered_settings_lets_a_user_global_profile_outrank_the_user_global_file() throws IOException {
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(home.resolve("jenesis.properties"),
                "jenesis.make.profiles=mine\njenesis.test.sample.key=fromGlobal\n");
        Files.writeString(home.resolve("jenesis-mine.properties"), "jenesis.test.sample.key=fromGlobalProfile\n");
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.test.sample.key=fromProject\n");
        settings.put("make.global", root.resolve("home").toString());
        assertThat(Make.settings(root, settings).keys().get("test.sample.key")).isEqualTo("fromGlobalProfile");
    }

    @Test
    public void the_layered_settings_lets_the_command_line_outrank_the_user_global_file() throws IOException {
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(home.resolve("jenesis.properties"), "jenesis.test.sample.key=fromGlobal\n");
        settings.put("make.global", root.resolve("home").toString());
        settings.put("test.sample.key", "fromCommandLine");
        assertThat(Make.settings(root, settings).keys().get("test.sample.key")).isEqualTo("fromCommandLine");
    }

    @Test
    public void the_layered_settings_records_nothing_the_user_global_file_outranked() throws IOException {
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(home.resolve("jenesis.properties"), "jenesis.maven.uri=https://mine.example/\n");
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.maven.uri=https://project.example/\n");
        settings.put("make.global", root.resolve("home").toString());
        Map<String, String> keys = Make.settings(root, settings).keys();
        assertThat(keys.get("maven.uri")).isEqualTo("https://mine.example/");
        assertThat(keys.get("make.provided"))
                .as("the repository in force is the one the user named, so it may be sent the user's token")
                .isNull();
    }

    @Test
    public void a_credential_a_profile_names_is_refused() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.make.profiles=ci\n");
        Files.writeString(root.resolve("jenesis-ci.properties"), "jenesis.module.token=Bearer secret\n");
        assertThatThrownBy(() -> JenesisModuleRepository.ofEnvironment(layered(), JenesisRepository.Scope.MODULE))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.module.token cannot be set in a file the project provides");
    }

    @Test
    public void the_layered_settings_accepts_a_credential_in_the_user_global_file() throws IOException {
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(home.resolve("jenesis.properties"), "jenesis.maven.token=Bearer secret\n");
        settings.put("make.global", root.resolve("home").toString());
        assertThat(Make.settings(root, settings).keys().get("maven.token")).isEqualTo("Bearer secret");
    }

    @Test
    public void a_plaintext_permission_the_project_file_names_is_refused() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.repository.insecure=true\n");
        assertThatThrownBy(() -> MavenDefaultRepository.ofEnvironment(layered()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.repository.insecure cannot be set in a file the project provides");
    }

    @Test
    public void the_layered_settings_rejects_a_supplied_declaration_in_any_file() throws IOException {
        Path home = Files.createDirectories(root.resolve("home/.jenesis"));
        Files.writeString(home.resolve("jenesis.properties"), "jenesis.make.provided=jenesis.maven.uri\n");
        settings.put("make.global", root.resolve("home").toString());
        assertThatThrownBy(() -> Make.settings(root, settings))
                .as("what a project supplied is derived, never declared, least of all by a project")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jenesis.make.provided cannot be set in");
    }

    @Test
    public void the_layered_settings_tolerates_a_profile_without_a_properties_file() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.make.profiles=folder-only\n");
        assertThat(Make.settings(root, settings).profiles())
                .as("a profile may contribute only a configuration folder, so a missing properties file is not an error")
                .containsExactly(Path.of("folder-only"));
    }

    @Test
    public void keeps_every_default_where_no_setting_names_one() {
        Project project = Project.ofEnvironment(new Environment(Map.of()), Path.of("."));
        assertThat(project.target()).isEqualTo(Path.of("target"));
        assertThat(project.layout())
                .as("a wither is applied only where a setting is named, so an absent one keeps the default")
                .isEqualTo(Project.Layout.AUTO);
        assertThat(project.version()).isNull();
        assertThat(project.cache()).isNull();
    }
    @Test
    public void the_pom_of_a_maven_module_lists_its_own_dependencies_and_not_those_of_a_sibling_it_depends_on() throws IOException {
        writeMavenProjectWithSibling();
        String pom = publishedPom(Project.Layout.MAVEN);
        assertThat(declared(pom))
                .contains("<artifactId>base</artifactId>")
                .as("what only the sibling declares reaches a consumer through the sibling's own POM")
                .doesNotContain("<artifactId>library</artifactId>", "<groupId>*</groupId>");
        assertThat(managed(pom))
                .as("the version the module was built with is managed for a consumer that applies a dependency's management")
                .contains("<artifactId>library</artifactId>");
    }

    @Test
    public void a_sibling_reached_only_transitively_at_the_version_a_module_manages_is_the_module_of_the_build() throws IOException {
        Path repository = Files.createDirectories(elsewhere.resolve("repository/external/bridge/1"));
        Files.writeString(repository.resolve("bridge-1.pom"), """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>external</groupId>
                    <artifactId>bridge</artifactId>
                    <version>1</version>
                    <dependencies>
                        <dependency>
                            <groupId>group</groupId>
                            <artifactId>base</artifactId>
                            <version>0</version>
                        </dependency>
                    </dependencies>
                </project>
                """);
        try (JarOutputStream _ = new JarOutputStream(Files.newOutputStream(repository.resolve("bridge-1.jar")))) {
        }
        Files.writeString(root.resolve("pom.xml"), """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>group</groupId>
                    <artifactId>parent</artifactId>
                    <version>1</version>
                    <packaging>pom</packaging>
                    <modules>
                        <module>user</module>
                        <module>base</module>
                    </modules>
                </project>
                """);
        for (String module : List.of("base", "user")) {
            Files.writeString(Files.createDirectories(root.resolve(module + "/src/main/java/" + module)).resolve("Type.java"),
                    "package " + module + "; public class Type { }\n");
        }
        Files.writeString(root.resolve("base/pom.xml"), """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>group</groupId>
                        <artifactId>parent</artifactId>
                        <version>1</version>
                    </parent>
                    <artifactId>base</artifactId>
                </project>
                """);
        Files.writeString(root.resolve("user/pom.xml"), """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>group</groupId>
                        <artifactId>parent</artifactId>
                        <version>1</version>
                    </parent>
                    <artifactId>user</artifactId>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>group</groupId>
                                <artifactId>base</artifactId>
                                <version>${project.version}</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                    <dependencies>
                        <dependency>
                            <groupId>external</groupId>
                            <artifactId>bridge</artifactId>
                            <version>1</version>
                        </dependency>
                    </dependencies>
                </project>
                """);
        settings.put("maven.uri", elsewhere.resolve("repository").toUri().toString());
        settings.put("maven.local", Files.createDirectories(elsewhere.resolve("local")).toString());
        SequencedMap<String, Path> outputs = Project.ofEnvironment(new Environment(settings), root)
                .target(root.resolve("target"))
                .layout(Project.Layout.MAVEN)
                .build(Project.BUILD);
        Path resolved = outputs.entrySet().stream()
                .filter(entry -> entry.getKey().endsWith("/build-module-user/dependencies/artifacts"))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElseThrow();
        assertThat(SequencedProperties.ofFiles(resolved.resolve(BuildStep.DEPENDENCIES)).stringPropertyNames())
                .as("as Maven's reactor does, the module the build builds answers for its coordinate, which no repository holds")
                .contains("main/compile/maven/group/base/1");
    }

    @Test
    public void a_build_awaits_the_phases_project_await_names_in_the_modules_it_depends_on() throws IOException {
        writeMavenProjectWithSibling();
        SequencedMap<String, String> awaiting = new LinkedHashMap<>(settings);
        awaiting.put("project.await", "verify");
        Project project = Project.ofEnvironment(new Environment(awaiting), root)
                .target(root.resolve("target"))
                .layout(Project.Layout.MAVEN)
                .assembler(new InferredMultiProjectAssembler().check(_ -> (executor, _) -> executor.addStep("refuse",
                        (_, _, _) -> {
                            throw new IllegalStateException("refused");
                        })));
        assertThatThrownBy(() -> project.build(Project.BUILD))
                .rootCause()
                .hasMessage("refused");
        assertThat(root.resolve("target/build/maven/compose/module/build-module-user"))
                .as("the module user waits for the checks of base, which refused")
                .doesNotExist();
        assertThat(root.resolve("target/build/maven/compose/module/build-module-base")).exists();
    }

    @Test
    public void the_pom_of_a_modular_module_names_what_it_requires_by_the_artifact_it_resolved_to() throws IOException {
        writeLibrary();
        Files.writeString(Files.createDirectories(root.resolve("base/base")).resolve("Type.java"),
                "package base; public class Type { }\n");
        Files.writeString(root.resolve("base/module-info.java"), """
                /**
                 * @jenesis.alias library external/library
                 * @jenesis.pin external/library 1
                 */
                module base {
                    requires transitive library;
                    exports base;
                }
                """);
        Files.writeString(Files.createDirectories(root.resolve("user/user")).resolve("Type.java"),
                "package user; public class Type { }\n");
        Files.writeString(root.resolve("user/module-info.java"), """
                module user {
                    requires base;
                    exports user;
                }
                """);
        settings.put("maven.uri", elsewhere.resolve("repository").toUri().toString());
        settings.put("maven.local", Files.createDirectories(elsewhere.resolve("local")).toString());
        String pom = publishedPom(Project.Layout.MODULAR_TO_MAVEN);
        assertThat(declared(pom))
                .as("a module declaration publishes what it requires, and what a required module brings is left to"
                        + " that module's own POM")
                .contains("<artifactId>base</artifactId>")
                .doesNotContain("<artifactId>library</artifactId>", "<groupId>*</groupId>");
        assertThat(managed(pom))
                .as("the version the module was built with is managed for a consumer that applies a dependency's management")
                .contains("<artifactId>library</artifactId>");
    }

    @Test
    public void resolves_a_relative_local_repository_against_the_project_root_rather_than_the_working_directory()
            throws IOException {
        Path repository = Files.createDirectories(root.resolve("m2/external/library/1"));
        Files.writeString(repository.resolve("library-1.pom"), """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>external</groupId>
                    <artifactId>library</artifactId>
                    <version>1</version>
                </project>
                """);
        try (JarOutputStream _ = new JarOutputStream(Files.newOutputStream(repository.resolve("library-1.jar")))) {
        }
        Files.writeString(root.resolve("pom.xml"), """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>group</groupId>
                    <artifactId>user</artifactId>
                    <version>1</version>
                    <dependencies>
                        <dependency>
                            <groupId>external</groupId>
                            <artifactId>library</artifactId>
                            <version>1</version>
                        </dependency>
                    </dependencies>
                </project>
                """);
        Files.writeString(Files.createDirectories(root.resolve("src/main/java/user")).resolve("Type.java"),
                "package user; public class Type { }\n");
        settings.put("repository.offline", "true");
        settings.put("maven.local", "m2");
        settings.put("module.local", elsewhere.resolve("modules").toString());
        SequencedMap<String, Path> outputs = Project.ofEnvironment(new Environment(settings), root)
                .layout(Project.Layout.MAVEN)
                .build(Project.BUILD);
        Set<String> dependencies = new HashSet<>();
        for (Map.Entry<String, Path> entry : outputs.entrySet()) {
            Path file = entry.getValue().resolve(BuildStep.DEPENDENCIES);
            if (entry.getKey().endsWith("/dependencies/artifacts") && Files.isRegularFile(file)) {
                dependencies.addAll(SequencedProperties.ofFiles(file).stringPropertyNames());
            }
        }
        assertThat(dependencies)
                .as("m2 names the folder under the project root, which holds the library, whatever folder the JVM runs in")
                .contains("main/compile/maven/external/library/1");
    }

    private void writeLibrary() throws IOException {
        Path repository = Files.createDirectories(elsewhere.resolve("repository/external/library/1"));
        Files.writeString(repository.resolve("library-1.pom"), """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>external</groupId>
                    <artifactId>library</artifactId>
                    <version>1</version>
                </project>
                """);
        try (JarOutputStream _ = new JarOutputStream(Files.newOutputStream(repository.resolve("library-1.jar")))) {
        }
    }

    private void writeMavenProjectWithSibling() throws IOException {
        writeLibrary();
        Files.writeString(root.resolve("pom.xml"), """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>group</groupId>
                    <artifactId>parent</artifactId>
                    <version>1</version>
                    <packaging>pom</packaging>
                    <modules>
                        <module>base</module>
                        <module>user</module>
                    </modules>
                </project>
                """);
        for (String module : List.of("base", "user")) {
            Files.writeString(Files.createDirectories(root.resolve(module + "/src/main/java/" + module)).resolve("Type.java"),
                    "package " + module + "; public class Type { }\n");
        }
        Files.writeString(root.resolve("base/pom.xml"), """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>group</groupId>
                        <artifactId>parent</artifactId>
                        <version>1</version>
                    </parent>
                    <artifactId>base</artifactId>
                    <dependencies>
                        <dependency>
                            <groupId>external</groupId>
                            <artifactId>library</artifactId>
                            <version>1</version>
                        </dependency>
                    </dependencies>
                </project>
                """);
        Files.writeString(root.resolve("user/pom.xml"), """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>group</groupId>
                        <artifactId>parent</artifactId>
                        <version>1</version>
                    </parent>
                    <artifactId>user</artifactId>
                    <dependencies>
                        <dependency>
                            <groupId>group</groupId>
                            <artifactId>base</artifactId>
                            <version>1</version>
                            <scope>runtime</scope>
                        </dependency>
                    </dependencies>
                </project>
                """);
        settings.put("maven.uri", elsewhere.resolve("repository").toUri().toString());
        settings.put("maven.local", Files.createDirectories(elsewhere.resolve("local")).toString());
    }

    private static String declared(String pom) {
        return pom.substring(Math.max(0, pom.indexOf("</dependencyManagement>")));
    }

    private static String managed(String pom) {
        return pom.substring(0, Math.max(0, pom.indexOf("</dependencyManagement>")));
    }

    private String publishedPom(Project.Layout layout) throws IOException {
        SequencedMap<String, Path> outputs = Project.ofEnvironment(new Environment(settings), root)
                .target(root.resolve("target"))
                .layout(layout)
                .build(Project.BUILD);
        return Files.readString(outputs.entrySet().stream()
                .filter(entry -> entry.getKey().endsWith("/build-module-user/describe/pom"))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElseThrow()
                .resolve("pom.xml"));
    }
}
