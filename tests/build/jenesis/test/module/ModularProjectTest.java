package build.jenesis.test.module;

import module java.base;
import module org.junit.jupiter.api;
import build.jenesis.BuildExecutor;
import build.jenesis.BuildExecutorCache;
import build.jenesis.BuildExecutorCallback;
import build.jenesis.BuildStep;
import build.jenesis.BuildStepHashFunction;
import build.jenesis.Environment;
import build.jenesis.HashDigestFunction;
import build.jenesis.PathPlacement;
import build.jenesis.Platform;
import build.jenesis.SequencedProperties;
import build.jenesis.module.ModularJarResolver;
import build.jenesis.module.ModularProject;
import build.jenesis.project.AssemblyDescriptor;
import build.jenesis.project.AssemblyRequirement;
import build.jenesis.project.JavaToolchainModule;
import build.jenesis.project.MultiProjectModule;
import build.jenesis.step.Bind;
import build.jenesis.step.Versions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

public class ModularProjectTest {

    @TempDir
    private Path project, build;

    @Test
    public void at_tests_with_argument_not_in_requires_fails_validation() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.test other.module
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        assertThatThrownBy(() -> executor.execute(Runnable::run).toCompletableFuture().join())
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("Test module 'foo' declares @jenesis.test other.module but does not"
                        + " 'requires other.module;' (declared requires: [bar])");
    }

    @Test
    public void can_resolve_module() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        assertThat(results).containsKeys("module/module-/sources",
                "module/module-/manifests",
                "module/module-/coordinates");
        assertThat(results.get("module/module-/sources").resolve(BuildStep.SOURCES + "module-info.java")).exists();
        Path module = results.get("module/module-/manifests");
        assertThat(module.resolve(BuildStep.IDENTITY)).doesNotExist();
        Path coordinatesFolder = results.get("module/module-/coordinates");
        SequencedProperties coordinates = SequencedProperties.ofFiles(coordinatesFolder.resolve(BuildStep.IDENTITY));
        assertThat(coordinates).containsOnlyKeys("module/foo");
        assertThat(coordinates.getProperty("module/foo")).isEmpty();
        Path moduleRequires = module.resolve(BuildStep.REQUIRES);
        assertThat(moduleRequires).exists();
        SequencedProperties dependencies = SequencedProperties.ofFiles(moduleRequires);
        assertThat(dependencies).containsOnlyKeys("main/compile/module/bar", "main/runtime/module/bar");
        assertThat(dependencies.getProperty("main/compile/module/bar")).isEmpty();
        assertThat(dependencies.getProperty("main/runtime/module/bar")).isEmpty();
        assertThat(module.resolve(BuildStep.VERSIONS)).doesNotExist();
    }

    @Test
    public void resolves_root_module_despite_skip_marker() throws IOException {
        Files.createFile(project.resolve(BuildExecutor.SKIP_MARKER));
        Files.writeString(project.resolve("module-info.java"), """
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        assertThat(results).containsKey("module/module-/sources");
    }

    @Test
    public void emits_versions_properties_from_javadoc_pins() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.pin bar 1.2.3
                 * @jenesis.pin transitive.pin 9.9.9
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        Path module = results.get("module/module-/manifests");
        Path versionsFile = module.resolve(BuildStep.VERSIONS);
        assertThat(versionsFile).exists();
        SequencedProperties versions = SequencedProperties.ofFiles(versionsFile);
        assertThat(versions).containsOnly(
                Map.entry("main/module/bar", "1.2.3"),
                Map.entry("main/module/transitive.pin", "9.9.9"));
    }

    @Test
    public void emits_agent_requires_and_attachments_from_javadoc_declarations() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.attach org.mockito/mockito-core
                 * @jenesis.attach io.opentelemetry.javaagent/opentelemetry-javaagent otel.option=value
                 * @jenesis.pin org.mockito/mockito-core 5.11.0 SHA-256/cafebabe
                 * @jenesis.attach some.agent.module plain
                 * @jenesis.attach bar
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        Path module = results.get("module/module-/manifests");
        SequencedProperties requires = SequencedProperties.ofFiles(module.resolve(BuildStep.REQUIRES));
        assertThat(requires).containsOnlyKeys("main/compile/module/bar",
                "main/runtime/module/bar",
                "main/agent/maven/org.mockito/mockito-core/5.11.0",
                "main/agent/maven/io.opentelemetry.javaagent/opentelemetry-javaagent/RELEASE",
                "main/agent/module/some.agent.module");
        assertThat(requires.getProperty("main/agent/maven/org.mockito/mockito-core/5.11.0")).isEmpty();
        Path attachmentsFile = module.resolve(BuildStep.ATTACHMENTS);
        assertThat(attachmentsFile).exists();
        assertThat(SequencedProperties.ofFiles(attachmentsFile)).containsOnly(
                Map.entry("main/agent/maven/org.mockito/mockito-core", ""),
                Map.entry("main/agent/maven/io.opentelemetry.javaagent/opentelemetry-javaagent", "otel.option=value"),
                Map.entry("main/agent/module/some.agent.module", "plain"),
                Map.entry("main/agent/module/bar", ""));
    }

    @Test
    public void omits_attachments_properties_without_declarations() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        assertThat(results.get("module/module-/manifests").resolve(BuildStep.ATTACHMENTS)).doesNotExist();
    }

    @Test
    public void an_unversioned_plugin_takes_its_newest_release_until_it_is_pinned() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.plugin javac maven/com.google.errorprone/error_prone_core
                 * @jenesis.plugin processor
                 */
                module foo {
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        assertThat(SequencedProperties.ofFiles(results.get("module/module-/manifests").resolve(BuildStep.REQUIRES)))
                .as("a Maven coordinate without a version floats as a tool the build resolves itself does,"
                        + " and a module is resolved by its name as ever")
                .containsOnlyKeys("javac/plugin/maven/com.google.errorprone/error_prone_core/RELEASE",
                        "plugin/plugin/module/processor");
    }

    @Test
    public void grants_native_access_to_what_it_names_and_records_every_name_in_its_manifest()
            throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.native foo
                 * @jenesis.native bar org.example/jni
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        Path module = results.get("module/module-/manifests");
        assertThat(SequencedProperties.ofFiles(module.resolve(BuildStep.NATIVES))).containsOnlyKeys(
                "main/native/module/bar",
                "main/native/maven/org.example/jni");
        assertThat(SequencedProperties.ofFiles(module.resolve(BuildStep.MODULE)).getProperty("native"))
                .isEqualTo("true");
        assertThat(SequencedProperties.ofFiles(module.resolve(BuildStep.REQUIRES)))
                .as("a grant names what the module already runs with, it never adds a dependency")
                .containsOnlyKeys("main/compile/module/bar", "main/runtime/module/bar");
        Manifest manifest = new Manifest();
        try (InputStream input = Files.newInputStream(module.resolve("manifest.mf"))) {
            manifest.read(input);
        }
        assertThat(manifest.getMainAttributes().getValue(PathPlacement.NATIVE_ACCESS))
                .as("a module that runs this one learns what to redeclare, but is granted nothing by it")
                .isEqualTo("foo,bar,org.example/jni");
    }

    @Test
    public void grants_no_native_access_without_declarations() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                module foo {
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        Path module = results.get("module/module-/manifests");
        assertThat(module.resolve(BuildStep.NATIVES)).doesNotExist();
        assertThat(module.resolve("manifest.mf")).doesNotExist();
        assertThat(SequencedProperties.ofFiles(module.resolve(BuildStep.MODULE)).getProperty("native")).isNull();
    }

    @Test
    public void emits_aliases_properties_from_javadoc_declarations() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.alias toolkit.lib org.example/plain-lib
                 * @jenesis.pin org.example/plain-lib 1.0 SHA-256/cafebabe
                 */
                module foo {
                  requires toolkit.lib;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        Path module = results.get("module/module-/manifests");
        Path aliasesFile = module.resolve(BuildStep.ALIASES);
        assertThat(aliasesFile).exists();
        assertThat(SequencedProperties.ofFiles(aliasesFile)).containsOnly(
                Map.entry("main/module/toolkit.lib", "maven/org.example/plain-lib"));
        assertThat(SequencedProperties.ofFiles(module.resolve(BuildStep.VERSIONS)))
                .as("the alias states no version, so the pin is the only place one can come from")
                .containsOnly(Map.entry("main/maven/org.example/plain-lib", "1.0 SHA-256/cafebabe"));
        assertThat(SequencedProperties.ofFiles(module.resolve(BuildStep.REQUIRES)))
                .as("requiring the alias requires the pinned version of the coordinate it names")
                .containsOnly(Map.entry("main/compile/maven/org.example/plain-lib/1.0", ""),
                        Map.entry("main/runtime/maven/org.example/plain-lib/1.0", ""));
        Manifest manifest = new Manifest();
        try (InputStream input = Files.newInputStream(module.resolve("manifest.mf"))) {
            manifest.read(input);
        }
        assertThat(manifest.getMainAttributes().getValue(PathPlacement.ALIASES))
                .as("a consumer of this module inherits the declaration through its manifest")
                .isEqualTo("toolkit.lib=org.example/plain-lib");
    }

    @Test
    public void an_alias_naming_a_repository_requires_its_target_from_that_repository() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.alias toolkit.lib internal/org.example/plain-lib
                 * @jenesis.pin main/internal/org.example/plain-lib 1.0 SHA-256/cafebabe
                 */
                module foo {
                  requires toolkit.lib;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        Path module = results.get("module/module-/manifests");
        assertThat(SequencedProperties.ofFiles(module.resolve(BuildStep.ALIASES))).containsOnly(
                Map.entry("main/module/toolkit.lib", "internal/org.example/plain-lib"));
        assertThat(SequencedProperties.ofFiles(module.resolve(BuildStep.REQUIRES)))
                .containsOnly(Map.entry("main/compile/internal/org.example/plain-lib/1.0", ""),
                        Map.entry("main/runtime/internal/org.example/plain-lib/1.0", ""));
        Manifest manifest = new Manifest();
        try (InputStream input = Files.newInputStream(module.resolve("manifest.mf"))) {
            manifest.read(input);
        }
        assertThat(manifest.getMainAttributes().getValue(PathPlacement.ALIASES))
                .as("the manifest names the artifact, which a consumer finds in whichever repository resolved it")
                .isEqualTo("toolkit.lib=org.example/plain-lib");
    }

    @Test
    public void emits_exclusions_properties_from_javadoc_declarations() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.exclude toolkit.lib org.example/wrong-lib commons-logging/commons-logging
                 */
                module foo {
                  requires toolkit.lib;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        Path module = results.get("module/module-/manifests");
        assertThat(SequencedProperties.ofFiles(module.resolve(BuildStep.EXCLUSIONS)))
                .as("the exclusion is keyed exactly as the requirement it applies to")
                .containsOnly(
                        Map.entry("main/compile/module/toolkit.lib",
                                "org.example/wrong-lib,commons-logging/commons-logging"),
                        Map.entry("main/runtime/module/toolkit.lib",
                                "org.example/wrong-lib,commons-logging/commons-logging"));
    }

    @Test
    public void keys_an_exclusion_against_the_coordinate_an_alias_names() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.alias toolkit.lib org.example/plain-lib
                 * @jenesis.exclude toolkit.lib org.example/wrong-lib
                 * @jenesis.pin org.example/plain-lib 1.0 SHA-256/cafebabe
                 */
                module foo {
                  requires toolkit.lib;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        Path module = results.get("module/module-/manifests");
        assertThat(SequencedProperties.ofFiles(module.resolve(BuildStep.EXCLUSIONS)))
                .as("an aliased module resolves under its Maven coordinate, so the exclusion follows it there")
                .containsOnly(
                        Map.entry("main/compile/maven/org.example/plain-lib/1.0", "org.example/wrong-lib"),
                        Map.entry("main/runtime/maven/org.example/plain-lib/1.0", "org.example/wrong-lib"));
    }

    @Test
    public void writes_no_exclusions_file_without_a_declaration() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                module foo {
                  requires toolkit.lib;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        assertThat(results.get("module/module-/manifests").resolve(BuildStep.EXCLUSIONS)).doesNotExist();
    }

    @Test
    public void rejects_an_exclusion_for_a_module_that_is_not_required() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.exclude other.lib org.example/wrong-lib
                 */
                module foo {
                  requires toolkit.lib;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        assertThatThrownBy(() -> executor.execute(Runnable::run).toCompletableFuture().join())
                .as("excluding from something this module never requires is a typo, not a no-op")
                .hasStackTraceContaining("Cannot apply @jenesis.exclude to other.lib which is not required by foo");
    }

    @Test
    public void requires_an_unpinned_alias_target_without_a_version() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.alias toolkit.lib org.example/plain-lib
                 */
                module foo {
                  requires toolkit.lib;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        Path module = results.get("module/module-/manifests");
        assertThat(module.resolve(BuildStep.VERSIONS))
                .as("an alias contributes no version of its own")
                .doesNotExist();
        assertThat(SequencedProperties.ofFiles(module.resolve(BuildStep.REQUIRES)))
                .as("no pin means no version here either, so the closure - not this file - decides one")
                .containsOnly(Map.entry("main/compile/maven/org.example/plain-lib", ""),
                        Map.entry("main/runtime/maven/org.example/plain-lib", ""));
    }

    @Test
    public void requires_the_classifier_a_pin_selects_of_an_aliased_artifact_without_inventing_a_version() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.alias natives.lib org.example/native-lib
                 * @jenesis.pin org.example/native-lib :linux
                 */
                module foo {
                  requires natives.lib;
                }
                """);
        Path manifests = manifests(new ModularProject("module", project));
        assertThat(SequencedProperties.ofFiles(manifests.resolve(BuildStep.REQUIRES)))
                .as("the classifier is passed through whole, so it is never mistaken for a version")
                .containsOnly(Map.entry("main/compile/maven/org.example/native-lib/jar/linux", ""),
                        Map.entry("main/runtime/maven/org.example/native-lib/jar/linux", ""));
        assertThat(SequencedProperties.ofFiles(manifests.resolve(BuildStep.ALIASES)))
                .containsOnly(Map.entry("main/module/natives.lib", "maven/org.example/native-lib/jar/linux"));
    }

    @Test
    public void pins_the_classified_artifact_the_coordinate_of_an_alias_is_pinned_to() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.alias natives.lib org.example/native-lib
                 * @jenesis.pin org.example/native-lib :linux:1.2 SHA-256/abc
                 */
                module foo {
                  requires natives.lib;
                }
                """);
        Path manifests = manifests(new ModularProject("module", project));
        assertThat(SequencedProperties.ofFiles(manifests.resolve(BuildStep.REQUIRES)))
                .containsOnly(Map.entry("main/compile/maven/org.example/native-lib/jar/linux/1.2", ""),
                        Map.entry("main/runtime/maven/org.example/native-lib/jar/linux/1.2", ""));
        assertThat(SequencedProperties.ofFiles(manifests.resolve(BuildStep.VERSIONS)))
                .as("the version and checksum of a classifier pin describe the classified jar")
                .containsEntry("main/maven/org.example/native-lib/jar/linux", "1.2 SHA-256/abc")
                .doesNotContainKey("main/maven/org.example/native-lib");
    }

    @Test
    public void pins_the_artifact_an_alias_names_by_the_module_name_the_alias_gives_it() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.alias compile.testing com.google.testing.compile/compile-testing
                 * @jenesis.pin compile.testing 0.23.0
                 */
                module foo {
                  requires compile.testing;
                }
                """);
        Path manifests = manifests(new ModularProject("module", project));
        assertThat(SequencedProperties.ofFiles(manifests.resolve(BuildStep.REQUIRES)))
                .as("the module requires the artifact the alias names, at the version its name is pinned to")
                .containsOnly(Map.entry("main/compile/maven/com.google.testing.compile/compile-testing/0.23.0", ""),
                        Map.entry("main/runtime/maven/com.google.testing.compile/compile-testing/0.23.0", ""));
        assertThat(SequencedProperties.ofFiles(manifests.resolve(BuildStep.VERSIONS)))
                .containsEntry("main/maven/com.google.testing.compile/compile-testing", "0.23.0")
                .doesNotContainKey("main/module/compile.testing");
    }

    @Test
    public void refuses_an_alias_in_the_layout_that_resolves_modules_by_name_alone() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.alias natives.lib org.example/native-lib
                 */
                module foo {
                  requires natives.lib;
                }
                """);
        assertThatThrownBy(() -> manifests(new ModularProject("module", project).maven(false)))
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("@jenesis.alias natives.lib maven/org.example/native-lib")
                .hasMessageContaining("-Djenesis.project.layout=modular_to_maven");
    }

    private Path manifests(ModularProject module) throws IOException {
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", module);
        return executor.execute(Runnable::run).toCompletableFuture().join().get("module/module-/manifests");
    }

    @Test
    public void selects_guarded_pin_matching_platform() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.pin bar :win:1.0 (windows)
                 * @jenesis.pin bar 1.0
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project)
                .platform(Platform.of("windows,x86_64")));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        SequencedProperties versions = SequencedProperties.ofFiles(
                results.get("module/module-/manifests").resolve(BuildStep.VERSIONS));
        assertThat(versions).containsOnly(Map.entry("main/module/bar", ":win:1.0"));
    }

    @Test
    public void guarded_pin_value_carries_checksum() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.pin bar :win:1.0 SHA-256/aaa (windows)
                 * @jenesis.pin bar 1.0 SHA-256/bbb
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project)
                .platform(Platform.of("windows,x86_64")));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        SequencedProperties versions = SequencedProperties.ofFiles(
                results.get("module/module-/manifests").resolve(BuildStep.VERSIONS));
        assertThat(versions).containsOnly(Map.entry("main/module/bar", ":win:1.0 SHA-256/aaa"));
    }

    @Test
    public void falls_back_to_unguarded_pin_without_platform_match() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.pin bar :win:1.0 (windows)
                 * @jenesis.pin bar 1.0
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project)
                .platform(Platform.of("linux,x86_64")));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        SequencedProperties versions = SequencedProperties.ofFiles(
                results.get("module/module-/manifests").resolve(BuildStep.VERSIONS));
        assertThat(versions).containsOnly(Map.entry("main/module/bar", "1.0"));
    }

    @Test
    public void more_specific_guard_wins_over_general_guard() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.pin bar :win:1.0 (windows)
                 * @jenesis.pin bar :win-aarch64:1.0 (windows,aarch64)
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project)
                .platform(Platform.of("windows,aarch64")));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        SequencedProperties versions = SequencedProperties.ofFiles(
                results.get("module/module-/manifests").resolve(BuildStep.VERSIONS));
        assertThat(versions).containsOnly(Map.entry("main/module/bar", ":win-aarch64:1.0"));
    }

    @Test
    public void ambiguous_guards_fail_the_build() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.pin bar :win:1.0 (windows)
                 * @jenesis.pin bar :x64:1.0 (x86_64)
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project)
                .platform(Platform.of("windows,x86_64")));
        assertThatThrownBy(() -> executor.execute(Runnable::run).toCompletableFuture().join())
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .rootCause()
                .hasMessageContaining("Ambiguous")
                .hasMessageContaining("main/module/bar");
    }

    @Test
    public void unmatched_guard_without_fallback_yields_no_pin() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.pin bar :win:1.0 (windows)
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project)
                .platform(Platform.of("linux,x86_64")));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        assertThat(results.get("module/module-/manifests").resolve(BuildStep.VERSIONS)).doesNotExist();
    }

    @Test
    public void emits_boms_properties_from_javadoc_declarations() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.bom acme.platform
                 * @jenesis.bom kotlinc/module/other.platform 2.1.0 SHA-256/cafebabe
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        SequencedProperties boms = SequencedProperties.ofFiles(
                results.get("module/module-/manifests").resolve(BuildStep.BOMS));
        assertThat(boms).containsOnly(
                Map.entry("bom/main/module/acme.platform", ""),
                Map.entry("bom/kotlinc/module/other.platform", "2.1.0 SHA-256/cafebabe"));
    }

    @Test
    public void expands_local_bom_file_to_entries() throws IOException {
        Files.writeString(project.resolve("pin-team.properties"), """
                bar = 1.2.3 SHA-256/aaa
                org.slf4j/slf4j-api = 2.0.17
                """);
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.bom pin-team.properties
                 * @jenesis.bom acme.platform 1.0
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project)
                .boms(new LinkedHashSet<>(List.of(project))));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        SequencedProperties boms = SequencedProperties.ofFiles(
                results.get("module/module-/manifests").resolve(BuildStep.BOMS));
        assertThat(boms.stringPropertyNames()).containsExactly(
                "file/main/pin-team.properties",
                "entry/main/module/bar",
                "entry/main/maven/org.slf4j/slf4j-api",
                "bom/main/module/acme.platform");
        assertThat(boms.getProperty("entry/main/module/bar")).isEqualTo("1.2.3 SHA-256/aaa");
        assertThat(boms.getProperty("entry/main/maven/org.slf4j/slf4j-api")).isEqualTo("2.0.17");
        assertThat(boms.getProperty("bom/main/module/acme.platform")).isEqualTo("1.0");
    }

    @Test
    public void local_bom_with_group_qualifier_prefixes_entries() throws IOException {
        Files.writeString(project.resolve("pin-team.properties"), """
                bar = 1.2.3
                """);
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.bom kotlinc/pin-team.properties
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project)
                .boms(new LinkedHashSet<>(List.of(project))));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        SequencedProperties boms = SequencedProperties.ofFiles(
                results.get("module/module-/manifests").resolve(BuildStep.BOMS));
        assertThat(boms).containsOnly(
                Map.entry("file/kotlinc/pin-team.properties", ""),
                Map.entry("entry/kotlinc/module/bar", "1.2.3"));
    }

    @Test
    public void last_declared_local_bom_wins_a_conflicting_entry() throws IOException {
        Files.writeString(project.resolve("pin-broad.properties"), """
                bar = 1.0
                qux = 1.0
                """);
        Files.writeString(project.resolve("pin-narrow.properties"), """
                bar = 2.0
                """);
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.bom pin-broad.properties
                 * @jenesis.bom acme.platform 1.0
                 * @jenesis.bom pin-narrow.properties
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project)
                .boms(new LinkedHashSet<>(List.of(project))));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        SequencedProperties boms = SequencedProperties.ofFiles(
                results.get("module/module-/manifests").resolve(BuildStep.BOMS));
        assertThat(boms.stringPropertyNames())
                .as("the later file's entry replaces the earlier one in its own place, after the Maven BOM")
                .containsExactly("file/main/pin-broad.properties",
                        "entry/main/module/qux",
                        "bom/main/module/acme.platform",
                        "file/main/pin-narrow.properties",
                        "entry/main/module/bar");
        assertThat(boms.getProperty("entry/main/module/bar")).isEqualTo("2.0");
        assertThat(boms.getProperty("entry/main/module/qux")).isEqualTo("1.0");
    }

    @Test
    public void first_boms_location_shadows_later_ones() throws IOException {
        Path first = Files.createDirectory(project.resolve("first"));
        Path second = Files.createDirectory(project.resolve("second"));
        Files.writeString(first.resolve("pin-team.properties"), """
                bar = 1.0
                """);
        Files.writeString(second.resolve("pin-team.properties"), """
                bar = 2.0
                """);
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.bom pin-team.properties
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project)
                .boms(new LinkedHashSet<>(List.of(first, second))));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        SequencedProperties boms = SequencedProperties.ofFiles(
                results.get("module/module-/manifests").resolve(BuildStep.BOMS));
        assertThat(boms).containsOnly(
                Map.entry("file/main/pin-team.properties", ""),
                Map.entry("entry/main/module/bar", "1.0"));
    }

    @Test
    public void selects_guarded_bom_matching_platform() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.bom acme.platform 2.0 (windows)
                 * @jenesis.bom acme.platform 1.0
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project)
                .platform(Platform.of("windows,x86_64")));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        SequencedProperties boms = SequencedProperties.ofFiles(
                results.get("module/module-/manifests").resolve(BuildStep.BOMS));
        assertThat(boms).containsOnly(Map.entry("bom/main/module/acme.platform", "2.0"));
    }

    @Test
    public void unmatched_guarded_bom_without_fallback_is_skipped() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.bom acme.platform 2.0 (windows)
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project)
                .platform(Platform.of("linux,x86_64")));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        assertThat(results.get("module/module-/manifests").resolve(BuildStep.BOMS)).doesNotExist();
    }

    @Test
    public void missing_local_bom_fails_the_build() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.bom pin-missing.properties
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project)
                .boms(new LinkedHashSet<>(List.of(project))));
        assertThatThrownBy(() -> executor.execute(Runnable::run).toCompletableFuture().join())
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .hasRootCauseMessage("Local BOM not found: main/pin-missing.properties"
                        + " - no location of jenesis.project.boms holds pin-missing.properties, which the pin selector writes"
                        + " where jenesis.pin.bom names it");
    }

    @Test
    public void omits_versions_properties_when_no_pins() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * Module description with no pin tags.
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        Path module = results.get("module/module-/manifests");
        assertThat(module.resolve(BuildStep.VERSIONS)).doesNotExist();
        assertThat(module.resolve(BuildStep.VERSIONS)).doesNotExist();
    }

    @Test
    public void compiles_a_module_without_a_release_for_the_release_of_the_project() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                module foo { }
                """);
        Path manifests = manifests(new ModularProject("module", project).release("21"));
        assertThat(SequencedProperties.ofFiles(manifests.resolve(BuildStep.MODULE)).getProperty("release")).isEqualTo("21");
        assertThat(SequencedProperties.ofFiles(manifests.resolve("process/javac.properties")).getProperty("--release"))
                .isEqualTo("21");
    }

    @Test
    public void a_release_a_module_declares_wins_over_the_release_of_the_project() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.release 17
                 */
                module foo { }
                """);
        Path manifests = manifests(new ModularProject("module", project).release("21"));
        assertThat(SequencedProperties.ofFiles(manifests.resolve(BuildStep.MODULE)).getProperty("release")).isEqualTo("17");
    }

    @Test
    public void records_the_preview_features_of_the_release_of_the_project() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                module foo { }
                """);
        String feature = Integer.toString(Runtime.version().feature());
        Path manifests = manifests(new ModularProject("module", project).release(feature + "-preview"));
        try (InputStream in = Files.newInputStream(manifests.resolve(Versions.MANIFEST))) {
            assertThat(new Manifest(in).getMainAttributes().getValue(PathPlacement.PREVIEW)).isEqualTo(feature);
        }
    }

    @Test
    public void refuses_a_malformed_release_of_the_project() {
        assertThatThrownBy(() -> new ModularProject("module", project).release("latest"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("jenesis.project.release is latest: expected <release> or <release>-preview,"
                        + " as 25 or 25-preview");
    }

    @Test
    public void imports_the_boms_of_the_project_ahead_of_those_a_module_declares() throws IOException {
        Files.writeString(project.resolve("pin-broad.properties"), """
                bar = 1.0
                qux = 1.0
                """);
        Files.writeString(project.resolve("pin-narrow.properties"), """
                bar = 2.0
                """);
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.bom pin-narrow.properties
                 */
                module foo {
                  requires bar;
                }
                """);
        Path manifests = manifests(ModularProject.ofEnvironment(
                new Environment(Map.of("dependency.boms", "pin-broad.properties, kotlinc/pin-broad.properties")),
                "module",
                project).boms(new LinkedHashSet<>(List.of(project))));
        SequencedProperties boms = SequencedProperties.ofFiles(manifests.resolve(BuildStep.BOMS));
        assertThat(boms.stringPropertyNames()).contains("file/main/pin-broad.properties",
                "file/kotlinc/pin-broad.properties",
                "file/main/pin-narrow.properties");
        assertThat(boms.getProperty("entry/main/module/bar")).isEqualTo("2.0");
        assertThat(boms.getProperty("entry/main/module/qux")).isEqualTo("1.0");
        assertThat(boms.getProperty("entry/kotlinc/module/bar")).isEqualTo("1.0");
    }

    @Test
    public void a_bom_of_the_project_a_module_repeats_keeps_the_place_the_module_gives_it() throws IOException {
        Files.writeString(project.resolve("pin-first.properties"), """
                bar = 1.0
                """);
        Files.writeString(project.resolve("pin-second.properties"), """
                bar = 2.0
                """);
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.bom pin-second.properties
                 * @jenesis.bom pin-first.properties
                 */
                module foo {
                  requires bar;
                }
                """);
        Path manifests = manifests(new ModularProject("module", project)
                .boms(new LinkedHashSet<>(List.of(project)))
                .bomImports(new LinkedHashSet<>(List.of("pin-first.properties"))));
        assertThat(SequencedProperties.ofFiles(manifests.resolve(BuildStep.BOMS)).getProperty("entry/main/module/bar"))
                .isEqualTo("1.0");
    }

    @Test
    public void a_guarded_bom_a_module_declares_follows_the_boms_of_the_project() throws IOException {
        Files.writeString(project.resolve("pin-first.properties"), """
                bar = 1.0
                """);
        Files.writeString(project.resolve("pin-second.properties"), """
                bar = 2.0
                """);
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.bom pin-first.properties (windows)
                 */
                module foo {
                  requires bar;
                }
                """);
        Path manifests = manifests(new ModularProject("module", project)
                .platform(new Platform(new TreeSet<>(List.of("windows", "x86_64"))))
                .boms(new LinkedHashSet<>(List.of(project)))
                .bomImports(new LinkedHashSet<>(List.of("pin-first.properties", "pin-second.properties"))));
        assertThat(SequencedProperties.ofFiles(manifests.resolve(BuildStep.BOMS)).getProperty("entry/main/module/bar"))
                .isEqualTo("1.0");
    }

    @Test
    public void a_bom_a_module_fetches_follows_the_boms_of_the_project() throws IOException {
        Files.writeString(project.resolve("pin-team.properties"), """
                org.slf4j/slf4j-api = 2.0.16
                """);
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.bom org.slf4j/slf4j-bom 2.0.17
                 * @jenesis.pin org.slf4j/slf4j-api 2.0.18
                 */
                module foo {
                  requires org.slf4j;
                }
                """);
        Path manifests = manifests(new ModularProject("module", project)
                .boms(new LinkedHashSet<>(List.of(project)))
                .bomImports(new LinkedHashSet<>(List.of("pin-team.properties"))));
        assertThat(SequencedProperties.ofFiles(manifests.resolve(BuildStep.BOMS)).stringPropertyNames())
                .as("the last declared bill of materials wins")
                .containsExactly("file/main/pin-team.properties",
                        "entry/main/maven/org.slf4j/slf4j-api",
                        "bom/main/maven/org.slf4j/slf4j-bom");
        assertThat(SequencedProperties.ofFiles(manifests.resolve(BuildStep.VERSIONS))
                .getProperty("main/maven/org.slf4j/slf4j-api")).isEqualTo("2.0.18");
    }

    @Test
    public void reads_the_signatures_of_the_project_beside_those_a_module_declares() throws IOException {
        Files.writeString(project.resolve("signature-team.properties"), """
                OpenPGP/AAAA = org.slf4j/*
                """);
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.signature OpenPGP/BBBB bar
                 */
                module foo {
                  requires bar;
                }
                """);
        Path manifests = manifests(ModularProject.ofEnvironment(
                new Environment(Map.of("dependency.signatures", "signature-team.properties")),
                "module",
                project).signatures(new LinkedHashSet<>(List.of(project))));
        assertThat(SequencedProperties.ofFiles(manifests.resolve(BuildStep.SIGNATURES))).containsOnly(
                Map.entry("OpenPGP/AAAA", "main/maven/org.slf4j/*"),
                Map.entry("OpenPGP/BBBB", "main/module/bar"));
    }

    @Test
    public void refuses_a_bom_of_the_project_that_is_no_local_file() {
        for (String entry : List.of("org.slf4j/slf4j-bom", "/pin-team.properties", "a/b/pin-team.properties")) {
            assertThatThrownBy(() -> ModularProject.ofEnvironment(
                    new Environment(Map.of("dependency.boms", entry)),
                    "module",
                    project))
                    .as(entry)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("jenesis.dependency.boms names " + entry + ": expected [<group>/]pin-<name>.properties,"
                            + " a file of a location of jenesis.project.boms");
        }
    }

    @Test
    public void names_a_module_that_declares_no_release() throws IOException {
        Files.writeString(Files.createDirectory(project.resolve("released")).resolve("module-info.java"), """
                /**
                 * @jenesis.release 21
                 */
                module released { }
                """);
        Files.writeString(Files.createDirectory(project.resolve("unset")).resolve("module-info.java"), """
                module unset { }
                """);
        BuildExecutor root = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        List<String> printed = new ArrayList<>();
        root.addModule("modules", ModularProject.make(new Environment(Map.of("palette.colors", "none")).out(printed::add),
                project,
                "main",
                "module",
                _ -> true,
                Map.of(),
                Map.of("module", ModularJarResolver.ofEnvironment(Environment.NONE, false)),
                null,
                true,
                true,
                Collections.emptyNavigableSet(),
                Collections.emptyNavigableSet(),
                Collections.emptyNavigableSet(),
                null,
                (_, _, _) -> AssemblyDescriptor.of((buildExecutor, _) -> buildExecutor.addModule("java",
                        new JavaToolchainModule(),
                        "../sources",
                        "../manifests",
                        "../dependencies/artifacts"), AssemblyRequirement.of().upstream(AssemblyDescriptor.BUILD))));
        root.execute(Runnable::run).toCompletableFuture().join();
        assertThat(printed).containsExactly("[RELEASE]   unset compiles for release " + Runtime.version().feature()
                + ", the JDK the build runs on, as unset" + File.separator + "module-info.java declares no"
                + " @jenesis.release - @jenesis.release sets it, which pin adds, or jenesis.project.release for every module");
    }

    @Test
    public void can_resolve_multi_module() throws IOException {
        Files.writeString(Files.createDirectory(project.resolve("foo")).resolve("module-info.java"), """
                module foo {
                  exports foo;
                }
                """);
        Files.writeString(Files.createDirectories(project.resolve("foo/foo")).resolve("Foo.java"), """
                package foo;
                public class Foo { }
                """);
        Files.writeString(Files.createDirectory(project.resolve("bar")).resolve("module-info.java"), """
                module bar {
                  requires foo;
                }
                """);
        Files.writeString(Files.createDirectories(project.resolve("bar/bar")).resolve("Bar.java"), """
                package bar;
                import foo.Foo;
                public class Bar extends Foo { }
                """);
        BuildExecutor root = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        root.addModule("modules", ModularProject.make(Environment.NONE,
                project,
                "main",
                "module",
                _ -> true,
                Map.of(),
                Map.of("module", ModularJarResolver.ofEnvironment(Environment.NONE, false)),
                null,
                true,
                true,
                Collections.emptyNavigableSet(),
                Collections.emptyNavigableSet(),
                Collections.emptyNavigableSet(),
                null,
                (descriptor, _, _) -> {
                    switch (descriptor.name()) {
                        case "module-foo" -> {
                            assertThat(descriptor.dependencies()).isEmpty();
                            assertThat(descriptor.location()).isEqualTo(project.resolve("foo"));
                        }
                        case "module-bar" -> {
                            assertThat(descriptor.dependencies()).containsExactly("module-foo");
                            assertThat(descriptor.location()).isEqualTo(project.resolve("bar"));
                        }
                        default -> fail("Unexpected module: " + descriptor.name());
                    }
                    return AssemblyDescriptor.of((buildExecutor, inherited) -> {
                        switch (descriptor.name()) {
                            case "module-foo" -> assertThat(inherited).containsOnlyKeys(
                                    "../manifests",
                                    "../coordinates",
                                    "../sources",
                                    "../dependencies/artifacts");
                            case "module-bar" -> assertThat(inherited).containsOnlyKeys(
                                    "../manifests",
                                    "../coordinates",
                                    "../sources",
                                    "../dependencies/artifacts",
                                    "../../build-module-foo/dependencies/prepare",
                                    "../../build-module-foo/dependencies/artifacts",
                                    "../../build-module-foo/java/processed",
                                    "../../build-module-foo/java/classes",
                                    "../../build-module-foo/java/artifacts",
                                    "../../build-module-foo/assign",
                                    "../../build-module-foo/inventory");
                            default -> fail("Unexpected module: " + descriptor.name());
                        }
                        buildExecutor.addModule("java",
                                new JavaToolchainModule(),
                                "../sources",
                                "../manifests",
                                "../dependencies/artifacts");
                    }, AssemblyRequirement.of().upstream(AssemblyDescriptor.BUILD));
                }));
        SequencedMap<String, Path> results = root.execute(Runnable::run).toCompletableFuture().join();
        SequencedProperties foo = SequencedProperties.ofFiles(results
                .get("modules/build-module-foo/assign")
                .resolve(BuildStep.IDENTITY));
        assertThat(foo.stringPropertyNames()).containsExactly("module/foo");
        assertThat(foo.getProperty("module/foo"))
                .isEqualTo("../../produce/java/artifacts/jar/output/artifacts/foo-0-SNAPSHOT.jar");
        SequencedProperties bar = SequencedProperties.ofFiles(results
                .get("modules/build-module-bar/assign")
                .resolve(BuildStep.IDENTITY));
        assertThat(bar.stringPropertyNames()).containsExactly("module/bar");
        assertThat(bar.getProperty("module/bar"))
                .isEqualTo("../../produce/java/artifacts/jar/output/artifacts/bar-0-SNAPSHOT.jar");
        assertThat(results.keySet())
                .contains("modules/build-module-foo/inventory", "modules/build-module-bar/inventory")
                .doesNotContain("modules/module-foo/coordinates", "modules/module-bar/coordinates");
        SequencedProperties fooInventory = SequencedProperties.ofFiles(results
                .get("modules/build-module-foo/inventory")
                .resolve("inventory.properties"));
        assertThat(fooInventory.getProperty("module-foo.module")).isEqualTo("foo");
        assertThat(fooInventory.getProperty("module-foo.runtime.0"))
                .endsWith("/foo-0-SNAPSHOT.jar");
        assertThat(fooInventory.getProperty("module-foo.artifacts.0"))
                .endsWith("/foo-0-SNAPSHOT.jar");
        SequencedProperties barInventory = SequencedProperties.ofFiles(results
                .get("modules/build-module-bar/inventory")
                .resolve("inventory.properties"));
        assertThat(barInventory.getProperty("module-bar.module")).isEqualTo("bar");
        assertThat(barInventory.getProperty("module-bar.runtime.0"))
                .endsWith("/bar-0-SNAPSHOT.jar");
        assertThat(barInventory.getProperty("module-bar.artifacts.0"))
                .endsWith("/bar-0-SNAPSHOT.jar");
    }

    @Test
    public void at_main_lands_in_module_properties() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.main com.example.Entry
                 */
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        SequencedProperties module = SequencedProperties.ofFiles(
                results.get("module/module-/manifests").resolve(BuildStep.MODULE));
        assertThat(module.getProperty("main")).isEqualTo("com.example.Entry");
    }

    @Test
    public void absent_at_main_leaves_module_properties_without_main_key() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                module foo {
                  requires bar;
                }
                """);
        BuildExecutor executor = BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        SequencedProperties module = SequencedProperties.ofFiles(
                results.get("module/module-/manifests").resolve(BuildStep.MODULE));
        assertThat(module.getProperty("main")).isNull();
    }

    @Test
    public void a_module_overrides_the_coordinate_of_the_project_in_its_own_configuration_location() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                module com.acme.check {
                  requires bar;
                }
                """);
        Path configuration = Files.createDirectories(project.resolve("META-INF").resolve("build.jenesis"));
        Files.writeString(configuration.resolve("project.properties"), "artifact=acme-check\nurl=https://acme.example/check\n");
        Path root = Files.writeString(project.resolve("project.properties"),
                "project=com.acme.legacy\nurl=https://acme.example\nscm.url=https://acme.example/scm\n");
        BuildExecutor executor = executor();
        executor.addSource("metadata", Bind.asMetadata(), root);
        executor.addModule("module", new ModularProject("module", project), "metadata");
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        SequencedProperties metadata = SequencedProperties.ofFiles(
                results.get("module/module-/manifests").resolve(BuildStep.METADATA));
        assertThat(metadata.getProperty("project"))
                .as("the project's file overrides the groupId the module name derives")
                .isEqualTo("com.acme.legacy");
        assertThat(metadata.getProperty("artifact"))
                .as("the module's own file overrides the artifactId")
                .isEqualTo("acme-check");
        assertThat(metadata.getProperty("url"))
                .as("the module's own file is layered over the project's")
                .isEqualTo("https://acme.example/check");
        assertThat(metadata.getProperty("scm.url")).isEqualTo("https://acme.example/scm");
    }

    private BuildExecutor executor() throws IOException {
        return BuildExecutor.of(build,
                Duration.ZERO,
                new HashDigestFunction("MD5"),
                BuildStepHashFunction.ofSerializationDigest("MD5"),
                BuildExecutorCallback.nop(),
                BuildExecutorCache.nop(),
                false,
                false,
                0);
    }

    @Test
    public void emits_layer_requires_declaration_and_manifest_from_javadoc() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.layer render api my.library.spi
                 * @jenesis.layer render provider maven/com.example/renderer-impl
                 * @jenesis.pin layer:render/maven/com.example/renderer-impl 1.2.3
                 */
                module foo {
                  requires build.jenesis.launcher;
                  requires my.library.spi;
                }
                """);
        BuildExecutor executor = executor();
        executor.addModule("module", new ModularProject("module", project));
        SequencedMap<String, Path> results = executor.execute(Runnable::run).toCompletableFuture().join();
        Path module = results.get("module/module-/manifests");

        assertThat(SequencedProperties.ofFiles(module.resolve(BuildStep.REQUIRES)))
                .as("an isolated coordinate lands in the layer's own group, never in main")
                .contains(Map.entry("layer:render/runtime/maven/com.example/renderer-impl/1.2.3", ""));
        assertThat(SequencedProperties.ofFiles(module.resolve(BuildStep.LAYERS)))
                .as("the declaring module is part of the declaration, since a layer may hold one of its own")
                .containsOnly(Map.entry("render", "foo my.library.spi"));
        assertThat(Files.readString(module.resolve("manifest.mf")))
                .as("a consumer reconstructs the layer from the jar, not from these sources")
                .contains("Jenesis-Layer: render=my.library.spi maven/com.example/renderer-impl");
    }

    @Test
    public void rejects_a_layer_declared_without_the_launcher() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.layer render api my.library.spi
                 * @jenesis.layer render provider com.example.impl
                 */
                module foo {
                  requires my.library.spi;
                }
                """);
        BuildExecutor executor = executor();
        executor.addModule("module", new ModularProject("module", project));
        assertThatThrownBy(() -> executor.execute(Runnable::run).toCompletableFuture().join())
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("Module 'foo' declares a layer but does not"
                        + " 'requires build.jenesis.launcher;' - a layer is defined by the module that"
                        + " declares it, through the launcher's own API");
    }

    @Test
    public void rejects_a_layer_whose_api_module_is_not_required() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.layer render api my.library.spi
                 * @jenesis.layer render provider com.example.impl
                 */
                module foo {
                  requires build.jenesis.launcher;
                }
                """);
        BuildExecutor executor = executor();
        executor.addModule("module", new ModularProject("module", project));
        assertThatThrownBy(() -> executor.execute(Runnable::run).toCompletableFuture().join())
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("Module 'foo' shares my.library.spi with layer render but does not"
                        + " require it - a layer's API module is read from its host");
    }

    @Test
    public void rejects_a_requires_on_a_module_the_same_module_isolates() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.layer render api my.library.spi
                 * @jenesis.layer render provider com.example.impl
                 */
                module foo {
                  requires build.jenesis.launcher;
                  requires my.library.spi;
                  requires com.example.impl;
                }
                """);
        BuildExecutor executor = executor();
        executor.addModule("module", new ModularProject("module", project));
        assertThatThrownBy(() -> executor.execute(Runnable::run).toCompletableFuture().join())
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("Module 'foo' requires com.example.impl, which it isolates in layer"
                        + " render: an isolated module is not on this module's path, so reach it through a"
                        + " service the layer provides");
    }

    @Test
    public void rejects_a_layer_without_anything_to_isolate() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.layer render api my.library.spi
                 */
                module foo {
                  requires build.jenesis.launcher;
                  requires my.library.spi;
                }
                """);
        BuildExecutor executor = executor();
        executor.addModule("module", new ModularProject("module", project));
        assertThatThrownBy(() -> executor.execute(Runnable::run).toCompletableFuture().join())
                .as("a layer named on one side only is said here, not as an empty group resolving nothing")
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("Layer render of module 'foo' isolates nothing - declare"
                        + " @jenesis.layer render provider <token>, the root the layer holds");
    }

    @Test
    public void rejects_a_layer_without_an_api_module() throws IOException {
        Files.writeString(project.resolve("module-info.java"), """
                /**
                 * @jenesis.layer render provider com.example.impl
                 */
                module foo {
                  requires build.jenesis.launcher;
                }
                """);
        BuildExecutor executor = executor();
        executor.addModule("module", new ModularProject("module", project));
        assertThatThrownBy(() -> executor.execute(Runnable::run).toCompletableFuture().join())
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("Layer render of module 'foo' names no API module - declare"
                        + " @jenesis.layer render api <module>, the one module the layer shares with this"
                        + " one");
    }

    @Test
    public void refuses_a_malformed_segment_count_where_the_project_is_built() {
        assertThatThrownBy(() -> ModularProject.ofEnvironment(new Environment(Map.of("maven.segments", "zero")), "module", Path.of(".")))
                .as("a setting is materialized where the provider is handed over, so a bad value is refused there")
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("jenesis.maven.segments");
    }

    @Test
    public void refuses_a_segment_count_below_one_where_the_project_is_built() {
        assertThatThrownBy(() -> ModularProject.ofEnvironment(new Environment(Map.of("maven.segments", "0")), "module", Path.of(".")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least one leading segment");
    }
}
