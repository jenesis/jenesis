package build.jenesis.test.step;

import module java.base;
import module org.junit.jupiter.api;
import build.jenesis.BuildExecutor;
import build.jenesis.BuildExecutorCache;
import build.jenesis.BuildExecutorCallback;
import build.jenesis.BuildStep;
import build.jenesis.BuildStepHashFunction;
import build.jenesis.DependencyScope;
import build.jenesis.Environment;
import build.jenesis.HashDigestFunction;
import build.jenesis.Make;
import build.jenesis.Pinning;
import build.jenesis.Repository;
import build.jenesis.RepositoryItem;
import build.jenesis.Resolver;
import build.jenesis.SequencedProperties;
import build.jenesis.step.Dependencies;
import build.jenesis.step.Updates;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class DependenciesUpdateTest {

    private static final Map<String, List<String>> GRAPH = Map.of(
            "g/web/1.0", List.of("g/core/1.0", "g/old/1.0"),
            "g/web/2.0", List.of("g/core/2.0", "g/log/2.0"),
            "g/log/1.0", List.of("g/format/1.0"),
            "g/log/2.0", List.of("g/format/2.0"));
    private static final SequencedMap<String, String> PINS = new TreeMap<>(Map.of(
            "main/maven/g/web", "1.0",
            "main/maven/g/core", "1.0",
            "main/maven/g/old", "1.0",
            "main/maven/g/log", "1.0",
            "main/maven/g/format", "1.0",
            "main/maven/g/lang", "1.0"));

    @TempDir
    private Path root;
    private Path dependencies;

    @BeforeEach
    public void setUp() throws IOException {
        dependencies = Files.createDirectory(root.resolve("dependencies"));
    }

    @Test
    public void updates_a_dependency_with_what_it_brings_in_and_keeps_every_other_pin() throws IOException {
        assertThat(resolved(PINS, "g/web", "g/web", "g/lang"))
                .containsExactlyInAnyOrder("g/web/2.0", "g/core/2.0", "g/log/2.0", "g/format/2.0", "g/lang/1.0");
    }

    @Test
    public void keeps_the_pin_of_what_the_dependency_does_not_bring_in() throws IOException {
        assertThat(resolved(PINS, "g/core", "g/web", "g/lang"))
                .containsExactlyInAnyOrder("g/web/1.0", "g/core/1.0", "g/old/1.0", "g/lang/1.0");
        assertThat(resolved(PINS, "g/core@2.0", "g/web", "g/lang"))
                .as("a version asked for holds over the one the dependency above it names")
                .containsExactlyInAnyOrder("g/web/1.0", "g/core/2.0", "g/old/1.0", "g/lang/1.0");
    }

    @Test
    public void updates_several_dependencies_at_once() throws IOException {
        assertThat(resolved(PINS, "g/web@2.0, g/lang@1.5", "g/web", "g/lang"))
                .containsExactlyInAnyOrder("g/web/2.0", "g/core/2.0", "g/log/2.0", "g/format/2.0", "g/lang/1.5");
    }

    @Test
    public void keeps_the_version_of_a_dependency_the_project_requires_itself() throws IOException {
        assertThat(resolved(PINS, "g/web", "g/web", "g/log"))
                .as("log is brought in by web but required by the project, which did not name it, and so is what log brings in")
                .containsExactlyInAnyOrder("g/web/2.0", "g/core/2.0", "g/log/1.0", "g/format/1.0");
    }

    @Test
    public void names_a_dependency_by_its_module() throws IOException {
        assertThat(resolved(PINS, "lang", "g/web", "g/lang"))
                .contains("g/web/1.0", "g/lang/2.0");
    }

    @Test
    public void takes_the_version_a_declaration_states_over_its_pin() throws IOException {
        assertThatThrownBy(() -> resolved(PINS, "", "g/web/2.0", "g/lang"))
                .hasStackTraceContaining("g/web/2.0 conflicts with its pin 1.0");
        assertThat(resolved(PINS, "g/web", "g/web/2.0", "g/lang"))
                .containsExactlyInAnyOrder("g/web/2.0", "g/core/2.0", "g/log/2.0", "g/format/2.0", "g/lang/1.0");
    }

    @Test
    public void refuses_a_version_other_than_the_one_a_declaration_states() {
        assertThatThrownBy(() -> resolved(PINS, "g/web@2.0", "g/web/1.0"))
                .hasStackTraceContaining("jenesis.pin.update asks for g/web at 2.0")
                .hasStackTraceContaining("says 1.0")
                .hasStackTraceContaining("change the version there and name g/web without one");
    }

    @Test
    public void takes_the_version_the_project_manages_for_what_a_dependency_brings_in() throws IOException {
        SequencedProperties governed = new SequencedProperties();
        governed.setProperty("main/maven/g/core", "1.5");
        governed.store(dependencies.resolve(BuildStep.GOVERNED));

        assertThat(resolved(PINS, "g/web", "g/web", "g/lang"))
                .containsExactlyInAnyOrder("g/web/2.0", "g/core/1.5", "g/log/2.0", "g/format/2.0", "g/lang/1.0");
    }

    @Test
    public void keeps_the_classifier_of_an_updated_pin() throws IOException {
        SequencedMap<String, String> pins = new TreeMap<>(PINS);
        pins.put("main/maven/g/core", ":linux:1.0");

        assertThat(resolved(pins, "g/web", "g/web")).contains("g/core/linux/2.0");
        assertThat(resolved(pins, "g/core@3.0", "g/web")).contains("g/core/linux/3.0");
    }

    @Test
    public void resolves_an_updated_dependency_under_strict_pinning() throws IOException {
        assertThatThrownBy(() -> resolved(PINS, "", "g/web")).as("no pin records a checksum").hasStackTraceContaining("strict");
        assertThat(resolved(PINS, "g/web", "g/web")).contains("g/web/2.0");
    }

    @Test
    public void records_what_was_named_and_what_changed() throws IOException {
        resolved(PINS, "g/web,g/old", "g/web", "g/lang");
        SequencedProperties updated = SequencedProperties.ofFiles(root.resolve("result", Dependencies.UPDATED));

        assertThat(updated.stringPropertyNames()).containsExactlyInAnyOrder(
                "named/main/maven/g/web",
                "changed/main/g/web",
                "changed/main/g/core",
                "changed/main/g/log",
                "changed/main/g/format");
        assertThat(updated.getProperty("changed/main/g/web")).isEqualTo("1.0 2.0");
    }

    @Test
    public void refuses_two_versions_of_one_dependency() {
        assertThatThrownBy(() -> updates("g/web@2.0,g/web@3.0"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("names g/web twice, at 2.0 and at 3.0");
        assertThatThrownBy(() -> resolved(PINS, "lang@1.5,g/lang@2.0", "g/lang"))
                .hasStackTraceContaining("asks for g/lang at 1.5 and 2.0");
    }

    @Test
    public void refuses_what_names_no_dependency() {
        for (String entry : List.of("g/web@", "@1.0", "g/", "/web", "g/web:1.0", "g/web@1.0 g/lang")) {
            assertThatThrownBy(() -> updates(entry))
                    .as(entry)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Malformed jenesis.pin.update entry '" + entry + "'");
        }
    }

    @Test
    public void refuses_an_update_a_file_of_the_project_asks_for() throws IOException {
        Files.writeString(root.resolve("jenesis.properties"), "jenesis.pin.update=g/web\n");

        assertThatThrownBy(() -> Updates.ofEnvironment(new Environment(Make.settings(root).keys())))
                .hasMessageContaining("jenesis.pin.update");
    }

    @Test
    public void a_test_runner_follows_the_framework_it_was_pinned_with() throws IOException {
        Path upstream = Files.createDirectory(root.resolve("upstream"));
        SequencedProperties updated = new SequencedProperties();
        updated.setProperty("changed/main/g/engine", "1.0 2.0");
        updated.store(upstream.resolve(Dependencies.UPDATED));
        SequencedMap<String, String> runners = new LinkedHashMap<>(Map.of("maven/g/console", "2.0"));

        assertThat(updates("g/engine").runners("main",
                runners,
                new LinkedHashMap<>(Map.of("main/maven/g/console", "1.0 SHA-256/aaaa")),
                List.of(upstream)).getProperty("main/maven/g/console")).isEqualTo("2.0");
        assertThat(updates("g/engine").runners("main",
                runners,
                new LinkedHashMap<>(Map.of("main/maven/g/console", "1.1")),
                List.of(upstream)).stringPropertyNames())
                .as("a runner pinned apart from its framework was pinned on purpose")
                .isEmpty();
    }

    private static Updates updates(String update) {
        return Updates.ofEnvironment(new Environment(Map.of("pin.update", update)));
    }

    private SequencedSet<String> resolved(SequencedMap<String, String> pins,
                                          String update,
                                          String... required) throws IOException {
        SequencedProperties requires = new SequencedProperties(), versions = new SequencedProperties();
        for (String coordinate : required) {
            requires.setProperty("main/runtime/maven/" + coordinate, "");
        }
        requires.store(dependencies.resolve(BuildStep.REQUIRES));
        pins.forEach(versions::setProperty);
        versions.store(dependencies.resolve(BuildStep.VERSIONS));
        BuildExecutor executor = BuildExecutor.of(Files.createTempDirectory(root, "build"),
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addSource("dependencies", dependencies);
        Repository repository = (_, _, _) -> Optional.of(RepositoryItem.ofFile(root.resolve("jar")));
        executor.addModule("resolved",
                new Dependencies(Map.of("maven", repository), Map.of("maven", new Graph(root.resolve("jars").toString())))
                        .pinning(Pinning.STRICT)
                        .updates(updates(update)),
                "dependencies");
        Path next = executor.execute().get("resolved");
        Path updated = next.resolve(Dependencies.UPDATED);
        if (Files.exists(updated)) {
            Files.copy(updated,
                    Files.createDirectories(root.resolve("result")).resolve(Dependencies.UPDATED),
                    StandardCopyOption.REPLACE_EXISTING);
        }
        SequencedSet<String> resolved = new TreeSet<>();
        SequencedProperties.ofFiles(next.resolve(BuildStep.DEPENDENCIES)).stringPropertyNames().forEach(key ->
                resolved.add(key.substring("main/runtime/maven/".length())));
        return resolved;
    }

    private record Graph(String jars) implements Resolver {

        @Override
        public Resolution dependencies(Executor executor,
                                       String prefix,
                                       Map<String, Repository> repositories,
                                       SequencedMap<String, SequencedSet<String>> coordinates,
                                       SequencedMap<String, String> versions,
                                       SequencedMap<String, SequencedSet<String>> managedExclusions,
                                       Map<String, Set<DependencyScope>> scopes,
                                       DependencyScope scope) throws IOException {
            SequencedMap<String, Resolved> artifacts = new LinkedHashMap<>();
            SequencedMap<String, Vertex> vertices = new LinkedHashMap<>();
            List<Edge> edges = new ArrayList<>();
            Queue<Map.Entry<String, String>> queue = new ArrayDeque<>();
            coordinates.sequencedKeySet().forEach(coordinate -> queue.add(Map.entry("", coordinate)));
            while (!queue.isEmpty()) {
                Map.Entry<String, String> next = queue.remove();
                String[] segments = next.getValue().split("/");
                String name = segments[0] + "/" + segments[1], stated = segments.length > 2 ? segments[2] : null;
                String pin = versions.getOrDefault(name, "").split(" ")[0], classifier = "";
                if (pin.startsWith(":")) {
                    int divider = pin.indexOf(':', 1);
                    classifier = "/" + pin.substring(1, divider < 0 ? pin.length() : divider);
                    pin = divider < 0 ? "" : pin.substring(divider + 1);
                }
                if (next.getKey().isEmpty() && stated != null && !pin.isEmpty() && !pin.equals(stated)) {
                    throw new IllegalStateException(next.getValue() + " conflicts with its pin " + pin);
                }
                String version = pin.isEmpty() ? stated == null ? "2.0" : stated : pin;
                boolean followed = !vertices.containsKey("maven/" + name);
                edges.add(new Edge(next.getKey().isEmpty() ? null : next.getKey(),
                        "maven/" + name + "/" + (stated == null ? version : stated),
                        version,
                        "runtime",
                        followed));
                if (followed) {
                    vertices.put("maven/" + name, new Vertex(version, segments[1], false, false, List.of()));
                    Path jar = Path.of(jars, segments[1] + "-" + version + ".jar");
                    Files.createDirectories(jar.getParent());
                    artifacts.put("maven/" + name + classifier + "/" + version,
                            new Resolved(Files.writeString(jar, name), "", false));
                    GRAPH.getOrDefault(name + "/" + version, List.of()).forEach(child ->
                            queue.add(Map.entry("maven/" + name + "/" + version, child)));
                }
            }
            return new Resolution(artifacts, edges, vertices, Collections.emptyNavigableMap());
        }
    }
}
