package build.jenesis.test.maven;

import module java.base;
import build.jenesis.BuildExecutor;
import build.jenesis.BuildExecutorCache;
import build.jenesis.BuildExecutorCallback;
import build.jenesis.BuildStep;
import build.jenesis.BuildStepArgument;
import build.jenesis.BuildStepContext;
import build.jenesis.BuildStepHashFunction;
import build.jenesis.Checksum;
import build.jenesis.ChecksumStatus;
import build.jenesis.DependencyScope;
import build.jenesis.HashDigestFunction;
import module org.junit.jupiter.api;
import module org.junit.jupiter.params;
import build.jenesis.Pinning;
import build.jenesis.Repository;
import build.jenesis.RepositoryItem;
import build.jenesis.Resolver;
import build.jenesis.SequencedProperties;
import build.jenesis.maven.MavenDefaultRepository;
import build.jenesis.maven.MavenDefaultVersionNegotiator;
import build.jenesis.maven.MavenModuleResolver;
import build.jenesis.maven.MavenPomResolver;
import build.jenesis.step.Dependencies;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class MavenModuleResolverTest {

    @TempDir
    private Path mavenRepoFolder;

    @TempDir
    private Path workspace;

    private MavenPomResolver mavenPomResolver;

    @BeforeEach
    public void setUp() {
        mavenPomResolver = new MavenPomResolver(MavenDefaultVersionNegotiator.maven());
    }

    @Test
    public void resolves_from_unpinned_discovery_pom() throws IOException {
        addJarToMavenRepository("org.example", "example-core", "1.2.3");
        Map<String, String> fetched = new LinkedHashMap<>();
        Repository discovery = stubRepository(fetched, Map.of("foo.bar:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.2.3</version>
                </project>"""));

        SequencedMap<String, Resolver.Resolved> resolved = new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", Collections.emptyNavigableSet())),
                Collections.emptyNavigableMap(),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE).artifacts();

        assertThat(resolved).containsOnlyKeys("maven/org.example/example-core/1.2.3", "module/foo.bar/1.2.3");
        assertThat(resolved.get("maven/org.example/example-core/1.2.3").checksum()).isEmpty();
        assertThat(fetched).containsOnlyKeys("foo.bar:pom");
    }

    @Test
    public void rejects_a_jar_that_declares_a_different_module() throws IOException {
        addModuleJarToMavenRepository("org.example", "example-core", "1.2.3", "evil.other", null);
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.2.3</version>
                </project>"""));

        assertThatThrownBy(() -> new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", Collections.emptyNavigableSet())),
                Collections.emptyNavigableMap(),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Expected module foo.bar")
                .hasMessageContaining("evil.other");
    }

    @Test
    public void accepts_a_jar_that_declares_the_requested_module() throws IOException {
        addModuleJarToMavenRepository("org.example", "example-core", "1.2.3", "foo.bar", "1.2.3");
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.2.3</version>
                </project>"""));

        SequencedMap<String, Resolver.Resolved> resolved = new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", Collections.emptyNavigableSet())),
                Collections.emptyNavigableMap(),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE).artifacts();

        assertThat(resolved).containsKey("module/foo.bar/1.2.3");
    }

    @Test
    public void a_module_that_declares_no_version_resolves_without_one() throws IOException {
        addModuleJarToMavenRepository("org.example", "example-core", "0-SNAPSHOT", "foo.bar", null);
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>0-SNAPSHOT</version>
                </project>"""));

        SequencedMap<String, Resolver.Resolved> resolved = new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", Collections.emptyNavigableSet())),
                Collections.emptyNavigableMap(),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE).artifacts();

        assertThat(resolved)
                .as("a module repository serves an unversioned module below its name alone, so a version"
                        + " taken from the POM would not address it")
                .containsOnlyKeys("maven/org.example/example-core/0-SNAPSHOT", "module/foo.bar");
    }

    @Test
    public void pinned_version_forces_versioned_fetch() throws IOException {
        addJarToMavenRepository("org.example", "example-core", "9.9");
        Map<String, String> fetched = new LinkedHashMap<>();
        Repository discovery = stubRepository(fetched, Map.of("foo.bar/9.9:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>9.9</version>
                </project>"""));

        SequencedMap<String, Resolver.Resolved> resolved = new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", Collections.emptyNavigableSet())),
                new LinkedHashMap<>(Map.of("foo.bar", "9.9")),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE).artifacts();

        assertThat(resolved).containsOnlyKeys("maven/org.example/example-core/9.9", "module/foo.bar/9.9");
        assertThat(fetched).containsOnlyKeys("foo.bar/9.9:pom");
    }

    @Test
    public void threads_pinned_checksum_into_resolved_root() throws IOException, NoSuchAlgorithmException {
        String checksum = "SHA-256/" + addJarToMavenRepository("org.example", "example-core", "1.0");
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar/1.0:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.0</version>
                </project>"""));

        SequencedMap<String, Resolver.Resolved> resolved = new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", Collections.emptyNavigableSet())),
                new LinkedHashMap<>(Map.of("foo.bar", "1.0 " + checksum)),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE).artifacts();

        assertThat(resolved).containsOnlyKeys("maven/org.example/example-core/1.0", "module/foo.bar/1.0");
        assertThat(resolved.get("maven/org.example/example-core/1.0").checksum()).isEqualTo(checksum);
    }

    @Test
    public void walks_transitives_via_maven_repository() throws IOException {
        addToMavenRepository("org.transitive", "lib", "2.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.transitive</groupId>
                    <artifactId>lib</artifactId>
                    <version>2.0</version>
                </project>""");
        addJarToMavenRepository("org.example", "example-core", "1.0");
        addJarToMavenRepository("org.transitive", "lib", "2.0");
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.transitive</groupId>
                            <artifactId>lib</artifactId>
                            <version>2.0</version>
                        </dependency>
                    </dependencies>
                </project>"""));

        SequencedMap<String, Resolver.Resolved> resolved = new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", Collections.emptyNavigableSet())),
                Collections.emptyNavigableMap(),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE).artifacts();

        assertThat(resolved).containsOnlyKeys(
                "maven/org.example/example-core/1.0",
                "maven/org.transitive/lib/2.0",
                "module/foo.bar/1.0");
    }

    @Test
    public void does_not_refetch_root_pom_from_maven_repository() throws IOException {
        addJarToMavenRepository("org.example", "example-core", "1.0");
        Map<String, String> fetched = new LinkedHashMap<>();
        Repository discovery = stubRepository(fetched, Map.of("foo.bar:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.0</version>
                </project>"""));

        new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", Collections.emptyNavigableSet())),
                Collections.emptyNavigableMap(),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE);

        assertThat(Files.exists(mavenRepoFolder.resolve("org.example/example-core/1.0/example-core-1.0.pom"))).isFalse();
    }

    @Test
    public void names_the_alias_that_maps_a_module_name_without_an_artifact_behind_it() {
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of());

        assertThatThrownBy(() -> new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", Collections.emptyNavigableSet())),
                Collections.emptyNavigableMap(),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("The module name foo.bar has no artifact behind it")
                .hasMessageContaining("@jenesis.alias foo.bar <groupId>/<artifactId>")
                .hasMessageContaining("<!--jenesis.alias foo.bar <groupId>/<artifactId>-->");
    }

    @Test
    public void names_the_pinned_version_of_a_module_name_without_an_artifact_behind_it() {
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of());

        assertThatThrownBy(() -> new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", Collections.emptyNavigableSet())),
                new LinkedHashMap<>(Map.of("foo.bar", "9.9")),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("The module name foo.bar has no artifact behind it in version 9.9")
                .hasMessageContaining("@jenesis.alias foo.bar <groupId>/<artifactId>");
    }

    @Test
    public void excludes_a_transitive_and_everything_below_it() throws IOException {
        addToMavenRepository("org.deep", "deep", "3.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.deep</groupId>
                    <artifactId>deep</artifactId>
                    <version>3.0</version>
                </project>""");
        addToMavenRepository("org.transitive", "lib", "2.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.transitive</groupId>
                    <artifactId>lib</artifactId>
                    <version>2.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.deep</groupId>
                            <artifactId>deep</artifactId>
                            <version>3.0</version>
                        </dependency>
                    </dependencies>
                </project>""");
        addJarToMavenRepository("org.example", "example-core", "1.0");
        addJarToMavenRepository("org.transitive", "lib", "2.0");
        addJarToMavenRepository("org.deep", "deep", "3.0");
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.transitive</groupId>
                            <artifactId>lib</artifactId>
                            <version>2.0</version>
                        </dependency>
                    </dependencies>
                </project>"""));

        SequencedMap<String, Resolver.Resolved> resolved = new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", new LinkedHashSet<>(List.of("org.transitive/lib")))),
                Collections.emptyNavigableMap(),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE).artifacts();

        assertThat(resolved)
                .as("excluding a dependency drops the subtree it pulled in, not just the dependency")
                .containsOnlyKeys("maven/org.example/example-core/1.0", "module/foo.bar/1.0");
    }

    @Test
    public void excludes_several_transitives_and_keeps_the_rest() throws IOException {
        for (String artifact : List.of("first", "second", "third")) {
            addToMavenRepository("org.transitive", artifact, "2.0", """
                    <project xmlns="http://maven.apache.org/POM/4.0.0">
                        <groupId>org.transitive</groupId>
                        <artifactId>%s</artifactId>
                        <version>2.0</version>
                    </project>""".formatted(artifact));
            addJarToMavenRepository("org.transitive", artifact, "2.0");
        }
        addJarToMavenRepository("org.example", "example-core", "1.0");
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.transitive</groupId>
                            <artifactId>first</artifactId>
                            <version>2.0</version>
                        </dependency>
                        <dependency>
                            <groupId>org.transitive</groupId>
                            <artifactId>second</artifactId>
                            <version>2.0</version>
                        </dependency>
                        <dependency>
                            <groupId>org.transitive</groupId>
                            <artifactId>third</artifactId>
                            <version>2.0</version>
                        </dependency>
                    </dependencies>
                </project>"""));

        SequencedMap<String, Resolver.Resolved> resolved = new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar",
                        new LinkedHashSet<>(List.of("org.transitive/first", "org.transitive/third")))),
                Collections.emptyNavigableMap(),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE).artifacts();

        assertThat(resolved).containsOnlyKeys(
                "maven/org.example/example-core/1.0",
                "maven/org.transitive/second/2.0",
                "module/foo.bar/1.0");
    }

    @Test
    public void rejects_a_malformed_exclusion() throws IOException {
        addJarToMavenRepository("org.example", "example-core", "1.0");
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.0</version>
                </project>"""));

        assertThatThrownBy(() -> new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", new LinkedHashSet<>(List.of("org.transitive")))),
                Collections.emptyNavigableMap(),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Malformed exclusion 'org.transitive' for foo.bar");
    }

    @Test
    public void does_not_hoist_declared_module_dependency_management() throws IOException {
        addToMavenRepository("org.mid", "mid", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.mid</groupId>
                    <artifactId>mid</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.transitive</groupId>
                            <artifactId>lib</artifactId>
                            <version>2.0</version>
                        </dependency>
                    </dependencies>
                </project>""");
        addToMavenRepository("org.transitive", "lib", "2.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.transitive</groupId>
                    <artifactId>lib</artifactId>
                    <version>2.0</version>
                </project>""");
        addJarToMavenRepository("org.example", "example-core", "1.0");
        addJarToMavenRepository("org.mid", "mid", "1.0");
        addJarToMavenRepository("org.transitive", "lib", "2.0");
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.0</version>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>org.transitive</groupId>
                                <artifactId>lib</artifactId>
                                <version>1.0</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                    <dependencies>
                        <dependency>
                            <groupId>org.mid</groupId>
                            <artifactId>mid</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>"""));

        SequencedMap<String, Resolver.Resolved> resolved = new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", Collections.emptyNavigableSet())),
                Collections.emptyNavigableMap(),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE).artifacts();

        assertThat(resolved).containsOnlyKeys(
                "maven/org.example/example-core/1.0",
                "maven/org.mid/mid/1.0",
                "maven/org.transitive/lib/2.0",
                "module/foo.bar/1.0");
    }

    @Test
    public void ignores_a_module_pin_for_a_module_that_is_not_required() throws IOException {
        addToMavenRepository("org.mid", "mid", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.mid</groupId>
                    <artifactId>mid</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.transitive</groupId>
                            <artifactId>lib</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>""");
        addToMavenRepository("org.transitive", "lib", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.transitive</groupId>
                    <artifactId>lib</artifactId>
                    <version>1.0</version>
                </project>""");
        addJarToMavenRepository("org.example", "example-core", "1.0");
        addJarToMavenRepository("org.mid", "mid", "1.0");
        addJarToMavenRepository("org.transitive", "lib", "1.0");
        Map<String, String> fetched = new LinkedHashMap<>();
        Repository discovery = stubRepository(fetched, Map.of("foo.bar:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.mid</groupId>
                            <artifactId>mid</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>"""));

        SequencedMap<String, Resolver.Resolved> resolved = resolve(discovery, Map.of("lib.module", "2.0"));

        assertThat(resolved)
                .as("a module reached only through a POM takes the version that POM names,"
                        + " and a coordinate pin is what overrides it")
                .containsOnlyKeys(
                        "maven/org.example/example-core/1.0",
                        "maven/org.mid/mid/1.0",
                        "maven/org.transitive/lib/1.0",
                        "module/foo.bar/1.0");
        assertThat(fetched).containsOnlyKeys("foo.bar:pom");
    }

    @Test
    public void coordinate_pin_manages_the_transitive_version() throws IOException {
        addToMavenRepository("org.example", "example-core", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.transitive</groupId>
                            <artifactId>lib</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>""");
        addToMavenRepository("org.transitive", "lib", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.transitive</groupId>
                    <artifactId>lib</artifactId>
                    <version>1.0</version>
                </project>""");
        addToMavenRepository("org.transitive", "lib", "2.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.transitive</groupId>
                    <artifactId>lib</artifactId>
                    <version>2.0</version>
                </project>""");
        addJarToMavenRepository("org.example", "example-core", "1.0");
        addJarToMavenRepository("org.transitive", "lib", "1.0");
        String checksum = "SHA-256/" + addJarToMavenRepository("org.transitive", "lib", "2.0");
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.transitive</groupId>
                            <artifactId>lib</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>"""));

        SequencedMap<String, Resolver.Resolved> resolved = resolve(
                discovery, Map.of("org.transitive/lib", "2.0 " + checksum));

        assertThat(resolved).containsOnlyKeys(
                "maven/org.example/example-core/1.0",
                "maven/org.transitive/lib/2.0",
                "module/foo.bar/1.0");
        assertThat(resolved.get("maven/org.transitive/lib/2.0").checksum()).isEqualTo(checksum);
    }

    @Test
    public void coordinate_pin_outranks_nearest_wins_selection() throws IOException {
        addToMavenRepository("org.mid", "mid", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.mid</groupId>
                    <artifactId>mid</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.transitive</groupId>
                            <artifactId>lib</artifactId>
                            <version>3.0</version>
                        </dependency>
                    </dependencies>
                </project>""");
        for (String version : List.of("1.0", "2.0", "3.0")) {
            addToMavenRepository("org.transitive", "lib", version, """
                    <project xmlns="http://maven.apache.org/POM/4.0.0">
                        <groupId>org.transitive</groupId>
                        <artifactId>lib</artifactId>
                        <version>%s</version>
                    </project>""".formatted(version));
            addJarToMavenRepository("org.transitive", "lib", version);
        }
        addJarToMavenRepository("org.example", "example-core", "1.0");
        addJarToMavenRepository("org.mid", "mid", "1.0");
        String discoveryPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.transitive</groupId>
                            <artifactId>lib</artifactId>
                            <version>1.0</version>
                        </dependency>
                        <dependency>
                            <groupId>org.mid</groupId>
                            <artifactId>mid</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>""";

        assertThat(resolve(stubRepository(new LinkedHashMap<>(), Map.of("foo.bar:pom", discoveryPom)), Map.of()))
                .containsKey("maven/org.transitive/lib/1.0");
        assertThat(resolve(stubRepository(new LinkedHashMap<>(), Map.of("foo.bar:pom", discoveryPom)),
                Map.of("org.transitive/lib", "2.0")))
                .containsKey("maven/org.transitive/lib/2.0");
    }

    @Test
    public void coordinate_pin_is_inert_outside_the_closure() throws IOException {
        addJarToMavenRepository("org.example", "example-core", "1.0");
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.0</version>
                </project>"""));

        SequencedMap<String, Resolver.Resolved> resolved = resolve(
                discovery, Map.of("org.absent/absent", "9.9 SHA-256/cafebabe"));

        assertThat(resolved).containsOnlyKeys("maven/org.example/example-core/1.0", "module/foo.bar/1.0");
    }

    @Test
    public void coordinate_pin_manages_a_declared_module_without_a_module_pin() throws IOException {
        addToMavenRepository("org.example", "example-core", "2.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>2.0</version>
                </project>""");
        addJarToMavenRepository("org.example", "example-core", "1.0");
        String checksum = "SHA-256/" + addJarToMavenRepository("org.example", "example-core", "2.0");
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.0</version>
                </project>"""));

        SequencedMap<String, Resolver.Resolved> resolved = resolve(
                discovery, Map.of("org.example/example-core", "2.0 " + checksum));

        assertThat(resolved).containsOnlyKeys("maven/org.example/example-core/2.0", "module/foo.bar/2.0");
        assertThat(resolved.get("maven/org.example/example-core/2.0").checksum()).isEqualTo(checksum);
    }

    @Test
    public void declared_module_pin_and_coordinate_pin_must_not_disagree() throws IOException {
        addJarToMavenRepository("org.example", "example-core", "1.0");
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar/1.0:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.0</version>
                </project>"""));

        SequencedMap<String, String> pins = new LinkedHashMap<>();
        pins.put("foo.bar", "1.0");
        pins.put("org.example/example-core", "2.0 SHA-256/cafebabe");

        assertThatThrownBy(() -> resolve(discovery, pins))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Pinned version 2.0 for org.example:example-core")
                .hasMessageContaining("conflicts with pinned version 1.0")
                .hasMessageContaining("run the pin selector with -Djenesis.dependency.pin=ignore");
    }

    static List<Arguments> pinningModes() {
        return List.of(
                Arguments.of(null, "2.0", true),
                Arguments.of(Pinning.STRICT, "2.0", true),
                Arguments.of(Pinning.VERSIONS, "2.0", false),
                Arguments.of(Pinning.IGNORE, "1.0", false));
    }

    @ParameterizedTest
    @MethodSource("pinningModes")
    public void coordinate_pin_follows_the_pinning_mode(Pinning pinning,
                                                        String version,
                                                        boolean checksummed) throws IOException {
        Map<String, String> libPoms = new LinkedHashMap<>();
        for (String pinned : List.of("1.0", "2.0")) {
            libPoms.put(pinned, """
                    <project xmlns="http://maven.apache.org/POM/4.0.0">
                        <groupId>org.transitive</groupId>
                        <artifactId>lib</artifactId>
                        <version>%s</version>
                    </project>""".formatted(pinned));
            addToMavenRepository("org.transitive", "lib", pinned, libPoms.get(pinned));
        }
        String core = "SHA-256/" + addJarToMavenRepository("org.example", "example-core", "1.0");
        Map<String, String> libs = new LinkedHashMap<>();
        libs.put("1.0", "SHA-256/" + addJarToMavenRepository("org.transitive", "lib", "1.0"));
        libs.put("2.0", "SHA-256/" + addJarToMavenRepository("org.transitive", "lib", "2.0"));
        String corePom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.transitive</groupId>
                            <artifactId>lib</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>""";
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar:pom", corePom));
        Path folder = Files.createDirectory(workspace.resolve("dependencies"));
        Path build = Files.createDirectory(workspace.resolve("build"));
        SequencedProperties requires = new SequencedProperties();
        requires.setProperty("main/compile/module/foo.bar", "");
        requires.store(folder.resolve(BuildStep.REQUIRES));
        SequencedProperties versions = new SequencedProperties();
        versions.setProperty("main/maven/org.example/example-core", "1.0 " + core);
        versions.setProperty("main/maven/org.transitive/lib", "2.0 " + libs.get("2.0"));
        versions.setProperty("main/maven/org.example/example-core/pom/1.0", "1.0 SHA-256/" + sha256(corePom));
        libPoms.forEach((pinned, pom) -> versions.setProperty("main/maven/org.transitive/lib/pom/" + pinned,
                pinned + " SHA-256/" + sha256(pom)));
        versions.store(folder.resolve(BuildStep.VERSIONS));

        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addSource("dependencies", folder);
        executor.addModule("resolved", new Dependencies(
                Map.of("module", discovery,
                        "maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                Map.of("module", new MavenModuleResolver("maven", mavenPomResolver, discovery)))
                .pinning(pinning), "dependencies");
        Path next = executor.execute().get("resolved");

        SequencedProperties index = SequencedProperties.ofFiles(next.resolve(BuildStep.DEPENDENCIES));
        assertThat(index.stringPropertyNames())
                .contains("main/compile/maven/org.transitive/lib/" + version)
                .doesNotContain("main/compile/maven/org.transitive/lib/" + (version.equals("1.0") ? "2.0" : "1.0"));
        String entry = index.getProperty("main/compile/maven/org.transitive/lib/" + version);
        if (checksummed) {
            assertThat(entry).endsWith(" " + libs.get(version));
        } else {
            assertThat(entry).doesNotContain(" ");
        }
    }

    @Test
    public void bom_floats_to_discovery_pom_version() throws IOException {
        Path properties = Files.writeString(mavenRepoFolder.resolve("acme.platform-2.0.properties"), "bar = 2.0\n");
        Map<String, String> fetched = new LinkedHashMap<>();
        Repository repository = (_, coordinate, _) -> {
            fetched.put(coordinate, "");
            return switch (coordinate) {
                case "acme.platform:pom" -> Optional.of((RepositoryItem) () -> new ByteArrayInputStream("""
                        <project xmlns="http://maven.apache.org/POM/4.0.0">
                            <groupId>org.example</groupId>
                            <artifactId>example-platform</artifactId>
                            <version>2.0</version>
                        </project>""".getBytes(StandardCharsets.UTF_8)));
                case "acme.platform/2.0:properties" -> Optional.of(RepositoryItem.ofFile(properties));
                default -> Optional.empty();
            };
        };
        Resolver.Bom bom = new MavenModuleResolver("maven", mavenPomResolver, null).bom(
                Runnable::run,
                "module",
                Map.of("module", repository),
                "acme.platform",
                "1.0",
                null,
                true);
        assertThat(bom.verifiable()).isTrue();
        assertThat(bom.version()).isEqualTo("2.0");
        assertThat(bom.entries()).containsExactly(Map.entry("module/bar", "2.0"));
        assertThat(fetched).containsOnlyKeys("acme.platform:pom", "acme.platform/2.0:properties");
    }

    @Test
    public void bom_without_discovery_pom_keeps_declared_version() throws IOException {
        Path properties = Files.writeString(mavenRepoFolder.resolve("acme.platform-1.0.properties"), "bar = 1.0\n");
        Repository repository = (_, coordinate, _) -> switch (coordinate) {
            case "acme.platform/1.0:properties" -> Optional.of(RepositoryItem.ofFile(properties));
            default -> Optional.empty();
        };
        Resolver.Bom bom = new MavenModuleResolver("maven", mavenPomResolver, null).bom(
                Runnable::run,
                "module",
                Map.of("module", repository),
                "acme.platform",
                "1.0",
                null,
                true);
        assertThat(bom.version()).isEqualTo("1.0");
        assertThat(bom.entries()).containsExactly(Map.entry("module/bar", "1.0"));
    }

    private SequencedMap<String, Resolver.Resolved> resolve(Repository discovery,
                                                            Map<String, String> pins) throws IOException {
        return new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", Collections.emptyNavigableSet())),
                new LinkedHashMap<>(pins),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE).artifacts();
    }

    @Test
    public void a_classifier_pin_resolves_the_jar_of_that_classifier_in_place_of_the_artifact_s_own() throws IOException {
        addJarToMavenRepository("org.example", "example-core", "1.2.3");
        byte[] variant = "linux".getBytes(StandardCharsets.UTF_8);
        Files.write(mavenRepoFolder.resolve("org/example/example-core/1.2.3/example-core-1.2.3-linux.jar"), variant);
        String checksum;
        try {
            checksum = "SHA-256/" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(variant));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar/1.2.3:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.2.3</version>
                </project>"""));

        SequencedMap<String, Resolver.Resolved> resolved = new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", Collections.emptyNavigableSet())),
                new LinkedHashMap<>(Map.of("foo.bar", ":linux:1.2.3 " + checksum)),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE).artifacts();

        assertThat(resolved)
                .as("the classified jar replaces the artifact's own, which is not resolved beside it")
                .containsOnlyKeys("maven/org.example/example-core/jar/linux/1.2.3", "module/foo.bar/1.2.3");
        assertThat(resolved.get("maven/org.example/example-core/jar/linux/1.2.3").file()).hasBinaryContent(variant);
        assertThat(resolved.get("maven/org.example/example-core/jar/linux/1.2.3").checksum())
                .as("the checksum of a classifier pin describes the classified jar")
                .isEqualTo(checksum);
    }

    @Test
    public void a_classifier_pin_refuses_a_classified_jar_whose_checksum_differs() throws IOException {
        addJarToMavenRepository("org.example", "example-core", "1.2.3");
        Files.writeString(mavenRepoFolder.resolve("org/example/example-core/1.2.3/example-core-1.2.3-linux.jar"), "linux");
        Repository discovery = stubRepository(new LinkedHashMap<>(), Map.of("foo.bar/1.2.3:pom", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <groupId>org.example</groupId>
                    <artifactId>example-core</artifactId>
                    <version>1.2.3</version>
                </project>"""));

        assertThatThrownBy(() -> new MavenModuleResolver("maven", mavenPomResolver, discovery).dependencies(
                Runnable::run,
                "module",
                Map.of("maven", new MavenDefaultRepository(mavenRepoFolder.toUri(), mavenRepoFolder, Map.of(), null)),
                new LinkedHashMap<>(Map.of("foo.bar", Collections.emptyNavigableSet())),
                new LinkedHashMap<>(Map.of("foo.bar", ":linux:1.2.3 SHA-256/0000")),
                Collections.emptyNavigableMap(),
                Map.of(),
                DependencyScope.COMPILE))
                .hasStackTraceContaining("example-core/jar/linux/1.2.3");
    }

    private static Repository stubRepository(Map<String, String> fetched, Map<String, String> bodies) {
        return (_, coordinate, _) -> {
            fetched.put(coordinate, "");
            String body = bodies.get(coordinate);
            if (body == null) {
                return Optional.empty();
            }
            return Optional.of((RepositoryItem) () -> new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
        };
    }

    private void addToMavenRepository(String groupId, String artifactId, String version, String pom) throws IOException {
        Files.writeString(Files
                .createDirectories(mavenRepoFolder.resolve(groupId.replace('.', '/') + "/" + artifactId + "/" + version))
                .resolve(artifactId + "-" + version + ".pom"), pom);
    }

    private void addModuleJarToMavenRepository(String groupId,
                                               String artifactId,
                                               String version,
                                               String module,
                                               String moduleVersion) throws IOException {
        Path jar = Files.createDirectories(mavenRepoFolder.resolve(groupId.replace('.', '/') + "/" + artifactId + "/" + version))
                .resolve(artifactId + "-" + version + ".jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("module-info.class"));
            out.write(ClassFile.of().buildModule(ModuleAttribute.of(
                    ModuleDesc.of(module),
                    builder -> {
                        if (moduleVersion != null) {
                            builder.moduleVersion(moduleVersion);
                        }
                        builder.requires(ModuleRequireInfo.of(ModuleDesc.of("java.base"), 0, null));
                    })));
            out.closeEntry();
        }
    }

    private String addJarToMavenRepository(String groupId, String artifactId, String version) throws IOException {
        String content = groupId + ":" + artifactId + ":" + version;
        Files.writeString(Files
                .createDirectories(mavenRepoFolder.resolve(groupId.replace('.', '/') + "/" + artifactId + "/" + version))
                .resolve(artifactId + "-" + version + ".jar"), content);
        return sha256(content);
    }

    private static String sha256(String content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
