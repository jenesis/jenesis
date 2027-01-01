package build.jenesis.test.module;

import module java.base;
import module org.junit.jupiter.api;
import build.jenesis.BuildStepArgument;
import build.jenesis.BuildStepContext;
import build.jenesis.Checksum;
import build.jenesis.ChecksumStatus;
import build.jenesis.Environment;
import build.jenesis.HashDigestFunction;
import build.jenesis.Palette;
import build.jenesis.Platform;
import build.jenesis.SequencedProperties;
import build.jenesis.module.ModuleInfoParser;
import build.jenesis.module.PinModuleInfo;
import build.jenesis.step.Inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class PinModuleInfoTest {

    private final Map<String, String> settings = new HashMap<>();

    @TempDir
    private Path root;
    private Path previous, next, supplement, persistent, input;

    @BeforeEach
    public void setUp() throws Exception {
        previous = root.resolve("previous");
        next = Files.createDirectory(root.resolve("next"));
        supplement = Files.createDirectory(root.resolve("supplement"));
        persistent = Files.createDirectory(root.resolve("persistent"));
        input = Files.createDirectory(root.resolve("input"));
    }

    private SequencedProperties loadInventory() throws IOException {
        Path file = input.resolve(Inventory.INVENTORY);
        return Files.isRegularFile(file) ? SequencedProperties.ofFiles(file) : new SequencedProperties();
    }

    private static int count(SequencedProperties properties, String prefix) {
        return (int) properties.stringPropertyNames().stream()
                .filter(name -> name.startsWith(prefix))
                .filter(name -> name.indexOf('.', prefix.length()) < 0)
                .count();
    }

    private void writeResolved(Map<String, String> entries) throws IOException {
        writeResolved("compile", entries);
    }

    private void writeResolved(String scope, Map<String, String> entries) throws IOException {
        writeResolved(scope.equals("compile") || scope.equals("runtime") ? "main" : scope, scope, entries);
    }

    private void writeResolved(String group, String scope, Map<String, String> entries) throws IOException {
        SequencedProperties properties = loadInventory();
        int index = count(properties, "module.dependency.");
        for (Map.Entry<String, String> entry : entries.entrySet()) {
            String value = entry.getValue();
            int space = value.indexOf(' ');
            String version = space < 0 ? value : value.substring(0, space);
            String checksum = space < 0 ? "" : value.substring(space + 1).trim();
            String coordinate = entry.getKey() + "/" + version;
            String jar = "resolved/" + coordinate.replace('/', '-') + ".jar";
            properties.setProperty("module.dependency." + index,
                    coordinate + " " + jar + (checksum.isEmpty() ? "" : " " + checksum));
            properties.setProperty("module.dependency." + index + ".scope", scope);
            properties.setProperty("module.dependency." + index + ".group", group);
            index++;
        }
        properties.store(input.resolve(Inventory.INVENTORY));
    }

    private void writeIdentity(Map<String, String> entries) throws IOException {
        SequencedProperties properties = loadInventory();
        int index = count(properties, "module.identity.");
        for (String coordinate : entries.keySet()) {
            properties.setProperty("module.identity." + index++, coordinate);
        }
        properties.store(input.resolve(Inventory.INVENTORY));
    }

    private String run(Path moduleInfo) throws IOException {
        return run(moduleInfo, Platform.of("linux,x86_64"));
    }

    private String run(Path moduleInfo, Platform platform) throws IOException {
        return run(moduleInfo, platform, UnaryOperator.identity());
    }

    private String run(Path moduleInfo, UnaryOperator<PinModuleInfo> configurator) throws IOException {
        return run(moduleInfo, Platform.of("linux,x86_64"), configurator);
    }

    private String run(Path moduleInfo, Platform platform, UnaryOperator<PinModuleInfo> configurator) throws IOException {
        configurator.apply(PinModuleInfo.ofEnvironment(new Environment(settings), "module", "", List.of(moduleInfo), new HashDigestFunction("SHA-256"))
                        .platform(platform))
                .apply(Runnable::run,
                        new BuildStepContext(previous, next, supplement, persistent),
                        new LinkedHashMap<>(Map.of("input", new BuildStepArgument(
                                input,
                                Map.of(Path.of(Inventory.INVENTORY), Checksum.of(ChecksumStatus.ADDED))))))
                .toCompletableFuture()
                .join();
        return Files.readString(moduleInfo);
    }

    private void writeBomEntries(Map<String, String> entries) throws IOException {
        SequencedProperties properties = loadInventory();
        int index = count(properties, "module.bom.");
        for (Map.Entry<String, String> entry : entries.entrySet()) {
            properties.setProperty("module.bom." + index++, "entry/" + entry.getKey() + " " + entry.getValue());
        }
        properties.store(input.resolve(Inventory.INVENTORY));
    }

    private Path writeBomReference(String coordinate, String version, String content) throws IOException {
        String name = coordinate.replace('/', '-') + "-" + version + ".properties";
        Path file = Files.writeString(input.resolve(name), content);
        SequencedProperties properties = loadInventory();
        int index = count(properties, "module.bom.");
        properties.setProperty("module.bom." + index, "bom/" + coordinate + "/" + version + " " + name);
        properties.store(input.resolve(Inventory.INVENTORY));
        return file;
    }

    private void writeBomVersion(String coordinate, String version) throws IOException {
        SequencedProperties properties = loadInventory();
        int index = count(properties, "module.bom.");
        properties.setProperty("module.bom." + index, "version/" + coordinate + " " + version);
        properties.store(input.resolve(Inventory.INVENTORY));
    }

    @Test
    public void writes_a_line_for_every_pom_the_resolution_read_at_each_of_its_versions() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin maven/org.example/parent/pom 63 SHA-256/stale
                 */
                module foo {
                }
                """);
        writeResolved(Map.of("maven/org.example/library", "1.0 SHA-256/cafebabe"));
        SequencedProperties properties = loadInventory();
        Path resolved = Files.createDirectories(input.resolve("resolved"));
        int index = 0;
        for (String version : List.of("64", "69")) {
            Files.writeString(resolved.resolve("parent-" + version + ".pom"), "<project>" + version + "</project>");
            properties.setProperty("module.pom." + index, "maven/org.example/parent/pom/" + version + " resolved/parent-" + version + ".pom");
            properties.setProperty("module.pom." + index++ + ".group", "main");
        }
        properties.store(input.resolve(Inventory.INVENTORY));
        String result = run(file);
        HashDigestFunction digest = new HashDigestFunction("SHA-256");
        assertThat(result)
                .as("a parent read at two versions is two files, each pinned by a line of its own")
                .contains("@jenesis.pin maven/org.example/parent/pom 64 " + digest.encodedHash(resolved.resolve("parent-64.pom")),
                        "@jenesis.pin maven/org.example/parent/pom 69 " + digest.encodedHash(resolved.resolve("parent-69.pom")))
                .as("a version no resolution reads any longer is dropped")
                .doesNotContain("SHA-256/stale");
        assertThat(run(file)).as("the lines read back as what pin writes").isEqualTo(result);
    }

    @Test
    public void leaves_the_groups_importing_the_exported_file_to_that_file() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.bom pin-shared.properties
                 * @jenesis.pin org.example/stale 0.9 SHA-256/old
                 */
                module foo {
                }
                """);
        SequencedProperties inventory = loadInventory();
        inventory.setProperty("module.bom.0", "file/main/pin-shared.properties ");
        inventory.store(input.resolve(Inventory.INVENTORY));
        writeResolved(Map.of("maven/org.example/lib", "1.0 SHA-256/cafebabe"));
        writeResolved("tool", "runtime", Map.of("maven/org.example/checker", "2.0 SHA-256/beefcafe"));
        String result = run(file, pin -> pin.exported("pin-shared.properties"));
        assertThat(run(file, pin -> pin.exported("pin-shared.properties").exportedGroups(new LinkedHashSet<>(List.of("tool")))))
                .as("a group the file does not hold stays in the declaration, imported or not")
                .contains("@jenesis.pin org.example/lib 1.0 SHA-256/cafebabe");
        assertThat(result)
                .as("a group the module does not import the file into is pinned in the declaration")
                .contains("@jenesis.pin tool/maven/org.example/checker 2.0 SHA-256/beefcafe")
                .as("the imported group is the file's, and a line of its own would override the file")
                .doesNotContain("org.example/lib")
                .doesNotContain("org.example/stale");
        assertThat(run(file, pin -> pin.exported("pin-other.properties")))
                .as("a module that imports another file keeps every group in its declaration")
                .contains("@jenesis.pin org.example/lib 1.0 SHA-256/cafebabe");
    }

    @Test
    public void imports_the_exported_file_into_a_module_without_a_comment() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                }
                """);
        writeResolved(Map.of("maven/org.example/lib", "1.0 SHA-256/cafebabe"));
        assertThat(run(file, pin -> pin.exported("pin-shared.properties").imported(true))).isEqualTo("""
                /**
                 * @jenesis.bom pin-shared.properties
                 */
                module foo {
                }
                """);
    }

    @Test
    public void imports_the_exported_file_once_ahead_of_the_boms_a_module_declares() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * A module.
                 *
                 * @jenesis.release 25
                 * @jenesis.bom pin-own.properties
                 * @jenesis.pin org.example/lib 1.0 SHA-256/cafebabe
                 */
                module foo {
                }
                """);
        writeResolved(Map.of("maven/org.example/lib", "1.0 SHA-256/cafebabe"));
        String result = run(file, pin -> pin.exported("pin-shared.properties").imported(true));
        assertThat(result)
                .as("the last bill of materials wins, so the shared one comes first")
                .isEqualTo("""
                        /**
                         * A module.
                         *
                         * @jenesis.release 25
                         * @jenesis.bom pin-shared.properties
                         * @jenesis.bom pin-own.properties
                         */
                        module foo {
                        }
                        """);
        assertThat(run(file, pin -> pin.exported("pin-shared.properties").imported(true)))
                .as("a second run finds the line it wrote")
                .isEqualTo(result);
    }

    @Test
    public void imports_the_exported_file_into_each_named_group_a_module_resolves() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                }
                """);
        writeResolved(Map.of("maven/org.example/lib", "1.0 SHA-256/cafebabe"));
        writeResolved("launcher", "runtime", Map.of("maven/org.example/start", "2.0 SHA-256/beefcafe"));
        assertThat(run(file, pin -> pin.exported("pin-shared.properties")
                .exportedGroups(new LinkedHashSet<>(List.of("main", "launcher", "absent")))
                .imported(true)))
                .contains("@jenesis.bom pin-shared.properties", "@jenesis.bom launcher/pin-shared.properties")
                .doesNotContain("absent", "@jenesis.pin");
    }

    @Test
    public void retaining_every_pin_drops_those_the_exported_file_holds() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin org.example/lib 0.9 SHA-256/old
                 * @jenesis.pin org.example/unresolved 1.0 SHA-256/kept
                 */
                module foo {
                }
                """);
        writeResolved(Map.of("maven/org.example/lib", "1.0 SHA-256/cafebabe"));
        assertThat(run(file, pin -> pin.exported("pin-shared.properties")
                .imported(true)
                .retain(PinModuleInfo.Retain.ALL)))
                .as("a pin left beside the import would override the file")
                .doesNotContain("org.example/lib")
                .contains("@jenesis.pin org.example/unresolved 1.0 SHA-256/kept");
    }

    @Test
    public void renders_dependencies_under_their_resolved_group() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                }
                """);
        writeResolved("tool", "runtime", Map.of("maven/org.example/lib", "1.0 SHA-256/cafebabe"));
        String result = run(file);
        assertThat(result).contains("@jenesis.pin tool/maven/org.example/lib 1.0 SHA-256/cafebabe");
        assertThat(result).doesNotContain("main/maven/org.example/lib");
    }

    @Test
    public void renders_main_group_maven_dependencies_as_bare_coordinates() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                }
                """);
        writeResolved(Map.of("maven/org.slf4j/slf4j-api", "2.0.16 SHA-256/cafebabe"));
        String result = run(file);
        assertThat(result).contains("@jenesis.pin org.slf4j/slf4j-api 2.0.16 SHA-256/cafebabe");
        assertThat(result).doesNotContain("main/maven/org.slf4j/slf4j-api");
    }

    @Test
    public void keeps_long_form_for_maven_coordinates_with_a_classifier() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                }
                """);
        writeResolved(Map.of("maven/org.example/lib/tests", "1.0 SHA-256/cafebabe"));
        String result = run(file);
        assertThat(result).contains("@jenesis.pin main/maven/org.example/lib/tests 1.0 SHA-256/cafebabe");
    }

    @Test
    public void refreshes_a_classified_pin_spelt_from_its_repository() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin maven/org.example/lib/tests 0.9
                 */
                module foo {
                }
                """);
        writeResolved(Map.of("maven/org.example/lib/tests", "1.0 SHA-256/cafebabe"));
        String result = run(file);
        assertThat(result)
                .as("maven/<coordinate> is read in the module's group, so it names the coordinate that was resolved")
                .contains("@jenesis.pin main/maven/org.example/lib/tests 1.0 SHA-256/cafebabe")
                .doesNotContain("0.9");
    }

    @Test
    public void writes_qualified_dependencies_as_jenesis_pin_tags() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                    requires bar;
                }
                """);
        writeResolved("kotlin", Map.of("maven/org.jetbrains/something", "1.2.3"));
        writeResolved("scala", Map.of("module/some.module", "3.5.2"));
        String result = run(file);
        assertThat(result).contains("@jenesis.pin kotlin/maven/org.jetbrains/something 1.2.3");
        assertThat(result).contains("@jenesis.pin scala/module/some.module 3.5.2");
    }

    @Test
    public void inserts_javadoc_when_absent() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.2.3 SHA-256/cafebabe"));
        String result = run(file);
        assertThat(result).contains("/**");
        assertThat(result).contains("@jenesis.pin bar 1.2.3 SHA-256/cafebabe");
        assertThat(result).contains("module foo {");
    }

    @Test
    public void replaces_existing_requires_block() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * Foo module.
                 *
                 * @jenesis.release 25
                 * @jenesis.pin bar 0.9
                 * @jenesis.pin baz 1.0
                 */
                module foo {
                  requires bar;
                  requires baz;
                }
                """);
        writeResolved(Map.of(
                "module/bar", "1.2.3 SHA-256/cafebabe",
                "module/baz", "2.0 SHA-256/deadbeef",
                "module/transitive", "3.0 SHA-256/feedface"));
        String result = run(file);
        assertThat(result).contains("@jenesis.release 25");
        assertThat(result).contains("Foo module.");
        assertThat(result).contains("@jenesis.pin bar 1.2.3 SHA-256/cafebabe");
        assertThat(result).contains("@jenesis.pin baz 2.0 SHA-256/deadbeef");
        assertThat(result).contains("@jenesis.pin transitive 3.0 SHA-256/feedface");
        assertThat(result).doesNotContain("@jenesis.pin bar 0.9");
        assertThat(result).doesNotContain("@jenesis.pin baz 1.0");
    }

    @Test
    public void omits_hash_when_not_supplied() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.2.3"));
        String result = run(file);
        assertThat(result).contains("@jenesis.pin bar 1.2.3\n");
        assertThat(result).doesNotContain("SHA-256");
    }

    @Test
    public void preserves_other_javadoc_block_tags() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * Test module.
                 *
                 * @jenesis.test foo
                 * @jenesis.release 25
                 */
                open module foo.test {
                  requires foo;
                }
                """);
        writeResolved("runtime", Map.of("module/junit", "5.11.3 SHA-256/cafebabe"));
        String result = run(file);
        assertThat(result).contains("@jenesis.test foo");
        assertThat(result).contains("@jenesis.release 25");
        assertThat(result).contains("@jenesis.pin junit 5.11.3 SHA-256/cafebabe");
        assertInsideJavadoc(result, "@jenesis.pin junit 5.11.3 SHA-256/cafebabe");
    }

    @Test
    public void inserts_inside_existing_javadoc_when_no_requires_present() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * Existing description.
                 *
                 * @jenesis.release 25
                 */
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/cafebabe"));
        String result = run(file);
        assertInsideJavadoc(result, "@jenesis.pin bar 1.0 SHA-256/cafebabe");
        assertThat(result.indexOf("@jenesis.release 25"))
                .isLessThan(result.indexOf("@jenesis.pin bar"));
        assertThat(result.indexOf("@jenesis.pin bar"))
                .isLessThan(result.indexOf("*/"));
    }

    @Test
    public void inserts_inside_existing_javadoc_with_only_other_tags() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.release 25
                 * @jenesis.test build.foo
                 */
                open module foo.test {
                  requires foo;
                }
                """);
        writeResolved(Map.of(
                "module/a", "1.0",
                "module/b", "2.0"));
        String result = run(file);
        assertInsideJavadoc(result, "@jenesis.pin a 1.0");
        assertInsideJavadoc(result, "@jenesis.pin b 2.0");
    }

    @Test
    public void continues_a_doc_comment_whose_text_starts_on_its_opening_line() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /** The module, described on the opening line.
                 *
                 * @jenesis.release 11
                 * @jenesis.pin bar 1.0
                 */
                module foo {
                  requires bar;
                  requires qux;
                }
                """);
        writeResolved(Map.of(
                "module/bar", "1.0 SHA-256/cafebabe",
                "module/qux", "2.0 SHA-256/beef"));
        assertThat(run(file)).isEqualTo("""
                /** The module, described on the opening line.
                 *
                 * @jenesis.release 11
                 * @jenesis.pin bar 1.0 SHA-256/cafebabe
                 * @jenesis.pin qux 2.0 SHA-256/beef
                 */
                module foo {
                  requires bar;
                  requires qux;
                }
                """);
    }

    @Test
    public void keeps_the_opening_of_a_doc_comment_whose_first_line_is_a_pin() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /** @jenesis.pin bar 1.0
                 */
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/cafebabe"));
        assertThat(run(file)).isEqualTo("""
                /**
                 * @jenesis.pin bar 1.0 SHA-256/cafebabe
                 */
                module foo {
                  requires bar;
                }
                """);
    }

    private static void assertInsideJavadoc(String content, String needle) {
        int needleIdx = content.indexOf(needle);
        assertThat(needleIdx).as("needle '%s' is present", needle).isNotNegative();
        int openingIdx = content.lastIndexOf("/**", needleIdx);
        int closingIdx = content.indexOf("*/", needleIdx);
        assertThat(openingIdx).as("'%s' is preceded by /**", needle).isNotNegative();
        assertThat(closingIdx).as("'%s' is followed by */", needle).isGreaterThan(needleIdx);
    }

    @Test
    public void emits_pins_for_each_repository() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                }
                """);
        writeResolved(Map.of(
                "maven/org.example/dep", "1.0",
                "module/picked", "2.0"));
        String result = run(file);
        assertThat(result).contains("@jenesis.pin picked 2.0");
        assertThat(result).contains("@jenesis.pin org.example/dep 1.0");
    }

    @Test
    public void pins_classified_module_with_classifier_in_version_value() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar-windows-x86_64", "1.2.3 SHA-256/cafebabe"));
        String result = run(file);
        assertThat(result).contains("@jenesis.pin bar :windows-x86_64:1.2.3 SHA-256/cafebabe");
        assertThat(result).doesNotContain("@jenesis.pin bar-windows-x86_64");
    }

    @Test
    public void pins_a_module_resolved_from_a_classified_maven_jar_with_its_classifier() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin bar :linux:1.2.2
                 */
                module foo {
                  requires bar;
                }
                """);
        SequencedProperties properties = loadInventory();
        properties.setProperty("module.dependency.0", "maven/org.example/bar/jar/linux/1.2.3 resolved/bar.jar SHA-256/cafebabe");
        properties.setProperty("module.dependency.0.scope", "compile");
        properties.setProperty("module.dependency.0.group", "main");
        properties.setProperty("module.dependency.1", "module/bar resolved/bar.jar SHA-256/cafebabe");
        properties.setProperty("module.dependency.1.scope", "compile");
        properties.setProperty("module.dependency.1.group", "main");
        properties.store(input.resolve(Inventory.INVENTORY));
        String result = run(file);
        assertThat(result).contains("@jenesis.pin bar :linux:1.2.3 SHA-256/cafebabe");
        assertThat(result).doesNotContain("@jenesis.pin bar 1.2.3");
    }

    @Test
    public void pins_a_module_resolved_from_a_classified_automatic_maven_jar_with_its_classifier() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin bar :linux:1.2.2
                 */
                module foo {
                  requires bar;
                }
                """);
        SequencedProperties properties = loadInventory();
        properties.setProperty("module.dependency.0", "maven/org.example/bar/jar/linux/1.2.3 resolved/bar.jar SHA-256/cafebabe");
        properties.setProperty("module.dependency.0.scope", "compile");
        properties.setProperty("module.dependency.0.group", "main");
        properties.setProperty("module.dependency.1", "module/bar/1.2.3 resolved/bar.jar SHA-256/cafebabe");
        properties.setProperty("module.dependency.1.scope", "compile");
        properties.setProperty("module.dependency.1.group", "main");
        properties.store(input.resolve(Inventory.INVENTORY));
        String result = run(file);
        assertThat(result).contains("@jenesis.pin bar :linux:1.2.3 SHA-256/cafebabe");
        assertThat(result).doesNotContain("@jenesis.pin bar 1.2.3");
    }

    @Test
    public void refreshes_the_classified_pin_of_an_aliased_artifact_in_the_form_the_alias_reads() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.alias natives.lib org.example/native-lib
                 * @jenesis.pin org.example/native-lib :linux:1.2.2
                 */
                module foo {
                  requires natives.lib;
                }
                """);
        writeResolved(Map.of("maven/org.example/native-lib/jar/linux", "1.2.3 SHA-256/cafebabe"));
        assertThat(run(file)).isEqualTo("""
                /**
                 * @jenesis.alias natives.lib org.example/native-lib
                 * @jenesis.pin org.example/native-lib :linux:1.2.3 SHA-256/cafebabe
                 */
                module foo {
                  requires natives.lib;
                }
                """);
    }

    @Test
    public void adds_the_version_to_a_pin_that_selects_the_classifier_of_an_aliased_artifact_alone() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.alias natives.lib org.example/native-lib
                 * @jenesis.pin org.example/native-lib :linux
                 */
                module foo {
                  requires natives.lib;
                }
                """);
        writeResolved(Map.of("maven/org.example/native-lib/jar/linux", "1.2.3 SHA-256/cafebabe"));
        assertThat(run(file)).isEqualTo("""
                /**
                 * @jenesis.alias natives.lib org.example/native-lib
                 * @jenesis.pin org.example/native-lib :linux:1.2.3 SHA-256/cafebabe
                 */
                module foo {
                  requires natives.lib;
                }
                """);
    }

    @Test
    public void refreshes_a_classified_pin_that_names_the_alias() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.alias natives.lib org.example/native-lib
                 * @jenesis.pin natives.lib :linux:1.2.2
                 */
                module foo {
                  requires natives.lib;
                }
                """);
        writeResolved(Map.of("maven/org.example/native-lib/jar/linux", "1.2.3 SHA-256/cafebabe"));
        assertThat(run(file)).isEqualTo("""
                /**
                 * @jenesis.alias natives.lib org.example/native-lib
                 * @jenesis.pin natives.lib :linux:1.2.3 SHA-256/cafebabe
                 */
                module foo {
                  requires natives.lib;
                }
                """);
    }

    @Test
    public void refreshes_the_guarded_classified_pin_of_an_aliased_artifact_on_the_matching_platform() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.alias natives.lib org.example/native-lib
                 * @jenesis.pin org.example/native-lib 1.0 SHA-256/beef
                 * @jenesis.pin org.example/native-lib :linux:1.2.2 (linux)
                 */
                module foo {
                  requires natives.lib;
                }
                """);
        writeResolved(Map.of("maven/org.example/native-lib/jar/linux", "1.2.3 SHA-256/cafebabe"));
        assertThat(run(file, new Platform(new TreeSet<>(Set.of("linux"))))).isEqualTo("""
                /**
                 * @jenesis.alias natives.lib org.example/native-lib
                 * @jenesis.pin org.example/native-lib 1.0 SHA-256/beef
                 * @jenesis.pin org.example/native-lib :linux:1.2.3 SHA-256/cafebabe (linux)
                 */
                module foo {
                  requires natives.lib;
                }
                """);
    }

    @Test
    public void keeps_the_classifier_an_aliased_artifact_selects_where_a_bom_supplies_its_version() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.alias natives.lib org.example/native-lib
                 * @jenesis.pin org.example/native-lib :linux:1.2.2
                 */
                module foo {
                  requires natives.lib;
                }
                """);
        writeResolved(Map.of("maven/org.example/native-lib/jar/linux", "1.2.3 SHA-256/cafebabe"));
        writeBomEntries(Map.of("main/maven/org.example/native-lib/jar/linux", "1.2.3 SHA-256/cafebabe"));
        assertThat(run(file)).isEqualTo("""
                /**
                 * @jenesis.alias natives.lib org.example/native-lib
                 * @jenesis.pin org.example/native-lib :linux
                 */
                module foo {
                  requires natives.lib;
                }
                """);
    }

    @Test
    public void pins_classified_module_in_tool_group() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                }
                """);
        writeResolved("scala", Map.of("module/some.module-win", "3.5.2"));
        String result = run(file);
        assertThat(result).contains("@jenesis.pin scala/module/some.module :win:3.5.2");
        assertThat(result).doesNotContain("some.module-win");
    }

    @Test
    public void updates_matched_fallback_and_preserves_unmatched_guard() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin bar :win:1.0 SHA-256/aaa (windows)
                 * @jenesis.pin bar 1.0 SHA-256/bbb
                 * @jenesis.pin other 0.9
                 */
                module foo {
                  requires bar;
                  requires other;
                }
                """);
        writeResolved(new LinkedHashMap<>(Map.of(
                "module/bar", "2.0 SHA-256/cafebabe",
                "module/other", "1.0 SHA-256/dadada")));
        String result = run(file, Platform.of("linux,x86_64"));
        assertThat(result).contains("@jenesis.pin bar :win:1.0 SHA-256/aaa (windows)");
        assertThat(result).contains("@jenesis.pin bar 2.0 SHA-256/cafebabe");
        assertThat(result).doesNotContain("@jenesis.pin bar 1.0 SHA-256/bbb");
        assertThat(result).contains("@jenesis.pin other 1.0 SHA-256/dadada");
        assertThat(result).doesNotContain("@jenesis.pin other 0.9");
    }

    @Test
    public void updates_matched_guard_and_preserves_fallback() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin bar :win:1.0 SHA-256/aaa (windows)
                 * @jenesis.pin bar 1.0 SHA-256/bbb
                 */
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar-win", "1.1 SHA-256/fresh"));
        String result = run(file, Platform.of("windows,x86_64"));
        assertThat(result).contains("@jenesis.pin bar :win:1.1 SHA-256/fresh (windows)");
        assertThat(result).contains("@jenesis.pin bar 1.0 SHA-256/bbb");
        assertThat(result).doesNotContain("SHA-256/aaa");
    }

    @Test
    public void updates_only_the_matched_guard_among_several_and_retains_the_rest() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin bar :win:1.0 SHA-256/win (windows)
                 * @jenesis.pin bar :leg:2.0 SHA-256/leg (legacy)
                 * @jenesis.pin bar 3.0 SHA-256/fb
                 */
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar-leg", "9.9 SHA-256/fresh"));
        String result = run(file, Platform.of("linux,x86_64,legacy"));
        assertThat(result).contains("@jenesis.pin bar :leg:9.9 SHA-256/fresh (legacy)");
        assertThat(result).contains("@jenesis.pin bar :win:1.0 SHA-256/win (windows)");
        assertThat(result).contains("@jenesis.pin bar 3.0 SHA-256/fb");
        assertThat(result).doesNotContain("SHA-256/leg ");
    }

    @Test
    public void updates_matched_guard_without_hash() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin bar :win:1.0 (windows)
                 * @jenesis.pin bar 1.0
                 */
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar-win", "1.1"));
        String result = run(file, Platform.of("windows,x86_64"));
        assertThat(result).contains("@jenesis.pin bar :win:1.1 (windows)");
        assertThat(result).contains("@jenesis.pin bar 1.0\n");
        assertThat(result).doesNotContain("SHA-256");
    }

    @Test
    public void preserves_guarded_key_without_local_resolution() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin bar :win:1.0 (windows)
                 * @jenesis.pin other 0.9
                 */
                module foo {
                  requires bar;
                  requires other;
                }
                """);
        writeResolved(Map.of("module/other", "1.0 SHA-256/dadada"));
        String result = run(file, Platform.of("linux,x86_64"));
        assertThat(result).contains("@jenesis.pin bar :win:1.0 (windows)");
        assertThat(result).contains("@jenesis.pin other 1.0 SHA-256/dadada");
        assertThat(result).doesNotContain("@jenesis.pin other 0.9");
    }

    @Test
    public void drops_unreached_pins_of_a_resolved_group_and_keeps_those_of_other_groups() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin dokka/maven/org.jsoup/jsoup 1.16.1 SHA-256/dadada
                 * @jenesis.pin org.opentest4j 1.3.0
                 * @jenesis.pin org.opentest4j/opentest4j 1.3.0
                 * @jenesis.pin bar 0.9
                 */
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/cafebabe"));
        String result = run(file);
        assertInsideJavadoc(result, "@jenesis.pin dokka/maven/org.jsoup/jsoup 1.16.1 SHA-256/dadada");
        assertThat(result)
                .as("a group no closure resolved may belong to a build this run did not configure,"
                        + " while an unreached pin of a resolved group is obsolete")
                .doesNotContain("org.opentest4j")
                .contains("@jenesis.pin bar 1.0 SHA-256/cafebabe")
                .doesNotContain("@jenesis.pin bar 0.9");
    }

    @Test
    public void keeps_every_unreached_pin_when_retaining_all() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin dokka/maven/org.jsoup/jsoup 1.16.1 SHA-256/dadada
                 * @jenesis.pin org.opentest4j 1.3.0
                 * @jenesis.pin org.opentest4j/opentest4j 1.3.0
                 * @jenesis.pin bar 0.9
                 */
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/cafebabe"));
        String result = run(file, pin -> pin.retain(PinModuleInfo.Retain.ALL));
        assertInsideJavadoc(result, "@jenesis.pin dokka/maven/org.jsoup/jsoup 1.16.1 SHA-256/dadada");
        assertInsideJavadoc(result, "@jenesis.pin org.opentest4j 1.3.0");
        assertInsideJavadoc(result, "@jenesis.pin org.opentest4j/opentest4j 1.3.0");
        assertThat(result).contains("@jenesis.pin bar 1.0 SHA-256/cafebabe").doesNotContain("@jenesis.pin bar 0.9");
    }

    @Test
    public void drops_every_unreached_pin_when_retaining_none() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin dokka/maven/org.jsoup/jsoup 1.16.1 SHA-256/dadada
                 * @jenesis.pin org.opentest4j 1.3.0
                 * @jenesis.pin org.opentest4j/opentest4j 1.3.0
                 * @jenesis.pin bar 0.9
                 */
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/cafebabe"));
        String result = run(file, pin -> pin.retain(PinModuleInfo.Retain.NONE));
        assertThat(result)
                .doesNotContain("dokka")
                .doesNotContain("org.opentest4j")
                .contains("@jenesis.pin bar 1.0 SHA-256/cafebabe");
    }

    @Test
    public void refuses_an_unknown_retention() {
        assertThatThrownBy(() -> PinModuleInfo.ofEnvironment(new Environment(Map.of("pin.retain", "some")),
                "module",
                "",
                List.of(),
                new HashDigestFunction("SHA-256")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown pin retention: some (expected groups, all or none)");
    }

    @Test
    public void refuses_a_negative_ceiling_on_the_modules_rewritten_at_once() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin bar 0.9
                 */
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/cafebabe"));
        settings.put("pin.concurrency", "-1");
        try {
            assertThatThrownBy(() -> run(file))
                    .as("a pin run fans out one step per module and each holds a whole closure,"
                            + " so the ceiling is what keeps a wide tree inside its heap")
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Pin concurrency must not be negative: -1");
        } finally {
            settings.remove("pin.concurrency");
        }
    }

    @Test
    public void reports_each_kept_pin() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin dokka/maven/org.jsoup/jsoup 1.16.1 SHA-256/dadada
                 * @jenesis.pin org.opentest4j 1.3.0
                 * @jenesis.pin bar 0.9
                 */
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/cafebabe"));
        StringBuilder captured = new StringBuilder();
        run(file, pin -> pin.printing(line -> captured.append(line).append('\n'), Palette.ANSI));
        assertThat(captured.toString())
                .as("a kept line is either a pin for a closure this run did not resolve or a leftover,"
                        + " and jenesis.print.pins is what names it")
                .contains("dokka/maven/org.jsoup/jsoup 1.16.1 SHA-256/dadada")
                .doesNotContain("org.opentest4j")
                .doesNotContain("bar");
    }

    @Test
    public void kept_pin_survives_a_second_run() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin dokka/maven/org.jsoup/jsoup 1.16.1 SHA-256/dadada
                 */
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/cafebabe"));
        String afterFirst = run(file);
        String afterSecond = run(file);
        assertThat(afterSecond).isEqualTo(afterFirst);
        assertThat(afterSecond).contains("@jenesis.pin dokka/maven/org.jsoup/jsoup 1.16.1 SHA-256/dadada");
    }

    @Test
    public void second_run_with_same_input_is_a_noop() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/cafebabe"));
        String afterFirst = run(file);
        String afterSecond = run(file);
        assertThat(afterSecond).isEqualTo(afterFirst);
    }

    @Test
    public void recomputes_checksum_when_jar_is_present() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                  requires bar;
                }
                """);
        Path artifacts = Files.createDirectory(input.resolve("resolved"));
        Path jar = artifacts.resolve("module-bar-1.2.3.jar");
        byte[] payload = "jar-bytes".getBytes(StandardCharsets.UTF_8);
        Files.write(jar, payload);
        writeResolved(Map.of("module/bar", "1.2.3 SHA-256/stale"));
        String result = run(file);
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
        String expected = HexFormat.of().formatHex(digest.digest(payload));
        assertThat(result).contains("@jenesis.pin bar 1.2.3 SHA-256/" + expected);
        assertThat(result).doesNotContain("SHA-256/stale");
    }

    @Test
    public void skips_internal_coordinates_from_identity() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                  requires bar;
                }
                """);
        writeResolved(new LinkedHashMap<>(Map.of(
                "module/internal", "1.0",
                "module/external", "2.0")));
        writeIdentity(Map.of("module/internal/1.0", ""));
        String result = run(file);
        assertThat(result).doesNotContain("@jenesis.pin internal");
        assertInsideJavadoc(result, "@jenesis.pin external 2.0");
    }

    @Test
    public void keeps_a_pin_that_selects_a_classifier_of_a_module_the_build_builds() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin internal :platform-a
                 */
                module foo {
                  requires internal;
                  requires external;
                }
                """);
        writeResolved(new LinkedHashMap<>(Map.of(
                "module/internal-platform-a", "1.0",
                "module/external", "2.0")));
        writeIdentity(Map.of("module/internal/1.0", "", "module/internal-platform-a/1.0", ""));
        String result = run(file);
        assertThat(result)
                .as("pin resolves no module the build builds, so what selects one is the author's and stays as written")
                .contains("@jenesis.pin internal :platform-a")
                .doesNotContain("@jenesis.pin internal :platform-a:");
        assertInsideJavadoc(result, "@jenesis.pin external 2.0");
    }

    @Test
    public void computes_qualified_checksum_from_jar() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                  requires bar;
                }
                """);
        Path artifacts = Files.createDirectory(input.resolve("resolved"));
        Path jar = artifacts.resolve("maven-org.jetbrains-something-1.2.3.jar");
        byte[] payload = "qualified-bytes".getBytes(StandardCharsets.UTF_8);
        Files.write(jar, payload);
        writeResolved("kotlin", Map.of("maven/org.jetbrains/something", "1.2.3"));
        String result = run(file);
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
        String expected = HexFormat.of().formatHex(digest.digest(payload));
        assertThat(result).contains("@jenesis.pin kotlin/maven/org.jetbrains/something 1.2.3 SHA-256/" + expected);
    }

    @Test
    public void bom_covered_dependency_is_not_pinned() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/aaaa"));
        writeBomEntries(Map.of("main/module/bar", "1.0 SHA-256/aaaa"));
        String result = run(file);
        assertThat(result).doesNotContain("@jenesis.pin");
    }

    @Test
    public void bom_covered_existing_pin_line_is_removed() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.pin bar 1.0 SHA-256/aaaa
                 */
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/aaaa"));
        writeBomEntries(Map.of("main/module/bar", "1.0 SHA-256/aaaa"));
        String result = run(file);
        assertThat(result).doesNotContain("@jenesis.pin");
    }

    @Test
    public void bom_version_mismatch_keeps_the_pin() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/aaaa"));
        writeBomEntries(Map.of("main/module/bar", "2.0 SHA-256/aaaa"));
        String result = run(file);
        assertThat(result).contains("@jenesis.pin bar 1.0 SHA-256/aaaa");
    }

    @Test
    public void bom_checksum_mismatch_keeps_the_pin() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/aaaa"));
        writeBomEntries(Map.of("main/module/bar", "1.0 SHA-256/bbbb"));
        String result = run(file);
        assertThat(result).contains("@jenesis.pin bar 1.0 SHA-256/aaaa");
    }

    @Test
    public void version_only_pinning_skips_checksums() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/aaaa"));
        String result = run(file, step -> step.checksum(false));
        assertThat(result).contains("@jenesis.pin bar 1.0");
        assertThat(result).doesNotContain("SHA-256");
    }

    @Test
    public void version_only_pinning_treats_version_match_as_covered() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/aaaa"));
        writeBomEntries(Map.of("main/module/bar", "1.0"));
        String result = run(file, step -> step.checksum(false));
        assertThat(result).doesNotContain("@jenesis.pin");
    }

    @Test
    public void bom_reference_is_pinned_with_its_file_hash() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.bom acme.platform 1.0
                 */
                module foo {
                  requires bar;
                }
                """);
        Path bom = writeBomReference("main/module/acme.platform", "1.0", "bar = 1.0\n");
        String result = run(file);
        assertThat(result).contains("@jenesis.bom acme.platform 1.0 "
                + new HashDigestFunction("SHA-256").encodedHash(bom));
    }

    @Test
    public void version_only_pinning_pins_bom_reference_without_hash() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.bom acme.platform 1.0 SHA-256/aaaa
                 */
                module foo {
                  requires bar;
                }
                """);
        writeBomReference("main/module/acme.platform", "1.0", "bar = 1.0\n");
        String result = run(file, step -> step.checksum(false));
        assertThat(result).contains("@jenesis.bom acme.platform 1.0\n");
        assertThat(result).doesNotContain("SHA-256");
    }

    @Test
    public void guarded_bom_reference_refreshes_the_local_match_only() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.bom acme.platform 2.0 SHA-256/aaaa (windows)
                 * @jenesis.bom acme.platform 1.0
                 */
                module foo {
                  requires bar;
                }
                """);
        Path bom = writeBomReference("main/module/acme.platform", "1.0", "bar = 1.0\n");
        String result = run(file);
        assertThat(result).contains("@jenesis.bom acme.platform 2.0 SHA-256/aaaa (windows)");
        assertThat(result).contains("@jenesis.bom acme.platform 1.0 "
                + new HashDigestFunction("SHA-256").encodedHash(bom));
    }

    @Test
    public void guarded_bom_reference_that_matches_is_refreshed_with_its_guard() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.bom acme.platform 2.0 (windows)
                 * @jenesis.bom acme.platform 1.0
                 */
                module foo {
                  requires bar;
                }
                """);
        Path bom = writeBomReference("main/module/acme.platform", "2.0", "bar = 2.0\n");
        String result = run(file, Platform.of("windows"));
        assertThat(result)
                .as("the guard is written back as the parser reads it")
                .contains("@jenesis.bom acme.platform 2.0 "
                        + new HashDigestFunction("SHA-256").encodedHash(bom)
                        + " (windows)\n");
        assertThat(result).contains("@jenesis.bom acme.platform 1.0\n");
        assertThat(new ModuleInfoParser().identify(Files.writeString(file, result)))
                .as("what a pin writes is parsed again by the next build")
                .isNotNull();
    }

    @Test
    public void floating_and_local_bom_declarations_stay_untouched() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.bom acme.platform
                 * @jenesis.bom pin-team.properties
                 */
                module foo {
                  requires bar;
                }
                """);
        String result = run(file);
        assertThat(result).contains("@jenesis.bom acme.platform\n");
        assertThat(result).contains("@jenesis.bom pin-team.properties");
    }

    @Test
    public void maven_bom_reference_is_pinned_version_only() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.bom org.acme/platform-bom 1.0
                 */
                module foo {
                }
                """);
        writeBomVersion("main/maven/org.acme/platform-bom", "2.0");
        String result = run(file);
        assertThat(result).contains("@jenesis.bom org.acme/platform-bom 2.0\n");
        assertThat(result).doesNotContain("SHA-256");
    }

    @Test
    public void flatten_removes_maven_bom_declaration() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.bom org.acme/platform-bom 1.0
                 */
                module foo {
                }
                """);
        writeBomVersion("main/maven/org.acme/platform-bom", "1.0");
        String result = run(file, step -> step.flatten(true));
        assertThat(result).doesNotContain("@jenesis.bom");
    }

    @Test
    public void flatten_removes_bom_declarations_and_pins_the_closure() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.bom acme.platform 1.0 SHA-256/cccc
                 * @jenesis.bom pin-team.properties
                 */
                module foo {
                  requires bar;
                }
                """);
        writeResolved(Map.of("module/bar", "1.0 SHA-256/aaaa"));
        writeBomEntries(Map.of("main/module/bar", "1.0 SHA-256/aaaa"));
        String result = run(file, step -> step.flatten(true));
        assertThat(result).doesNotContain("@jenesis.bom");
        assertThat(result).contains("@jenesis.pin bar 1.0 SHA-256/aaaa");
    }

    @Test
    public void flatten_rejects_guarded_bom_declarations() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.bom acme.platform 1.0 (windows)
                 */
                module foo {
                  requires bar;
                }
                """);
        assertThatThrownBy(() -> run(file, step -> step.flatten(true)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot flatten platform-guarded BOM declaration");
    }

    @Test
    public void writes_a_pin_into_a_markdown_documentation_comment() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /// A module documented in Markdown.
                ///
                /// @jenesis.release 25
                module foo {
                }
                """);
        writeResolved(Map.of("maven/org.example/lib", "1.0 SHA-256/cafebabe"));
        String result = run(file);
        assertThat(result)
                .as("a pin is written in the form the comment already uses")
                .contains("/// @jenesis.pin org.example/lib 1.0 SHA-256/cafebabe")
                .doesNotContain("/**")
                .doesNotContain(" * @jenesis.pin");
        assertThat(result)
                .as("the comment keeps the lines it already had")
                .contains("/// A module documented in Markdown.")
                .contains("/// @jenesis.release 25");
    }

    @Test
    public void refreshes_a_pin_already_in_a_markdown_documentation_comment() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /// A module documented in Markdown.
                ///
                /// @jenesis.pin org.example/lib 0.9 SHA-256/0000
                module foo {
                }
                """);
        writeResolved(Map.of("maven/org.example/lib", "1.0 SHA-256/cafebabe"));
        String result = run(file);
        assertThat(result.split("@jenesis\\.pin", -1))
                .as("the coordinate keeps exactly one pin line")
                .hasSize(2);
        assertThat(result).contains("/// @jenesis.pin org.example/lib 1.0 SHA-256/cafebabe");
    }

    @Test
    public void resolves_a_bom_reference_in_a_markdown_documentation_comment() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /// A module documented in Markdown.
                ///
                /// @jenesis.bom org.acme/platform-bom 1.0
                module foo {
                }
                """);
        writeBomVersion("main/maven/org.acme/platform-bom", "2.0");
        String result = run(file);
        assertThat(result).contains("/// @jenesis.bom org.acme/platform-bom 2.0");
    }

    @Test
    public void leaves_a_traditional_comment_in_its_own_form() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * A module documented in HTML.
                 */
                module foo {
                }
                """);
        writeResolved(Map.of("maven/org.example/lib", "1.0 SHA-256/cafebabe"));
        String result = run(file);
        assertThat(result)
                .as("the form of the comment is the form the pin is written in")
                .contains(" * @jenesis.pin org.example/lib 1.0 SHA-256/cafebabe")
                .doesNotContain("///");
    }

    @Test
    public void writes_a_pin_when_there_is_no_documentation_comment() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                }
                """);
        writeResolved(Map.of("maven/org.example/lib", "1.0 SHA-256/cafebabe"));
        String result = run(file);
        assertThat(result)
                .as("a file with no comment gets a traditional one, since there is no form to follow")
                .contains("/**")
                .contains(" * @jenesis.pin org.example/lib 1.0 SHA-256/cafebabe")
                .contains("*/");
        assertThat(result.indexOf("/**"))
                .as("the comment is written above the declaration it documents")
                .isLessThan(result.indexOf("module foo"));
    }

    @Test
    public void writes_a_pin_above_annotations_when_there_is_no_documentation_comment() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                import java.lang.Deprecated;

                @Deprecated
                open module foo {
                }
                """);
        writeResolved(Map.of("maven/org.example/lib", "1.0 SHA-256/cafebabe"));
        String result = run(file);
        assertThat(result.indexOf("/**"))
                .as("the comment documents the declaration, so it precedes its annotations")
                .isGreaterThan(result.indexOf("import"))
                .isLessThan(result.indexOf("@Deprecated"));
        assertThat(result).contains(" * @jenesis.pin org.example/lib 1.0 SHA-256/cafebabe");
    }

    @Test
    public void writes_a_pin_into_a_markdown_comment_that_has_no_tags_yet() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /// A module documented in Markdown, with prose only.
                module foo {
                }
                """);
        writeResolved(Map.of("maven/org.example/lib", "1.0 SHA-256/cafebabe"));
        String result = run(file);
        assertThat(result)
                .as("the form is taken from the comment, not from the tags it happens to carry")
                .contains("/// @jenesis.pin org.example/lib 1.0 SHA-256/cafebabe")
                .doesNotContain("/**");
        assertThat(result).contains("/// A module documented in Markdown, with prose only.");
    }

    @Test
    public void refreshes_a_guarded_pin_in_a_traditional_comment() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * A module documented in HTML.
                 *
                 * @jenesis.pin org.example/lib 0.9 SHA-256/0000 (linux)
                 */
                module foo {
                }
                """);
        writeResolved(Map.of("maven/org.example/lib", "1.0 SHA-256/cafebabe"));
        String result = run(file, Platform.of("linux"));
        assertThat(result)
                .as("the control for the Markdown case: a guard survives a refresh")
                .contains(" * @jenesis.pin org.example/lib 1.0 SHA-256/cafebabe (linux)");
    }

    @Test
    public void refreshes_a_guarded_pin_in_a_markdown_comment() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /// A module documented in Markdown.
                ///
                /// @jenesis.pin org.example/lib 0.9 SHA-256/0000 (linux)
                module foo {
                }
                """);
        writeResolved(Map.of("maven/org.example/lib", "1.0 SHA-256/cafebabe"));
        String result = run(file, Platform.of("linux"));
        assertThat(result)
                .as("a guarded line keeps its guard and its form")
                .contains("/// @jenesis.pin org.example/lib 1.0 SHA-256/cafebabe (linux)");
    }

    @Test
    public void flattens_a_bom_declaration_in_a_markdown_comment() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /// A module documented in Markdown.
                ///
                /// @jenesis.bom org.acme/platform-bom 1.0
                module foo {
                }
                """);
        writeBomEntries(Map.of("main/maven/org.example/lib", "1.0"));
        String result = run(file, step -> step.flatten(true));
        assertThat(result)
                .as("flatten removes the declaration whichever form carried it")
                .doesNotContain("@jenesis.bom");
        assertThat(result).contains("/// A module documented in Markdown.");
    }

    @Test
    public void declares_the_release_of_a_module_without_a_comment() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                }
                """);
        assertThat(run(file, pin -> pin.release("25"))).isEqualTo("""
                /**
                 * @jenesis.release 25
                 */
                module foo {
                }
                """);
    }

    @Test
    public void declares_the_release_ahead_of_the_other_tags() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * A module.
                 *
                 * @jenesis.main foo.Main
                 * @jenesis.pin bar 0.9
                 */
                module foo {
                }
                """);
        writeResolved(Map.of("module/bar", "1.0"));
        assertThat(run(file, pin -> pin.release("25"))).isEqualTo("""
                /**
                 * A module.
                 *
                 * @jenesis.release 25
                 * @jenesis.main foo.Main
                 * @jenesis.pin bar 1.0
                 */
                module foo {
                }
                """);
    }

    @Test
    public void keeps_the_release_a_module_declares() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /**
                 * @jenesis.release 17
                 */
                module foo {
                }
                """);
        writeResolved(Map.of("module/bar", "1.0"));
        assertThat(run(file, pin -> pin.release("25"))).isEqualTo("""
                /**
                 * @jenesis.release 17
                 * @jenesis.pin bar 1.0
                 */
                module foo {
                }
                """);
    }

    @Test
    public void adds_no_release_where_none_is_handed() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                module foo {
                }
                """);
        assertThat(run(file, pin -> pin.release(null))).isEqualTo("""
                module foo {
                }
                """);
    }

    @Test
    public void opens_a_comment_of_one_line_to_declare_the_release() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /** A module. */
                module foo {
                }
                """);
        assertThat(run(file, pin -> pin.release("25"))).isEqualTo("""
                /** A module.
                 * @jenesis.release 25
                 */
                module foo {
                }
                """);
    }

    @Test
    public void declares_the_release_in_a_markdown_comment() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /// A module.
                module foo {
                }
                """);
        assertThat(run(file, pin -> pin.release("25"))).isEqualTo("""
                /// A module.
                /// @jenesis.release 25
                module foo {
                }
                """);
    }

    @Test
    public void declares_the_release_ahead_of_a_tag_that_opens_the_comment() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /** @jenesis.main foo.Main */
                module foo {
                }
                """);
        assertThat(run(file, pin -> pin.release("25"))).isEqualTo("""
                /**
                 * @jenesis.release 25
                 * @jenesis.main foo.Main */
                module foo {
                }
                """);
    }

    @Test
    public void declares_the_release_ahead_of_a_tag_that_opens_the_comment_and_the_pins_after_it() throws IOException {
        Path file = root.resolve("module-info.java");
        Files.writeString(file, """
                /** @jenesis.main foo.Main */
                module foo {
                }
                """);
        writeResolved(Map.of("module/bar", "1.0"));
        assertThat(run(file, pin -> pin.release("25"))).isEqualTo("""
                /**
                 * @jenesis.release 25
                 * @jenesis.main foo.Main
                 * @jenesis.pin bar 1.0
                 */
                module foo {
                }
                """);
    }
}
