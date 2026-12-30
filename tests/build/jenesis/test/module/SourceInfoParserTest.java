package build.jenesis.test.module;

import module java.base;
import module org.junit.jupiter.api;
import build.jenesis.Platform;
import build.jenesis.module.SourceInfo;
import build.jenesis.module.SourceInfoParser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class SourceInfoParserTest {

    @TempDir
    private Path folder;

    @Test
    public void names_the_imported_modules_the_jdk_does_not_hold() throws IOException {
        SourceInfo info = identify("""
                import module java.base;
                import module foo.bar;
                import module foo.qux;
                import java.util.List;

                void main() {}
                """);

        assertThat(info.file()).isEqualTo(folder.resolve("Sample.java"));
        assertThat(info.imports()).containsExactly("foo.bar", "foo.qux");
        assertThat(info.versions()).isEmpty();
    }

    @Test
    public void reads_a_declared_class_as_it_reads_a_compact_one() throws IOException {
        SourceInfo info = identify("""
                package sample;

                import module foo.bar;

                public class Sample {
                    public static void main(String[] args) {}
                }
                """);

        assertThat(info.imports()).containsExactly("foo.bar");
    }

    @Test
    public void reads_the_pins_of_the_main_method() throws IOException {
        SourceInfo info = identify("""
                import module foo.bar;

                /**
                 * Greets.
                 *
                 * @jenesis.pin foo.bar 1.2.3
                 * @jenesis.pin org.example/qux 4.5.6 SHA-256/cafebabe
                 */
                void main() {}
                """);

        assertThat(info.versions()).containsExactly(
                Map.entry("module/foo.bar", "1.2.3"),
                Map.entry("maven/org.example/qux", "4.5.6 SHA-256/cafebabe"));
    }

    @Test
    public void reads_the_pins_of_a_markdown_comment() throws IOException {
        SourceInfo info = identify("""
                import module foo.bar;

                class Sample {
                    /// Greets.
                    ///
                    /// @jenesis.pin foo.bar 1.2.3
                    static void main(String[] args) {}
                }
                """);

        assertThat(info.versions()).containsExactly(Map.entry("module/foo.bar", "1.2.3"));
    }

    @Test
    public void selects_the_pin_guarded_for_the_platform() throws IOException {
        String source = """
                import module foo.bar;

                /**
                 * @jenesis.pin foo.bar 1.0
                 * @jenesis.pin foo.bar :natives:1.0 (linux)
                 */
                void main() {}
                """;

        assertThat(identify(source, "linux").versions()).containsExactly(Map.entry("module/foo.bar", ":natives:1.0"));
        assertThat(identify(source, "windows").versions()).containsExactly(Map.entry("module/foo.bar", "1.0"));
    }

    @Test
    public void leaves_a_syntax_error_to_the_compiler() throws IOException {
        SourceInfo info = identify("""
                import module foo.bar;

                void main() { int value = ; }
                """);

        assertThat(info.imports()).containsExactly("foo.bar");
    }

    @Test
    public void refuses_a_tag_it_would_not_honor() {
        assertThatThrownBy(() -> identify("""
                import module foo.bar;

                /**
                 * @jenesis.alias foo.bar org.example/bar
                 */
                void main() {}
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported @jenesis.alias")
                .hasMessageContaining("module-info.java");
    }

    @Test
    public void refuses_a_pin_outside_of_the_main_method() {
        String pin = "/** @jenesis.pin foo.bar 1.2.3 */\n", load = "import module foo.bar;\n";
        for (String source : List.of(pin + load + "void main() {}",
                load + pin + "class Sample { void main() {} }",
                load + pin + "void other() {}\nvoid main() {}")) {
            assertThatThrownBy(() -> identify(source))
                    .as("a pin would be passed over in silence in " + source)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Misplaced @jenesis.pin in Sample.java")
                    .hasMessageContaining("the main method that is run");
        }
    }

    @Test
    public void reads_the_modules_of_every_file_it_refers_to() throws IOException {
        Files.writeString(folder.resolve("Direct.java"), """
                import module foo.direct;
                class Direct extends Unresolved { static Indirect next() { return new Indirect(); } }
                """);
        Files.writeString(folder.resolve("Indirect.java"), "import module foo.indirect; class Indirect {}");
        Files.writeString(folder.resolve("Unrelated.java"), """
                /** @jenesis.pin foo.unrelated 1.0 */
                import module foo.unrelated;
                class Unrelated {}
                """);

        SourceInfo info = identify("""
                import module foo.bar;

                void main() { Unresolved.each(value -> Direct.next()); }
                """);

        assertThat(info.imports())
                .as("no module is resolved yet, so a reference is followed from within what does not compile")
                .containsExactly("foo.bar", "foo.direct", "foo.indirect");
    }

    @Test
    public void follows_references_from_the_root_of_a_package() throws IOException {
        Path sample = Files.createDirectories(folder.resolve("sample")), util = Files.createDirectories(sample.resolve("util"));
        Files.writeString(util.resolve("Tool.java"), """
                package sample.util;
                import module foo.tool;
                public class Tool { public static void run() {} }
                """);
        Path main = Files.writeString(sample.resolve("Main.java"), """
                package sample;
                import sample.util.Tool;
                class Main { static void main(String[] args) { Tool.run(); } }
                """);

        SourceInfo info = new SourceInfoParser(new Platform()).identify(main);

        assertThat(info.root()).isEqualTo(folder.toAbsolutePath().normalize());
        assertThat(info.imports()).containsExactly("foo.tool");
    }

    @Test
    public void reads_no_pin_from_a_file_it_refers_to() throws IOException {
        String source = "void main() { new Other(); }";
        Path other = folder.resolve("Other.java");
        Files.writeString(other, """
                import module foo.other;
                class Other {
                    /** @jenesis.pin foo.other 1.0 */
                    static void main(String[] args) {}
                }
                """);

        SourceInfo info = identify(source);
        assertThat(info.imports()).containsExactly("foo.other");
        assertThat(info.versions())
                .as("the pins of another program count where that program is run")
                .isEmpty();

        Files.writeString(other, "import module foo.other; /** @jenesis.pin foo.other 1.0 */ class Other {}");
        assertThatThrownBy(() -> identify(source))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Misplaced @jenesis.pin in Other.java");
    }

    @Test
    public void refuses_a_pin_of_another_group() {
        assertThatThrownBy(() -> identify("""
                import module foo.bar;

                /**
                 * @jenesis.pin plugin.foo/module/foo.bar 1.2.3
                 */
                void main() {}
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("has no group plugin.foo");
    }

    @Test
    public void refuses_a_file_that_does_not_exist() {
        assertThatThrownBy(() -> new SourceInfoParser(new Platform()).identify(folder.resolve("Missing.java")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Missing.java@<version>");
    }

    @Test
    public void names_the_class_that_java_runs() throws IOException {
        assertThat(identify("void main() {}").mainClass()).isEqualTo("Sample");
        assertThat(identify("package foo; class First { static void main(String[] args) {} } class Sample {}").mainClass())
                .as("the first class runs where it has a main method")
                .isEqualTo("foo.First");
        assertThat(identify("package foo; class First {} class Sample { static void main(String[] args) {} }").mainClass())
                .as("the class named as the file runs where the first has none")
                .isEqualTo("foo.Sample");
        assertThat(identify("class First { void main(int value) {} } class Sample { void main() {} }").mainClass())
                .isEqualTo("Sample");
        assertThat(identify("class First extends Base {} class Base { public static void main(String... args) {} }").mainClass())
                .as("an inherited main method counts")
                .isEqualTo("First");
    }

    @Test
    public void names_the_files_it_read_and_the_folders_that_could_hold_another() throws IOException {
        Path root = folder.toRealPath();
        Files.writeString(root.resolve("Unrelated.java"), "class Unrelated {}");
        Files.writeString(root.resolve("Other.java"), "class Other {}");

        SourceInfo info = new SourceInfoParser(new Platform()).identify(Files.writeString(root.resolve("Sample.java"),
                "import foo.bar.*; void main() { new Other(); }"));

        assertThat(info.files()).containsExactly(root.resolve("Sample.java"), root.resolve("Other.java"));
        assertThat(info.folders()).containsExactly(root, root.resolve("foo/bar"));
    }

    private SourceInfo identify(String source) throws IOException {
        return identify(source, "linux");
    }

    private SourceInfo identify(String source, String platform) throws IOException {
        return new SourceInfoParser(Platform.of(platform))
                .identify(Files.writeString(folder.resolve("Sample.java"), source));
    }
}
