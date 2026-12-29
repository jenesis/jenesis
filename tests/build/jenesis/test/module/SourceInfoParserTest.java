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
    public void reads_the_pins_above_the_first_import() throws IOException {
        SourceInfo info = identify("""
                /**
                 * Greets.
                 *
                 * @jenesis.pin foo.bar 1.2.3
                 * @jenesis.pin org.example/qux 4.5.6 SHA-256/cafebabe
                 */
                import module foo.bar;

                /** Greets. */
                void main() {}
                """);

        assertThat(info.versions()).containsExactly(
                Map.entry("module/foo.bar", "1.2.3"),
                Map.entry("maven/org.example/qux", "4.5.6 SHA-256/cafebabe"));
    }

    @Test
    public void reads_the_pins_of_a_markdown_comment() throws IOException {
        SourceInfo info = identify("""
                /// Greets.
                ///
                /// @jenesis.pin foo.bar 1.2.3
                import module foo.bar;

                void main() {}
                """);

        assertThat(info.versions()).containsExactly(Map.entry("module/foo.bar", "1.2.3"));
    }

    @Test
    public void selects_the_pin_guarded_for_the_platform() throws IOException {
        String source = """
                /**
                 * @jenesis.pin foo.bar 1.0
                 * @jenesis.pin foo.bar :natives:1.0 (linux)
                 */
                import module foo.bar;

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
                /**
                 * @jenesis.alias foo.bar org.example/bar
                 */
                import module foo.bar;

                void main() {}
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported @jenesis.alias")
                .hasMessageContaining("module-info.java");
    }

    @Test
    public void refuses_a_pin_that_no_import_follows() {
        for (String declaration : List.of("void main() {}", "class Sample { void main() {} }")) {
            assertThatThrownBy(() -> identify("""
                    import module foo.bar;

                    /**
                     * @jenesis.pin foo.bar 1.2.3
                     */
                    """ + declaration))
                    .as("a pin on " + declaration + " would be passed over in silence")
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Misplaced @jenesis.pin")
                    .hasMessageContaining("above its first import");
        }
    }

    @Test
    public void refuses_a_pin_of_another_group() {
        assertThatThrownBy(() -> identify("""
                /**
                 * @jenesis.pin plugin.foo/module/foo.bar 1.2.3
                 */
                import module foo.bar;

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

    private SourceInfo identify(String source) throws IOException {
        return identify(source, "linux");
    }

    private SourceInfo identify(String source, String platform) throws IOException {
        return new SourceInfoParser(Platform.of(platform))
                .identify(Files.writeString(folder.resolve("Sample.java"), source));
    }
}
