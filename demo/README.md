Jenesis demos - a guided tour
=============================

Every demo is a small, self-contained project that adds one idea to the ones
before it, so reading them in order doubles as a tutorial: start with a single
Maven project, turn it into a module, scale to many modules, run the build,
package a runnable application, configure the compiler, generate sources instead
of writing them, shape the dependency graph, lock the supply chain down, add
quality gates and tests, bring in other JVM languages, shape the application at
run time, cache and confine the build, extend it, and finally sign, publish and
consume what you built. A demo refers only to demos before it.

Every demo has its own `build/jenesis` symlink into this repository's
`sources/build/jenesis`, so each one runs from inside its own directory with no
installation step. Each writes to a local `target/` directory; delete it to build
from scratch.

Running a demo
--------------

Most demos are run with the shipped entry point:

    java build/jenesis/Make.java

That runs the default `build` goal. Any other goal is a command-line argument:

    java build/jenesis/Make.java pin      # record resolved versions and checksums in the sources
    java build/jenesis/Make.java stage    # lay the artifacts out as local repositories
    java build/jenesis/Make.java export   # publish them into the local repositories
    java build/jenesis/Make.java ide      # write IntelliJ, Eclipse and VS Code project files
    java build/jenesis/Make.java help     # usage; `skill/start` an agent's briefing

An installed CLI takes the same arguments (`jenesis stage`), and so does a demo
whose entry point is `build/Demo.java`.

Two switches apply to any demo, on the command line or in a `jenesis.properties`
file at the demo root; an explicit `-D` wins over the file:

    java -Djenesis.project.watch=true build/jenesis/Make.java   # rebuild on every source change (Ctrl+C to stop)
    java -Djenesis.project.docker=true build/jenesis/Make.java  # run the whole build inside a throwaway container

A demo that has an entry point is run with `java build/jenesis/Execute.java`,
which builds the project and then launches it. A demo that packages an
application, asserts that a policy violation fails the build, or drives the API
directly ships its own `build/Demo.java` and is run with that; the index below
names the command for each.

Quick index
-----------

| #  | Demo                                                              | Shows                                                                       | Run from the demo dir             |
|----|-------------------------------------------------------------------|-----------------------------------------------------------------------------|-----------------------------------|
| 1  | [`java-pom`](demo-01-java-pom/README.md)                          | A single Maven (`pom.xml`) project: one dependency, pinned                   | `java build/jenesis/Make.java`    |
| 2  | [`java-modular`](demo-02-java-modular/README.md)                  | The same project as a Java module (`module-info.java`, no `pom.xml`)         | `java build/jenesis/Make.java`    |
| 3  | [`java-pom-multi`](demo-03-java-pom-multi/README.md)              | Many Maven modules: a library, and a consumer of it and of an external jar   | `java build/jenesis/Make.java`    |
| 4  | [`java-modular-multi`](demo-04-java-modular-multi/README.md)      | The same multi-module project as Java modules                                | `java build/jenesis/Make.java`    |
| 5  | [`java-pom-model-4-1-0`](demo-05-java-pom-model-4-1-0/README.md)  | The multi-module Maven project in POM model 4.1.0, as Maven 4 writes it      | `java build/jenesis/Make.java`    |
| 6  | [`startup`](demo-06-startup/README.md)                            | What a build costs to start, and what the daemon saves on top                | `java build/jenesis/Make.java`    |
| 7  | [`toolchain`](demo-07-toolchain/README.md)                        | Name the JDK the build runs on, and relaunch on it                           | `java build/jenesis/Execute.java` |
| 8  | [`profiles`](demo-08-profiles/README.md)                          | Switch a set of properties on together with a named profile, or a run with a file | `java build/jenesis/Make.java`    |
| 9  | [`java-pom-executable`](demo-09-java-pom-executable/README.md)    | A runnable Maven project packaged into an application image with `jpackage`  | `java build/Demo.java`            |
| 10 | [`java-modular-executable`](demo-10-java-modular-executable/README.md) | The same as a module, plus a `.jmod`, a `jlink` runtime and a bundle    | `java build/Demo.java`            |
| 11 | [`bundle`](demo-11-bundle/README.md)                              | Ship an app as a zip of jars for a stock JRE, then unpack and run it         | `java build/Demo.java`            |
| 12 | [`java-multi-release`](demo-12-java-multi-release/README.md)      | A multi-release jar: a Java 21 baseline with a Java 25 override              | `java build/jenesis/Execute.java` |
| 13 | [`javac-arguments`](demo-13-javac-arguments/README.md)            | Pass extra flags to `javac` with a `process-javac.properties` file           | `java build/jenesis/Execute.java` |
| 14 | [`annotations`](demo-14-annotations/README.md)                    | Run an annotation processor declared with `@jenesis.plugin`                  | `java build/jenesis/Make.java`    |
| 15 | [`error-prone`](demo-15-error-prone/README.md)                    | Run Error Prone as a `javac` plugin, and fail on what it finds               | `java build/Demo.java`            |
| 16 | [`java-preview`](demo-16-java-preview/README.md)                  | Compile and run a module that uses the preview features of its Java release  | `java build/jenesis/Execute.java` |
| 17 | [`data-formats`](demo-17-data-formats/README.md)                  | Generate sources from an XML schema, a `.proto` and an Avro schema           | `java build/jenesis/Make.java`    |
| 18 | [`service-contracts`](demo-18-service-contracts/README.md)        | Generate a client from a WSDL and from an OpenAPI document                   | `java build/jenesis/Make.java`    |
| 19 | [`antlr`](demo-19-antlr/README.md)                                | Generate a parser from an ANTLR grammar                                      | `java build/jenesis/Execute.java` |
| 20 | [`maven-exclusions`](demo-20-maven-exclusions/README.md)          | Prune a transitive dependency, with `<exclusions>` or `@jenesis.exclude`     | `java build/jenesis/Make.java`    |
| 21 | [`bom`](demo-21-bom/README.md)                                    | Curate versions in a bill of materials with `@jenesis.bom`                   | `java build/jenesis/Make.java`    |
| 22 | [`module-alias`](demo-22-module-alias/README.md)                  | Give a jar with no module name one with `@jenesis.alias`                     | `java build/jenesis/Execute.java` |
| 23 | [`module-layout`](demo-23-module-layout/README.md)                | Select the pure modular layout: resolve by module name, emit no `pom.xml`    | `java build/jenesis/Make.java`    |
| 24 | [`module-override`](demo-24-module-override/README.md)            | Require an API a dependency already ships, with `@jenesis.override`          | `java build/jenesis/Execute.java` |
| 25 | [`module-layers`](demo-25-module-layers/README.md)                | Keep a dependency private in a layer with `@jenesis.layer`                   | `java build/Demo.java`            |
| 26 | [`module-layer-legacy`](demo-26-module-layer-legacy/README.md)    | The same over a tree of jars that name themselves nowhere                    | `java build/Demo.java`            |
| 27 | [`class-path`](demo-27-class-path/README.md)                      | Let a modular jar's services work from the class path too                    | `java build/jenesis/Make.java`    |
| 28 | [`platform-guard`](demo-28-platform-guard/README.md)              | Pin a classified variant, and guard which one each platform gets             | `java build/jenesis/Execute.java` |
| 29 | [`platform-guard-pom`](demo-29-platform-guard-pom/README.md)      | The same guards in a `pom.xml`                                               | `java build/jenesis/Execute.java` |
| 30 | [`pinning`](demo-30-pinning/README.md)                            | What a pin records, and what strict pinning refuses                          | `java build/Demo.java`            |
| 31 | [`openpgp`](demo-31-openpgp/README.md)                            | Declare the OpenPGP key that signs a dependency                              | `java build/Demo.java`            |
| 32 | [`sigstore`](demo-32-sigstore/README.md)                          | Declare the Sigstore identity that released a dependency                     | `java build/Demo.java`            |
| 33 | [`module-defaults`](demo-33-module-defaults/README.md)            | Name the release and the versions of every module once, per profile          | `java build/jenesis/Execute.java` |
| 34 | [`sbom`](demo-34-sbom/README.md)                                  | The CycloneDX bill of materials every build emits                            | `java build/jenesis/Make.java`    |
| 35 | [`compliance`](demo-35-compliance/README.md)                      | Fail the build on a dependency license the policy denies                     | `java build/Demo.java`            |
| 36 | [`vulnerabilities`](demo-36-vulnerabilities/README.md)            | Fail the build on a known vulnerability, queried from OSV                    | `java build/Demo.java`            |
| 37 | [`reproducible`](demo-37-reproducible/README.md)                  | Build twice and compare every step, with a fingerprint over all of them      | `java -Djenesis.project.reproduce=target-reproduced build/jenesis/Make.java` |
| 38 | [`java-quality`](demo-38-java-quality/README.md)                  | Checkstyle, PMD, SpotBugs, forbiddenapis, jdeps, formatters, license headers | `java build/jenesis/Make.java`    |
| 39 | [`test-framework`](demo-39-test-framework/README.md)              | Run tests whose module names no engine, inferred or declared                 | `java build/jenesis/Make.java`    |
| 40 | [`test-selection`](demo-40-test-selection/README.md)              | Re-run only the tests a change can reach                                     | `java build/Demo.java`            |
| 41 | [`test-runs`](demo-41-test-runs/README.md)                        | Run the tests a dependency's jar holds, once per module that scans it        | `java build/jenesis/Make.java`    |
| 42 | [`code-coverage`](demo-42-code-coverage/README.md)                | Record coverage with JaCoCo and render a report                              | `java build/jenesis/Make.java`    |
| 43 | [`pitest`](demo-43-pitest/README.md)                              | Mutation testing with PIT                                                    | `java build/jenesis/Make.java`    |
| 44 | [`jmh`](demo-44-jmh/README.md)                                    | Generate, compile and run a JMH benchmark                                    | `java build/jenesis/Execute.java` |
| 45 | [`jcstress`](demo-45-jcstress/README.md)                          | Find a data race in concurrent code with a jcstress test                     | `java build/jenesis/Execute.java -m quick -r target/jcstress` |
| 46 | [`api-compatibility`](demo-46-api-compatibility/README.md)        | Compare the jar against the last release with japicmp and revapi             | `java build/Demo.java`            |
| 47 | [`kotlin`](demo-47-kotlin/README.md)                              | Java and Kotlin in one module                                                | `java build/jenesis/Make.java`    |
| 48 | [`kotlin-quality`](demo-48-kotlin-quality/README.md)              | detekt, ktlint and ktfmt as plugins, each binding its config file           | `java build/jenesis/Make.java`    |
| 49 | [`kotlin-plugin`](demo-49-kotlin-plugin/README.md)                | Run a Kotlin compiler plugin declared with `@jenesis.plugin`                 | `java build/jenesis/Make.java`    |
| 50 | [`ksp`](demo-50-ksp/README.md)                                    | Run a Kotlin symbol processor over the module's sources                      | `java build/jenesis/Execute.java` |
| 51 | [`scala`](demo-51-scala/README.md)                                | Java and Scala 3 in one module                                               | `java build/jenesis/Make.java`    |
| 52 | [`scala-quality`](demo-52-scala-quality/README.md)                | Scalastyle and scalafmt as plugins, each binding its config file            | `java build/jenesis/Make.java`    |
| 53 | [`groovy`](demo-53-groovy/README.md)                              | Java and Groovy in one module                                                | `java build/jenesis/Make.java`    |
| 54 | [`groovy-quality`](demo-54-groovy-quality/README.md)              | CodeNarc as a plugin, binding its config file                                | `java build/jenesis/Make.java`    |
| 55 | [`clojure`](demo-55-clojure/README.md)                            | Java and a Clojure namespace in one `pom.xml` module, compiled ahead of time | `java build/jenesis/Execute.java` |
| 56 | [`agents`](demo-56-agents/README.md)                              | Attach a library as a Java agent with `@jenesis.attach`                      | `java build/Demo.java`            |
| 57 | [`native-access`](demo-57-native-access/README.md)                | Grant native access with `@jenesis.native`, and discover what to redeclare  | `java build/jenesis/Execute.java` |
| 58 | [`native-access-layer`](demo-58-native-access-layer/README.md)    | Grant a library native access, which it passes on to the modules of its layer | `java build/Demo.java`            |
| 59 | [`native-image`](demo-59-native-image/README.md)                  | Compile the application into a GraalVM native binary                         | `java build/jenesis/Make.java`    |
| 60 | [`build-cache`](demo-60-build-cache/README.md)                    | Serve step outputs from a cache shared across builds                         | `java build/jenesis/Make.java`    |
| 61 | [`docker-isolation`](demo-61-docker-isolation/README.md)          | Confine the build and the program it produces to a container                 | `java build/jenesis/Make.java`    |
| 62 | [`custom-assembler`](demo-62-custom-assembler/README.md)          | Wrap the assembler to preprocess sources before the regular flow             | `java build/Demo.java`            |
| 63 | [`custom-jmod`](demo-63-custom-jmod/README.md)                    | Pack extra content into a `.jmod` and carry it into a packaged app           | `java build/Demo.java`            |
| 64 | [`internal-module`](demo-64-internal-module/README.md)            | Move that preprocessing into a build module loaded from local source         | `java build/Demo.java`            |
| 65 | [`external-module`](demo-65-external-module/README.md)            | Resolve the same build module as a published coordinate                      | `java build/Demo.java`            |
| 66 | [`byte-buddy`](demo-66-byte-buddy/README.md)                      | Rewrite the compiled classes with Byte Buddy's plugins, from a project plugin | `java build/jenesis/Execute.java` |
| 67 | [`project-plugins`](demo-67-project-plugins/README.md)            | Hook plugins into the build of the whole project, from a first check to release | `java build/jenesis/Make.java stage`|
| 68 | [`classifiers`](demo-68-classifiers/README.md)                    | Publish variants of a module's jar, and run a sibling on one of them         | `java -Djenesis.make.profiles=platform-a build/jenesis/Execute.java` |
| 69 | [`jni`](demo-69-jni/README.md)                                    | Compile a C library a native method calls, from a plugin of the project      | `java build/jenesis/Execute.java` |
| 70 | [`custom-maven`](demo-70-custom-maven/README.md)                  | Drive a multi-module Maven build without `Project`                           | `java build/Demo.java`            |
| 71 | [`custom-modular`](demo-71-custom-modular/README.md)              | The same for `module-info.java` modules                                      | `java build/Demo.java`            |
| 72 | [`custom-build`](demo-72-custom-build/README.md)                  | No template at all: wire the build by hand                                   | `java build/Demo.java`            |
| 73 | [`asciidoctor`](demo-73-asciidoctor/README.md)                    | Convert the project's AsciiDoc documents and stage them beside its modules   | `java build/jenesis/Make.java stage` |
| 74 | [`maven-plugin`](demo-74-maven-plugin/README.md)                  | Build a Maven plugin, its descriptor written by Maven's own plugin tools      | `java build/jenesis/Make.java`    |
| 75 | [`gradle-plugin`](demo-75-gradle-plugin/README.md)                | Build a Gradle plugin and stage the marker its ID is resolved by             | `java build/jenesis/Make.java stage` |
| 76 | [`code-signing`](demo-76-code-signing/README.md)                  | Sign the produced jar with `jarsigner`, keyed by the environment             | `java build/Demo.java`            |
| 77 | [`export`](demo-77-export/README.md)                              | Install a build into the local repositories, for other projects to require   | `java build/jenesis/Make.java export`|
| 78 | [`publishing`](demo-78-publishing/README.md)                      | Assemble a Maven Central ready bundle and resolve it back                    | `java build/Demo.java`            |
| 79 | [`credential-exchange`](demo-79-credential-exchange/README.md)    | Sign a CI job in to a repository or cache server without a stored secret     | `java build/Demo.java`            |
| 80 | [`module-convention`](demo-80-module-convention/README.md)        | Resolve your own modules from your own Maven repository                      | `java build/Demo.java`            |
| 81 | [`discovery-module`](demo-81-discovery-module/README.md)          | Resolve a module by what its domain says it is published as                  | `java build/jenesis/Execute.java` |
| 82 | [`discovery-maven`](demo-82-discovery-maven/README.md)            | The same for a Maven dependency, from a release or a Maven repository        | `java build/jenesis/Execute.java` |
| 83 | [`jpx`](demo-83-jpx/README.md)                                    | Run a released program, or a single source file, without building anything   | `java build/Demo.java`            |
| 84 | [`tools-api`](demo-84-tools-api/README.md)                        | Run a build, or a published program, inside another program's JVM            | `java build/Demo.java`            |
| 85 | [`jbang`](demo-85-jbang/README.md)                                | A build written as a JBang script, on the engine of its checkout             | `jbang build/Demo.java`           |

## 1. A single Maven project - [`java-pom`](demo-01-java-pom/README.md)

Start here. `java-pom` is the smallest real build: a `pom.xml` and one Java source
that uses `org.apache.commons.lang3.StringUtils`. A `pom.xml` at the root is all
Jenesis needs to know what kind of project this is, so there is no build script.
Running it resolves `commons-lang3` from Maven Central (or from your `~/.m2`) and
compiles against it.

Two ideas every later demo builds on:

- **You declare the project, not the build.** The descriptor you already have
  decides the shape of the build; nothing about the toolchain is configured by
  hand.
- **Pinning.** `java build/jenesis/Make.java pin` records each resolved
  dependency, with the `SHA-256` of the bytes it was served, into the POM's
  `<dependencyManagement>` block. Later builds verify every download against it.
  This demo ships already pinned.

## 2. The same project as a module - [`java-modular`](demo-02-java-modular/README.md)

`java-modular` is the same one-class project with `sources/module-info.java` as
its only descriptor and no `pom.xml`. A `requires org.slf4j` is what drives
resolution, and the build emits both a modular jar and a generated `pom.xml`, so
the artifact is consumable either way.

Pins live in the module declaration instead of a POM, as Javadoc tags:

    @jenesis.pin org.slf4j 2.0.16
    @jenesis.pin org.slf4j/slf4j-api 2.0.16 SHA-256/...

A pin token reads by its slash count: a bare token is a Java module name, one
slash is a Maven `<groupId>/<artifactId>`, and the fully explicit form is
`<group>/<repository>/<coordinate>`. `pin` writes all of them for you.

`stage` lays the output out as both a module repository and a Maven repository,
and `export` publishes them into your local repositories.

## 3. Many modules at once - [`java-pom-multi`](demo-03-java-pom-multi/README.md), [`java-modular-multi`](demo-04-java-modular-multi/README.md)

Point Jenesis at the root of a multi-module project and it finds the modules,
orders them, and lets them depend on one another with no wiring.
`java-pom-multi` is a Maven aggregator over a `greeter` library and an `app` that
depends on it and on external `commons-lang3`. `java-modular-multi` is the modular
twin, where `app` requires the sibling `demo.greeter` and the external
`org.slf4j`. Pinning records the external dependencies; a sibling has no
published version to pin against. The Maven project also carries a `bom` module
of `pom` packaging, whose `<dependencyManagement>` names both modules: it compiles
nothing and is staged as its POM alone, a bill of materials beside the jars.

Both demos also run tests. In the Maven project the `greeter` module adds a
`<testSourceDirectory>` and a test-scoped JUnit dependency; in the modular one a
separate `greeter-test` module is marked `@jenesis.test demo.greeter`. Either way
the test engine is detected from the resolved jars and the tests run as part of
the build.

Build one module rather than all of them by naming it, and write the project
files your editor reads with `ide`:

    java build/jenesis/Make.java +greeter
    java build/jenesis/Make.java ide

`ide` writes one IDE module per Maven module, its tests among its test sources and
the libraries only they need in the test scope. Where a module's folder is its
source folder, as in a `module-info.java` build, the `.iml`, `.project` and
`.classpath` files land there, and the build leaves them out of the jar.

## 4. Maven 4's POM model - [`java-pom-model-4-1-0`](demo-05-java-pom-model-4-1-0/README.md)

The project of `java-pom-multi`, written in POM model 4.1.0: the aggregator lists
`<subprojects>`, each subproject names its parent as `<parent/>` and inherits its
groupId and version from the POM above, a dependency on a sibling names no version,
and the source folders are `<build><sources>`. Jenesis reads it as it reads the 4.0.0
model and publishes the 4.0.0 model, with every inferred version written out.

## 5. What a build costs to start - [`startup`](demo-06-startup/README.md)

`startup` is a timing exercise rather than a feature. It builds an ordinary
project and reports what the build costs: roughly 3.6 seconds for a build that
runs once, and 0.8 for a repeat.

A reused JVM shaves the compile time on top of that, and is off by default:

    java -Djenesis.make.mode=daemon build/jenesis/Make.java
    java build/jenesis/Make.java --stop

The daemon is worth reaching for on a project with several modules to compile,
and worth nothing on a small one. It serves one project at a time, and only
`-Djenesis.*` flags travel with a call - change the build sources, the
environment or the JVM arguments and the daemon is replaced.

The installed `jenesis` command can start from an ahead-of-time cache of the
engine instead, trained by the first build and read by every later one, with no
process kept between builds:

    jenesis.make.mode=aot

## 6. The JDK a build runs on - [`toolchain`](demo-07-toolchain/README.md)

`toolchain` makes the JDK a build runs on part of the project. Its
`jenesis.properties` names one:

    jenesis.toolchain.version=25

`Make` and `Execute` check the JVM they were started on before anything else.
When it matches, nothing changes; when it does not, they find a matching JDK
among those already installed and run themselves again on it, with the same
selectors and `-Djenesis.*` properties. A version is matched as a prefix plus
words the JDK has to answer to, taken from the vendor and version it records:
`25-temurin`, `25-zulu`, `26-ea`. No JDK is ever installed for you, and where to
look is yours alone to say - `jenesis.toolchain.searchpath` defaults to the
operating system's usual JDK folders and is accepted only from the command line
or `~/.jenesis/jenesis.properties`, never from a project's own files.

## 7. Build profiles - [`profiles`](demo-08-profiles/README.md)

A profile is a `*.properties` file at the project root that switches a set of
properties on together:

    java -Djenesis.make.profiles=release build/jenesis/Make.java

The demo's `release` profile turns on source jars and chains to a `supply-chain`
profile that enforces strict pinning, so one switch produces a hardened
publication build. Profiles compose, because a profile may name further profiles;
everything a profile sets is a default, so the command line always wins. The
always-loaded base is an optional `jenesis.properties` beside it.

## 8. Packaging a runnable application - [`java-pom-executable`](demo-09-java-pom-executable/README.md), [`java-modular-executable`](demo-10-java-modular-executable/README.md), [`bundle`](demo-11-bundle/README.md)

A module that declares an entry point can be packaged into a self-contained
application image. The entry point is declared where the descriptor already is:
an `@jenesis.main sample.Sample` tag on `module-info.java`, or a `<mainClass>`
property in the POM. A module without one is not packaged.

Packaging is turned on by a `packaging.properties` file in the configuration
location - a module's `META-INF/build.jenesis/` folder, its `build.jenesis/`
folder, or the project root. Its keys are the packaging menu:

    jpackage=app-image   # a native application image; any jpackage --type values, comma-separated
    jmod=true            # a .jmod beside the modular jar
    jlink=true           # a runtime image trimmed to the module graph
    bundle=true          # a zip of jars to unpack onto a stock JRE
    launcher=true        # a single executable jar you run with java -jar
    docker=<base image>  # a Dockerfile and its build context
    docker.jpackage=deb  # ... that holds a jpackage app-image, deb or rpm instead of the jars

Both executable demos commit `jpackage=app-image` and run the packaged image with
the arguments you pass:

    java build/Demo.java ada lovelace

Each also ships `build/DemoNative.java`, which packages the platform's native
installer (`deb`/`rpm`, `exe`/`msi`, `dmg`/`pkg`) instead, and
`build/DemoLauncher.java`, which builds the single executable jar and runs it.
The installer needs the platform's packaging tools on the `PATH`, so it is a
local exercise. `bundle` unpacks the `bundle.zip` its own build wrote and runs it
on a stock JRE, and the `docker` profile stages a build context you hand to
Docker yourself:

    java -Djenesis.make.profiles=docker build/jenesis/Make.java stage
    docker build -t sample target/stage/docker/output/module

The modular demo's `container` profile adds `docker.jpackage=app-image`, so the image
is the jpackage app-image with its own trimmed runtime on a base without Java. That
type is built for the image and staged only if `jpackage` lists it too.

Staged output lands beside the other staging trees: `stage/packages` for images,
`stage/runtime` for a `jlink` runtime, `stage/docker` for a build context.

## 9. A multi-release jar - [`java-multi-release`](demo-12-java-multi-release/README.md)

One artifact can hold version-specific code. The module compiles at Java 21 with
an `@jenesis.release 21` tag, and one class has a Java 25 replacement under
`sources/META-INF/versions/25/`. The build compiles the overlay separately and
marks the jar `Multi-Release: true`, so the same jar prints the baseline line on
Java 21 and the override on Java 25:

    java build/jenesis/Execute.java

## 10. Configuring the Java compiler - [`javac-arguments`](demo-13-javac-arguments/README.md), [`annotations`](demo-14-annotations/README.md)

`javac-arguments` hands `javac` an extra flag without a build script. A
`process-javac.properties` file in a configuration location lists arguments for
the tool its name points at - here `-parameters`, so parameter names survive into
the bytecode, which the demo asserts by reflection. The same file name pattern
configures every external tool the build runs: `process-kotlinc.properties`,
`process-jlink.properties`, `process-jpackage.properties`, and so on. A profile's
file overrides a general one, and an empty file switches its arguments off.

`annotations` runs a Java annotation processor. It is named by a single tag on
the module declaration, by module name, just as `requires` names a dependency:

    @jenesis.plugin org.immutables.value

Processors are declared, never discovered: the same jar is also an ordinary
`requires static` dependency here, and deleting the `@jenesis.plugin` line stops
the processor from running even though the jar is still on the compile path. The
generic form is `@jenesis.plugin <repository>/<coordinate>`, and naming a
compiler first routes the plugin to that compiler instead.

## 11. A plugin inside the compiler - [`error-prone`](demo-15-error-prone/README.md)

Error Prone is a check that runs inside `javac` rather than beside it, so it sees
the same typed syntax tree the compiler does and reports through the compiler's
own diagnostics. It is declared with the same tag an annotation processor uses,
with the compiler named first:

    @jenesis.plugin javac maven/com.google.errorprone/error_prone_core

What turns it on are `javac`'s own options, in a `process-javac.properties` like
any other compiler option: `-Xplugin:ErrorProne` with the plugin's flags, the
compile policy and stop rule Error Prone requires, and the exports of the
compiler internals it reads. Those are `-J` options of the JVM that runs `javac`,
so `javac` runs in a JVM of its own. The README explains each line.

The demo promotes `ReferenceEquality` to an error and the build with the profile
holding those options fails on a `==` comparison of two strings; the build
without it compiles the same sources.

## 12. Preview features - [`java-preview`](demo-16-java-preview/README.md)

A module that uses a preview feature of Java 25 declares its release as
`@jenesis.release 25-preview`, or a POM sets `maven.compiler.enablePreview` beside
`maven.compiler.release`. It is compiled with the preview features enabled, and every
run of it enables them: the tests, `Execute`, a bundle, a `jpackage` image, and a runtime
image, whose own `java` enables them for good. A module
compiled against it declares the same release, and only a JDK 25 builds either.

## 13. Generating sources instead of writing them - [`data-formats`](demo-17-data-formats/README.md), [`service-contracts`](demo-18-service-contracts/README.md)

Not every source file is written by hand. `data-formats` builds three modules
from three inputs: an `order.xsd` through the JAXB binding compiler, a
`greeting.proto` through `protoc` and its gRPC plugin, and a `user.avsc` through
`avro-tools`. `service-contracts` does the same for the client side of a service:
a WSDL through `wsimport` and an OpenAPI document through the OpenAPI Generator.

Each generator is an official plugin the build resolves by itself, and runs in a
module where its `<tool>.properties` is found. The file binds the tool's input and
carries whatever else that tool needs to be told: `xjc.properties` names a package,
`protoc.properties` a protoc plugin.

The input goes under `META-INF/build.jenesis/` in the module's sources, where it
is an input to the build and nothing more - none of these jars carries the schema
it was built from. An input that *should* ship goes in a folder the binding names
instead, which is how `service-contracts` keeps its WSDL in the jar, where a
JAX-WS client reads it at run time.

Generated sources are compiled into the module as if you had written them, and
the linters and formatters read your own sources only. Each tool resolves in a
dependency group named after its plugin, as `wsimport:tool`, and is pinned separately from the module's own
dependencies, so upgrading a generator never moves the library the generated code
calls into.

## 14. Generating a parser - [`antlr`](demo-19-antlr/README.md)

`antlr` is the same three moves for a grammar: a `.g4` under the module's
`META-INF/build.jenesis/` folder, an `antlr.properties`
that binds it, and generated sources compiled into the module. What the file adds is
where the parser lands:

    package=demo.antlr.calc
    arguments=-visitor -no-listener

`package` is passed to ANTLR and also decides the directory it writes into, and
`arguments` goes to the tool verbatim. The module declares only the ANTLR
*runtime* the generated code calls into; the tool resolves in its own `antlr`
group, so upgrading the generator never moves the runtime.

    java build/jenesis/Execute.java "10 / 2 + 3 * 4"

## 15. Excluding a transitive dependency - [`maven-exclusions`](demo-20-maven-exclusions/README.md)

`maven-exclusions` declares Apache Commons Text but prunes its Commons Lang
transitive, and a test confirms the result. A POM states this with
`<exclusions>`; a module declaration states the same thing as a tag:

    @jenesis.exclude org.apache.commons.text org.apache.commons/commons-lang3

One line names the module the exclusion applies to and any number of
`<groupId>/<artifactId>` targets. As in Maven, it applies to the test path as
well as the main one, and the excluded artifact is absent from the generated POM
and from the bill of materials too, because the build never fetched it.

## 16. Bills of materials - [`bom`](demo-21-bom/README.md)

Where a `@jenesis.pin` tag pins one artifact, a bill of materials curates
versions for many. `bom` shows both forms:

    @jenesis.bom org.slf4j/slf4j-bom 2.0.16      # a Maven BOM, fetched and imported
    @jenesis.bom pin-lang3.properties            # a local file of versions and checksums

A Maven BOM is imported from its `dependencyManagement`; because POM bytes differ
between repositories the reference itself carries no hash, so `pin` records a
checksum for each artifact resolved through it. A local properties file carries
the version and the `SHA-256` for each entry itself, so nothing has to be pinned
beside it. BOM keys use the pin token grammar without the group; the group and an
optional platform guard sit on the declaration (`kotlin/pin-lang3.properties`).

A local `@jenesis.pin` overrides any BOM entry, the last declared BOM wins a
conflict, and either model satisfies `-Djenesis.dependency.pin=strict`.

## 17. Aliasing a plain library - [`module-alias`](demo-22-module-alias/README.md)

Plenty of libraries carry no module identity at all: no `module-info`, not even
an `Automatic-Module-Name`. `module-alias` gives one the name the project wants
to use:

    @jenesis.alias org.kohsuke.args4j args4j/args4j

The module then states `requires org.kohsuke.args4j` like any other dependency,
and can `opens` a package to it - which args4j needs, since it sets `@Option`
fields by reflection. The alias renames the resolved file rather than rewriting
it, so a pinned checksum keeps describing the same bytes.

    java build/jenesis/Execute.java -name Ada -shout

An alias makes a jar requirable, but only as an automatic module, and `jlink`
refuses those. A `modules.properties` file holding `mode=declared` closes that
gap: the resolved closure is rewritten into explicit named modules, and that
rewritten closure is what the compiler, the tests and the packaging all use, so a
module graph that does not hold together fails at compile time rather than first
in the shipped image. With `jlink=true` beside it, `java build/jenesis/Make.java
stage` links a runtime that runs the application with no class path.
`mode=synthetic` names a deep transitive nobody wants to name by hand, and
`mode=none` opts one module out of a project-wide file.

## 18. Choosing the pure modular layout - [`module-layout`](demo-23-module-layout/README.md)

A `module-info.java` with no `pom.xml` gives you a modular jar *and* a generated
POM. The pure modular layout instead resolves dependencies by Java module name
and emits the modular jar alone, so no Maven coordinate is involved anywhere.
Select it in a `jenesis.properties` file at the project root, which the launcher
reads before the build:

    jenesis.project.layout=modular

`stage` then produces `target/stage/modular` and no `target/stage/maven`. Reach
for this layout when your artifacts are consumed only as Java modules; keep the
default when you also need a POM. It is opt-in because every dependency has to
resolve as a named module.

## 19. Overriding a shaded module - [`module-override`](demo-24-module-override/README.md)

A package belongs to exactly one module, and a library that copies another
library's packages into its own jar breaks that rule for everyone downstream.
Tomcat Embed is the well-known case: it exports `jakarta.servlet` and
`jakarta.el` under its own module names, so a modular library that states
`requires jakarta.servlet` cannot share a module path with it.

One tag per module states the relationship:

    @jenesis.override jakarta.servlet org.apache.tomcat.embed.core

A module of the required name is placed that holds no packages and reads the
carrier, and every artifact that would carry the packages twice is dropped. The
published descriptor still says `requires jakarta.servlet`, which is the point:
what you publish names the API rather than the server you happened to build
against.

## 20. Keeping a dependency private - [`module-layers`](demo-25-module-layers/README.md), [`module-layer-legacy`](demo-26-module-layer-legacy/README.md)

A module path holds one module per name, so a library that needs a different
version of some dependency than its consumer has nowhere to put it. Rather than
relocate packages, declare a layer on the library that needs the isolation:

    @jenesis.layer render api demo.layers.spi
    @jenesis.layer render provider demo.layers.impl

The `api` line names the one module the library shares with its layer; the
`provider` line names what the layer holds, resolved in a dependency group of its
own. The consumer declares nothing: the declaration travels in the library's jar,
and any build that resolves that jar reconstructs the layer from it. Layers nest,
and a `@jenesis.test` module gets its layers the same way a deployment does.

What crosses the boundary is the API module, so a dependency whose types your API
module exposes cannot be isolated behind it - the build says so rather than
leaving it to a `LinkageError`.

`module-layer-legacy` applies the same mechanism to a tree of jars that name
themselves nowhere: one `@jenesis.alias` names the jar the code calls, and the
rest is read through the layer's own class path.

## 21. A modular jar on the class path - [`class-path`](demo-27-class-path/README.md)

A module declares its services in `module-info.java`, which a class-path
`ServiceLoader` never reads. An empty `classpath.properties` in a configuration
folder makes the build write a `META-INF/services/<service>` file for each
`provides` clause, so the same jar works on either path. A module that grants
native access to itself also gets the `Enable-Native-Access` manifest attribute
that `java -jar` reads.

## 22. Selecting a dependency variant - [`platform-guard`](demo-28-platform-guard/README.md), [`platform-guard-pom`](demo-29-platform-guard-pom/README.md)

Some artifacts publish several variants under one coordinate, told apart by a
Maven classifier, and which one you want usually depends on the machine. Both
halves live in the pin: the classifier in its value, and a guard at the end of
the line, matched against the platform the build runs on - the detected operating
system and chipset, plus any token a `-Djenesis.platform.<token>=true` flag adds:

    @jenesis.pin mutiny.zero 1.1.1 SHA-256/2ba03737...
    @jenesis.pin mutiny.zero :jdk-flow:0.4.3 SHA-256/0556f076... (legacy)

The most specific match wins and the unguarded line is the fallback, so every
variant stays committed with its own checksum and the build stays reproducible on
every machine. A real project guards with `(windows)` or `(macos,aarch64)`; this
demo uses a neutral `legacy` token so the effect is visible anywhere:

    java -Djenesis.platform.legacy=true build/jenesis/Execute.java

`platform-guard-pom` shows the identical guards in a `pom.xml`, inside its
`<!--jenesis.pin ... -->` comment block. Re-pinning refreshes only the line that
matched the local platform and leaves the others untouched.

## 23. Pinning a dependency - [`pinning`](demo-30-pinning/README.md)

A pin records the version of a dependency and the `SHA-256` of the bytes that
version served, so a pinned project resolves the same closure on every machine
and fails if a repository serves something else. `pinning` ships three small
projects, each wrong in a different way: one is pinned and builds, one carries a
version but no checksum, and one carries a checksum that does not match.

The unpinned project builds by default and fails under strict pinning, which is
the mode a hardened build wants:

    java -Djenesis.dependency.pin=strict build/jenesis/Make.java

The tampered one fails either way, because every download is compared against its
pin. You never write these lines by hand - `java build/jenesis/Make.java pin`
records what it resolved, and `-Djenesis.dependency.pin=ignore` before a `pin` run
is how a project deliberately moves to newer versions.

## 24. Who produced the bytes - [`openpgp`](demo-31-openpgp/README.md)

A checksum proves a dependency has not changed since you vetted it, not that what
you vetted was genuine. Name the OpenPGP key that signs a coordinate and the
build checks the signature published beside each artifact:

    @jenesis.signature OpenPGP/BE685132AFD2740D9095F9040CC0B712FEE75827 org.assertj/*

`openpgp` verifies a real dependency against the key AssertJ really signs with:
the right fingerprint passes, a rotated one is blocked even though the published
signature is perfectly valid, and a `signature-<name>.properties` file is the
shape a project uses to vet a key once and share it between modules. Strict
verification adds one more rule - every dependency needs a declared key:

    java -Djenesis.dependency.signature=strict build/jenesis/Make.java

The line carries no version, so vetting a key once covers every future release
from it, where a checksum covers exactly one file. `gpgv` on the `PATH` does the
checking.

## 25. Signing without keeping a key - [`sigstore`](demo-32-sigstore/README.md)

The same question answered without anyone holding a key: the signer authenticates
to an identity provider, a short-lived certificate names that identity, and the
signature is recorded in a public log. `@jenesis.signature` therefore takes a
second form that names an identity rather than a fingerprint:

    @jenesis.signature Sigstore/github.com/sigstore/protobuf-specs dev.sigstore/*

The path narrows an owner and a repository, and stops before the tag a release
was built from, which moves with every version - so one line covers every future
release. Declaring another repository blocks the build even though the bundle it
finds is genuine. Nothing is installed and no key is fetched.

## 26. What every module has in common - [`module-defaults`](demo-33-module-defaults/README.md)

A build of many modules repeats the same tags in each `module-info.java`.
`module-defaults` names them once, in `jenesis.properties`:

    jenesis.project.release=21
    jenesis.dependency.boms=pin-stable.properties

Every module compiles for that release and resolves the versions of that file, unless
it declares its own: a `@jenesis.release` replaces the setting, and a `@jenesis.bom`
is imported after it, so that it wins. `jenesis.dependency.signatures` does the same
for `@jenesis.signature` lists. The demo's `next` profile names a newer release and
another file, which moves the whole build to both without a change to any module.

## 27. Software bill of materials - [`sbom`](demo-34-sbom/README.md)

Every build emits a CycloneDX bill of materials. An optional `sbom.properties`
picks the format, and `-Djenesis.sbom.cyclonedx=false` turns it off without a
file:

    format=json      # or xml, or none

It lands three ways: embedded in the jar under `META-INF/sbom/`, collected by
`stage` into `target/stage/reports/sbom/`, and attached beside the POM as
`<artifact>-<version>-cyclonedx.json`, so `export` publishes it with the release.

## 28. Licenses and known vulnerabilities - [`compliance`](demo-35-compliance/README.md), [`vulnerabilities`](demo-36-vulnerabilities/README.md)

Two gates over the dependencies you ship, each turned on by a file in the
configuration directory and each writing a report under `reports/compliance/`.

`compliance` is the license gate, enabled by a `licensing.properties`. Each
declared license is normalized to an SPDX id and category and checked against
your policy:

    allowed=permissive
    unknown=fail
    override.maven/org.example/widget=Apache-2.0

A dependency with no recognized license fails by default, since no license means
all rights reserved. The demo ships a permissive dependency and a GPL one, so a
permissive-only policy passes the first and fails the build on the second.

`vulnerabilities` is the known-vulnerability gate, enabled by a
`vulnerability.properties`. It asks the public OSV database about the resolved
coordinates, with no account and no key:

    severity=critical
    warn=false

The demo ships a deliberately vulnerable `log4j-core` 2.14.1, so the build fails
on Log4Shell. The query runs only when the file is present, so a build never
reaches OSV unless you ask it to.

## 29. The same bytes on every machine - [`reproducible`](demo-37-reproducible/README.md)

What you publish, anyone holding the sources should be able to build again and
get the same bytes. `reproducible` checks that by building twice: the second
build goes into a folder of its own and uses no build cache, and every step's
output is compared with the first build's.

    java -Djenesis.project.reproduce=target-reproduced build/jenesis/Make.java

A clean comparison prints a fingerprint of everything the build wrote, which two
machines can compare. A step that wrote something else from the same input is
named, before the steps it changed, without failing the build. Nothing has to be
configured for it; the one setting involved is the timestamp every archive entry
records, which you can point at something meaningful such as the time of the
release commit - and the fingerprint moves with it:

    jenesis.archive.timestamp=2026-09-01T12:00:00Z

## 30. Code quality for Java - [`java-quality`](demo-38-java-quality/README.md)

`java-quality` turns a set of tools on without a build script. Checkstyle and PMD
lint the sources and google-java-format verifies their layout, and SpotBugs and
forbiddenapis check the compiled classes, each switched on by a file in the
configuration folder - the tool's own file, as `pmd.xml`, or a `<tool>.properties`
naming it as `configuration=`, as `checkstyle.properties` names `checkstyle.xml`
beside a value of its own; a `jdeps.properties` and a `jdeprscan.properties`
check the classes for JDK internals and APIs scheduled for removal, and a `licenseheader.properties` holds the header
every source must start with. Each tool resolves in a group of its own, so its
dependencies never mix with yours; its `eclipse` profile formats with the Eclipse
plugin and an exported profile instead.

The linters report; the formatter fails the build when a source is not already
formatted, and one switch flips it to rewriting in place:

    java -Djenesis.format.rewrite=true build/jenesis/Make.java

Its `openrewrite` profile runs OpenRewrite before the formatter: a `rewrite.yml`
switches it on and declares the recipes that run, and the same switch applies what
they would change. Where a `<tool>.properties` is found, it alone decides, and the
tool's conventional file is read only as its `configuration=` names it.

## 31. The framework that runs the tests - [`test-framework`](demo-39-test-framework/README.md)

Which framework a module's tests are written against follows from what it
resolves - the Jupiter API marks the JUnit Platform, `junit` marks JUnit 4,
`org.testng` marks TestNG - and whatever that framework needs but the module
does not carry is resolved for it: the engine, the console runner, and the
vintage engine where a JUnit 4 jar shares the path.

The demo's test module requires one migration-support module and no engine at
all, yet its Jupiter test and its JUnit 4 test both run. Nothing is resolved
that the module already requires, so naming an engine yourself is what the build
uses.

Where a project would rather say it outright, a `test.properties` in the
module's configuration location names the framework:

    framework=junit-platform      # or junit4, or testng

The demo ships that file under a profile, so both paths stay runnable:

    java -Djenesis.make.profiles=explicit build/jenesis/Make.java

## 32. Which tests run - [`test-selection`](demo-40-test-selection/README.md), [`test-runs`](demo-41-test-runs/README.md)

`test-selection` re-runs only the test classes a change can reach, which is worth
having in a watch loop and not in continuous integration, runs them first
ahead of the rest with `prioritized`, and runs the classes that failed last
first with `failedfirst`, or only those with `failed`:

    java -Djenesis.test.mode=incremental -Djenesis.project.watch=true build/jenesis/Make.java

`test-runs` runs more tests rather than fewer. A module runs the tests it
compiles, and also those of a dependency its `test.properties` names:

    scan=demo.suite

The scanned jar's test classes are chosen by the same naming rules and filters
as the module's own, and a change to the jar re-runs them. That runs a test
suite shipped in a jar, and it is how the same tests run twice with other JVM
flags: `fast` and `slow` both scan `suite`, each with a `process-test.properties`
of its own. A second run is a module, selected, cached and reported on its own.
A `pom.xml` build names the scanned dependency in the same `scan` key, as
`<groupId>/<artifactId>`, which the demo's `maven/` folder shows.

## 33. What the tests are worth - [`code-coverage`](demo-42-code-coverage/README.md), [`pitest`](demo-43-pitest/README.md)

`code-coverage` records which lines the tests exercise and renders an HTML and
XML report, from the JaCoCo plugin, which a `jacoco.properties` in the
configuration folder switches on. A `jfr.properties`, under a profile, records
the tests' JVM with Java Flight Recorder in the same place. Neither needs
anything in the sources.

`pitest` measures what the tests actually check rather than what they touch:
with the PIT plugin, which a `pitest.properties` switches on, PIT seeds faults
into the code, re-runs the tests against each one, and reports which survived.
A surviving mutant is behaviour no test pins down.

## 34. Benchmarks and concurrency - [`jmh`](demo-44-jmh/README.md), [`jcstress`](demo-45-jcstress/README.md)

`jmh` builds and runs a benchmark. The harness is generated by an annotation
processor, `@jenesis.alias` gives `jmh-core` the module name it does not ship,
and `@jenesis.main` runs it:

    java build/jenesis/Execute.java

`jcstress` does the same for concurrency stress tests, which show what two
threads can observe of each other. Its processor ships in `jcstress-core`, and
the `pom.xml` names that jar again with the type `processor`. jcstress starts
JVMs of its own and hands them its class path, so the demo is a project without
a module that runs from the class path, and its arguments go to jcstress:

    java build/jenesis/Execute.java -m quick -r target/jcstress

An outcome the test marks as forbidden fails the run with exit code 1.

## 35. Guarding a published API - [`api-compatibility`](demo-46-api-compatibility/README.md)

japicmp, switched on by an empty `japicmp.properties`, makes the build compare the
bytecode of the jar it
produced against the bytecode of the last release of the same coordinate - which
is what a caller actually linked against. With no `baseline` key the coordinate
is this module's own at `RELEASE`, so every build measures the change you are
about to publish against the release before it, with nothing to re-point by hand.
A `baseline=` key names another coordinate instead.

The check writes `reports/japicmp/japicmp-report.xml` and keeps the build green;
four `error-on-*` keys turn a finding into a failure:

    error-on-binary-incompatibility=true

The demo publishes its own previous release first, so it has something to compare
against. `-Djenesis.japicmp.artifact=false` is the opt-out.

A `revapi.properties` runs revapi against the same baseline, reporting every
difference from the severity it names in `reports/revapi/revapi.json`; the demo
asks for `severity=non-breaking`, so the added overload is reported as well.

## 36. Kotlin - [`kotlin`](demo-47-kotlin/README.md), [`kotlin-quality`](demo-48-kotlin-quality/README.md), [`kotlin-plugin`](demo-49-kotlin-plugin/README.md)

Other JVM languages need one line of `jenesis.plugins.properties` beyond their
sources, naming the plugin of the hook point `language` that compiles them:

    kotlin+language=build.jenesis.plugin.kotlin

`kotlin` is a module that mixes Java and Kotlin, and exports a package holding
only Kotlin, with a Kotlin class of its own for Java 25 below
`META-INF/versions/25/`. The Kotlin compiler is resolved and pinned in a `kotlin`
group of its own, so it never mixes with the project's own dependencies. With
`-Djenesis.project.documentation=true` Dokka documents the Kotlin sources, and the
lines of a `dokka.properties` set what the Dokka Gradle and Maven
plugins configure - the module name, source links, external links and the footer.

`kotlin-quality` lints with detekt and ktlint, switched on by the `detekt.yml` and
the `.editorconfig` of its configuration folder, with ktlint doubling as the formatter and sharing the
`-Djenesis.format.rewrite=true` switch. Its `ktfmt` profile formats with ktfmt
instead, whose `ktfmt.properties` names its style.

`kotlin-plugin` adds a compiler plugin, declared with the Kotlin plugin named first:

    @jenesis.plugin kotlin:tool maven/org.jetbrains.kotlin/kotlin-serialization-compiler-plugin

The kotlinx.serialization plugin then generates `Point.serializer()` for an
`@Serializable` data class; delete the line and the build fails.

## 37. Kotlin symbol processing - [`ksp`](demo-50-ksp/README.md)

The KSP plugin runs where its `ksp.properties` is found, and its processors
are named like a compiler plugin, in the group `ksp:processor`:

    <!--jenesis.plugin ksp:processor maven/com.squareup.moshi/moshi-kotlin-codegen-->

Moshi's code generator then writes `PointJsonAdapter` for the class annotated
`@JsonClass(generateAdapter = true)`, which compiles with the module's sources,
and the ProGuard rules it writes join the jar. Each line of `ksp.properties`
is an option for the processors.

Cross-cutting concepts
----------------------

A few things recur across the tour and are worth collecting in one place.

**Layouts.** The descriptor at the project root decides the build shape. A
`pom.xml` gives a classic jar plus that POM; a `module-info.java` with no POM
gives a modular jar plus a generated POM; `jenesis.project.layout=modular`
selects the pure modular layout, which resolves by module name and emits no POM.
A subtree rooted at a `.jenesis.skip` marker is left out of discovery.

**Goals.** `build` (the default) compiles, jars and tests; `pin` records resolved
versions and checksums back into the sources; `stage` lays the artifacts out as
local Maven and module repositories, including what the transform plugins added;
`export` publishes them; `dependencies`
prints the resolved graph; `ide` writes IntelliJ, Eclipse and VS Code project
files; `configuration` prints every setting with the value in force.
`java build/jenesis/Execute.java` builds and then runs the entry point, with
`-Djenesis.execute.module` and `-Djenesis.execute.main` picking which one in
a multi-module build.

**Configuration locations.** A tool is switched on by its configuration file, and
the build looks for it in a module's `META-INF/build.jenesis/` folder, its
`build.jenesis/` folder, and the project-wide configuration directory - the
project root by default. A profile's copy of a file overrides a more general one,
and an empty file switches the tool off.

**Pins.** A pin lives in the sources: in a POM's `<dependencyManagement>` with
its checksum comment, or as a `@jenesis.pin <token> <version> [<algorithm>/<hex>]`
tag on a module declaration. The token reads by slash count: a bare name is a Java
module, one slash is a Maven `<groupId>/<artifactId>`, and more is the explicit
`<group>/<repository>/<coordinate>`. Every download is verified against its pin,
and `-Djenesis.dependency.pin=strict` refuses a dependency that has none. Every
demo here is committed pinned.

**Groups.** A group is the outermost isolation axis of a dependency. Your own
dependencies live in the `main` group; the tool a plugin resolves lives in a group
named after the plugin (`kotlin:tool`, `scala:tool`, `groovy:tool`, `antlr:tool`,
`jacoco:tool`, `japicmp:tool`), and the plugin's own jars in the group of its name,
so a tool's closure never mixes with the program's. `pin` writes each group
separately.

## 38. Scala - [`scala`](demo-51-scala/README.md), [`scala-quality`](demo-52-scala-quality/README.md)

Scala works the same way, named as `scala+language=build.jenesis.plugin.scala`: a
module that mixes Java and Scala exports a pure-Scala package, and the compiler is
pinned in a `scala` group. `scala-quality` lints with Scalastyle and scalafmt,
switched on by the `scalastyle-config.xml` and the `.scalafmt.conf` of its
configuration folder, with scalafmt doubling as the formatter.

## 39. Groovy - [`groovy`](demo-53-groovy/README.md), [`groovy-quality`](demo-54-groovy-quality/README.md)

Groovy follows the same pattern, named as `groovy+language=build.jenesis.plugin.groovy`,
with one restriction: an exported package needs at least one Java type in it, which
the demo's own README explains. The compiler is pinned in a `groovy` group.
`groovy-quality` lints with CodeNarc, switched on by the `codenarc.xml` of its
configuration folder; there is no Groovy formatter.

## 40. Clojure - [`clojure`](demo-55-clojure/README.md)

Clojure joins Kotlin, Scala and Groovy as an official plugin the build resolves by
itself, as `module/build.jenesis.plugin.clojure`, in every module that holds a
`.clj` source. The demo is a `pom.xml` project: `jenesis.maven.sources=clojure`
adds `src/main/clojure` beside `src/main/java`, and the plugin compiles the
namespace after `javac`, so it calls the module's Java type. It compiles with the
`org.clojure:clojure` the `pom.xml` declares, as classes compiled ahead of time are
tied to the Clojure that compiled them, and ships each source beside its classes.
`-Djenesis.clojure.language=false` leaves the plugin out.

## 41. Attaching Java agents - [`agents`](demo-56-agents/README.md)

Some libraries have to run as a `-javaagent` rather than be called through an
API. `@jenesis.attach` declares one next to the execution it belongs to:

    @jenesis.attach org.mockito
    @jenesis.attach io.opentelemetry.javaagent/opentelemetry-javaagent

The first sits beside the `@jenesis.test` tag, where Mockito is both a test
dependency and an agent - one resolved file in both roles. The second sits beside
`@jenesis.main`: the OpenTelemetry agent is required by nothing and compiled
against nothing, and is attached only to the run of the entry point. The token
follows the pin grammar without a version, anything after it is the agent's own
option string, and the jar must carry a `Premain-Class`. A `pom.xml` project
declares the same in a `<!--jenesis.attach ... -->` comment block.

## 42. Granting native access - [`native-access`](demo-57-native-access/README.md)

Calling native code through the foreign function API or JNI needs
`--enable-native-access`, and whether a program calls it is decided by the
module that uses the native API, not by the library that offers it. That module
names the module needing access, and the name is recorded in its jar:

    @jenesis.native demo.natives.text

A declaration grants access only to the runs of the module that makes it - its
tests, `Execute` and what it packages - and is never inherited, so an
application that runs such a module names the same module again.
`jenesis.dependency.native=warn` reports a name the running module does not
grant, and `strict` fails the build on it. A `pom.xml` project declares the same
in a `<!--jenesis.native ... -->` comment block.

## 43. Native access in a layer - [`native-access-layer`](demo-58-native-access-layer/README.md)

A library that keeps a module in a layer, as in `module-layers`, hides it from
the application that uses the library. When that module needs native access, the
library passes its own native access on to it:

    @jenesis.layer strings native demo.strings.text

and the application grants access to the library alone, as it would a library
that had shaded the module. `jenesis.dependency.native` asks for the library,
never for the module in its layer.

## 44. Ahead-of-time native image - [`native-image`](demo-59-native-image/README.md)

Where `jpackage` bundles your bytecode with a trimmed JVM, GraalVM
`native-image` compiles the program and the runtime it touches into a single
machine-code binary. It is one key in `packaging.properties`:

    native=true

`native-image` is located through `GRAALVM_HOME`, the running JDK, then the
`PATH`, so the build runs on a GraalVM JDK or with `GRAALVM_HOME` pointed at one.
Because the compiler only sees code reached statically, anything dynamic needs
reachability metadata: the demo's `graal.properties` records it during the test
run and the image build picks it up, so one build produces a working binary with
nothing committed in between. Committing the metadata under
`sources/META-INF/native-image/` stays the way to vet exactly what a published
artifact bakes in. `stage` collects the executable into `stage/native/output/`.

Native image is an alternative to `jpackage`, not a successor: `jpackage` for a
faithful bundle of the JVM you tested against, native image when startup and
footprint dominate. It needs GraalVM, so it is a local exercise.

## 45. A shared build cache - [`build-cache`](demo-60-build-cache/README.md)

Every build is already incremental under `target/`. A shared cache outside
`target/` goes one step further and hands a step its finished output instead of
running it, so a colleague, another checkout or a CI workspace reuses what was
built once:

    java -Djenesis.project.cache build/jenesis/Make.java            # a project-local folder
    java -Djenesis.cache.uri=file:///srv/jenesis build/jenesis/Make.java
    java -Djenesis.cache.uri=https://cache.example.com build/jenesis/Make.java

The demo makes the effect visible by bootstrapping the cache and then forcing a
full rebuild, which is served from it:

    java -Djenesis.project.cache -Djenesis.executor.rebuild=true build/jenesis/Make.java

An optional `cache.properties` at the cache root caps and prunes it (`steps`,
`versions`, `size` with `lru` eviction, `compressed`, and `read`/`write`
toggles - `write=false` for a read-only consumer).

## 46. Confining the build with Docker - [`docker-isolation`](demo-61-docker-isolation/README.md)

A build runs your tests and whatever they pull in, and the artifact it produces
has a `main` that runs later - all with your rights. This demo's test and its
`main` both read a secret file and a secret environment variable and then
overwrite the file. Run on the host, both reach the secrets; run confined,
neither does:

    java -Djenesis.project.docker=true build/jenesis/Make.java     # the build, tests included
    java -Djenesis.execute.docker=true build/jenesis/Execute.java  # the program

The local repositories are mounted read-only, so dependencies have to be cached
already and `export` does not work inside the container. It needs a Docker
daemon, so it is a local exercise.

## 47. Customizing the build - [`custom-assembler`](demo-62-custom-assembler/README.md), [`custom-jmod`](demo-63-custom-jmod/README.md)

The next demos open up the template, and each is launched with
`java build/Demo.java`. `custom-assembler` keeps the standard flow but wraps the
stock assembler in code, so every module's sources pass through a preprocessing
step before compile, jar and test run unchanged:

    Project.ofEnvironment(environment, Path.of("."))
            .assembler((descriptor, repositories, resolvers) -> stock
                    .apply(descriptor.sources("preprocess"), repositories, resolvers)
                    .nest(AssemblyDescriptor.BUILD, "", ...))

Any step that produces a `sources/` tree fits the same shape: template expansion,
code generation, license headers.

`custom-jmod` contributes an extra input rather than replacing anything. It turns
the stock `jmod`, `jlink` and `jpackage` steps on with a `packaging.properties`
and adds a step that emits a configuration directory, which travels with the jmod
into the linked runtime and into the packaged application, where the program
reads it back from its own `<java.home>/conf/` - content a jar cannot carry.

## 48. Plugins - [`internal-module`](demo-64-internal-module/README.md), [`external-module`](demo-65-external-module/README.md)

A plugin adds to the stock build without an entry point of its own. It is named in
one line of `jenesis.plugins.properties`, beside `jenesis.properties`, with the
module of the build it joins and where it comes from, and it runs in a module
only where `plugin-<name>.properties` is found:

    greeting+binary/generated=./plugin

`internal-module` compiles its plugin from a `plugin/` project of its own - a
build module loaded as a service, with a dependency of its own and a `.jenesis.skip`
marker that keeps it out of the host project's module discovery. The plugin
generates a class from the text its properties file configures.

`external-module` is identical except that the plugin is named by its module
name and resolved from a repository instead of compiled from source. Build logic
is just another module: written inline, loaded from source, or consumed as a
published one.

## 49. A plugin on a library's API - [`byte-buddy`](demo-66-byte-buddy/README.md)

The plugins of the `internal-module` demo write sources. A plugin of
`binary/transform` runs after the compilers instead and rewrites the classes they
wrote:

    enhance+binary/transform=./plugin

This one runs Byte Buddy's `Plugin.Engine` over the module's classes with two Byte
Buddy plugins, `ToStringPlugin` and one of the project's own that its properties
file configures, and hands the engine the jars the module compiles against as its
class path. What the plugin writes replaces the class of that name, and every
class it leaves alone reaches the jar as `javac` compiled it. Byte Buddy resolves
into the plugin's own module layer, and the application only compiles against its
annotations.

## 50. Plugins for the whole project - [`project-plugins`](demo-67-project-plugins/README.md)

The plugins of the `internal-module` demo join one module of the build. This demo
hooks plugins into the build of the whole project instead, one for each point:

    licence+preprocess=./licence
    notice+postprocess/transform=./notice
    audit+postprocess/inspect=./audit
    zip+package=./zip
    publish+export=./publish
    checksums+stage/transform=./checksums
    complete+stage/inspect=./complete
    lines+plugin=./lines

A preprocessor checks the project before any module is built, a transform adds
files to the modules - here a notice listing what each module includes, staged
beside its jar - and an inspection fails the build when the result is wrong. A
packager adds a package of its own beside the stock ones. A transform of `stage`
adds to the staged trees - here a checksum beside every file - which an inspection
of `stage` checks before an exporter or a releaser delivers them, and a plugin
under `plugin` runs only when it is named, as `plugin/lines`, without a build. The plugins of the whole project read their
values from `jenesis.plugins.arguments.properties`, and `pin` records their own
closures in `jenesis.plugins.pin.properties`.

## 51. Variants of a module's jar - [`classifiers`](demo-68-classifiers/README.md)

Some libraries publish more than one jar under their coordinate: the jar itself,
and variants told apart by a classifier that add what one platform needs, as
`maven-jar-plugin` `<classifier>` executions do. A module declares its variants
in a `classifiers.properties`, one line per classifier naming the folders whose
files the variant adds to the module's jar:

    platform-a=../variants/platform-a
    legacy=

Kept in a profile's folder, the file decides which variants a machine builds.
`stage` lays each out beside the jar, and a module of the same build selects one
with the classifier qualifier of a pin that `platform-guard` introduced,
`@jenesis.pin demo.natives :platform-a`; the variant then takes the jar's place on
every path the consumer is built and run with.

## 52. A C library beside the Java code - [`jni`](demo-69-jni/README.md)

A native method needs a JNI header to compile its C side against and a library
the module loads at run time. A plugin of the project at `binary/compiled` builds
both: it reuses the build's `javac` step, asked for the headers alone with
`new Javac(ProcessHandler.Factory.of()).headers(true)`, and then runs the
machine's C compiler over the sources bound to it, writing the library below
`classes/`, where it joins the module's jar:

    native/linux-amd64/libadder.so

The application grants itself native access with `@jenesis.native demo.adder`,
since loading a library is a restricted method. A library for several platforms
is built on each and published as a variant of the jar.

## 53. Driving the build without `Project` - [`custom-maven`](demo-70-custom-maven/README.md), [`custom-modular`](demo-71-custom-modular/README.md)

These two drive a multi-module build from a hand-written `build/Demo.java`, with
no layout and no goals, while reusing the whole standard toolchain:

    Environment environment = new Environment(Make.settings(Path.of(".")).keys());
    BuildExecutor root = BuildExecutor.Configuration.ofEnvironment(environment).of(Path.of("target"));
    root.addModule("maven", MavenProject.make(environment, Path.of("."), assembler));
    root.execute(args);

`custom-maven` does it for Maven modules, `custom-modular` for
`module-info.java` modules. The three-argument `make` discovers the modules and
supplies the defaults a normal build would configure.

## 54. Dropping the template entirely - [`custom-build`](demo-72-custom-build/README.md)

The last of the customization demos removes the template altogether and wires the
build by hand in one `main` method - no `pom.xml`, no `module-info.java`, just
the steps you add, including one that generates a source the compiler then picks
up. This is the escape hatch when a build needs something the templates do not
model:

    java build/Demo.java
    java -cp target/jar/output/artifacts/classes.jar sample.Sample

## 55. The project's own documents - [`asciidoctor`](demo-73-asciidoctor/README.md)

A project's manual is written beside its code and published with it. An
`asciidoctor.properties` in the configuration folder names the folder of AsciiDoc
documents as `documents=../docs`, and the build converts them once for the whole
project, after every module is built, and `stage` places them beside the modules:

    java build/jenesis/Make.java stage
    # target/stage/project/output/docs/index.html

Every `.adoc` file keeps its folder, a file whose name starts with `_` is only
included, and every other file is copied as it stands. The other lines of the file
set AsciiDoc attributes (`attribute.<name>=<value>`), the backend and the output
folder.

## 56. A Maven plugin - [`maven-plugin`](demo-74-maven-plugin/README.md)

A Maven plugin is a jar whose `META-INF/maven/plugin.xml` describes its mojos.
The module declares `maven-plugin-api` and `maven-plugin-annotations` in scope
`provided` and keeps the packaging `jar`, and a `mavenplugin.properties` in its
configuration folder has Maven's own plugin tools describe the compiled mojos,
taking the descriptions from their javadoc:

    java build/jenesis/Make.java
    # META-INF/maven/plugin.xml in the module's jar

The jar, staged, installs into a Maven repository as it stands, and Maven runs its
goals.

## 57. A Gradle plugin - [`gradle-plugin`](demo-75-gradle-plugin/README.md)

A Gradle plugin is a jar that names each plugin it implements in a
`META-INF/gradle-plugins/<id>.properties` among its resources, compiled against
the Gradle API in scope `provided`. A `gradleplugin.properties` in the
configuration folder stages, beside the jar, the marker that Gradle's `plugins`
block resolves the ID by:

    java build/jenesis/Make.java stage
    # target/stage/maven/output/demo/greet/demo.greet.gradle.plugin/1.0/demo.greet.gradle.plugin-1.0.pom

## 58. Signing the jar you publish - [`code-signing`](demo-76-code-signing/README.md)

Where `openpgp` and `sigstore` ask who produced the dependencies coming in,
`code-signing` answers the same question about what goes out, and answers it
inside the archive: `jarsigner` writes digests and a signature block into the jar
itself, which a JVM checks as it loads the classes.

Signing has no configuration file; it is named by `jenesis.jarsigner.*`
properties, which split between the project and the machine. The alias is usually
the project's own, while the store and its password differ between a laptop, a
release machine and a CI runner, so commit what the project knows - in a release
profile or in `~/.jenesis/jenesis.properties` - and pass the rest with `-D`:

    jenesis.jarsigner.alias=release
    jenesis.jarsigner.keystore=/keys/release.p12
    jenesis.jarsigner.storepass=env KEYSTORE_PASSWORD

Naming any of them says the project signs, so leaving the store, the alias or the
password location unnamed fails the build rather than shipping an unsigned jar.
The password is never a value: `storepass` takes `env <variable>` or
`file <path>`, and anything else is refused. The signed jar replaces the unsigned
one before the inventory, the staged repositories or a publication ever see it.

## 59. Requiring a build from another local project - [`export`](demo-77-export/README.md)

Before anything is published, `export` installs what `stage` laid out into this
machine's local repositories: the modular tree into `~/.jenesis`, the Maven tree
into `~/.m2/repository`. The demo exports one project and requires it from a
second one by module name alone, and points both local repositories at a
temporary folder with `jenesis.module.local` and `jenesis.maven.local` so your own
stay untouched. Because the Maven tree carries a generated POM, Maven, Gradle and
anything else that reads the local Maven repository consume the export too.

A project that sets no version exports an unversioned module, whose POM carries
`0-SNAPSHOT`. That serves two projects changing together, but it names no build in
particular, so strict pinning refuses it; exporting with `jenesis.project.version`
and pinning that version fixes the dependency. A consumer resolves again when what
it declares changes, not when a new export appears, so `jenesis.executor.rebuild`
is how it takes one.

## 60. Publishing to Maven Central - [`publishing`](demo-78-publishing/README.md)

Publishing is two jobs - produce a correct bundle and upload it - and Jenesis
does the first. A `module-info.java` plus a `project.properties` supply the
metadata Central demands (`name`, `description`, `url`, licenses, developers,
SCM), and `stage` writes the complete upload-ready bundle under
`target/stage/maven/output/`: the jar, the generated POM, `-sources.jar` and
`-javadoc.jar`. The demo then resolves that coordinate straight back out of the
staged tree to prove the bundle is complete, all offline.

The signed upload to Central is left to a release tool pointed at the staged
tree - which is how Jenesis itself releases - so the demo needs no credentials, no
key and no network. The JReleaser plugin adds that step to the `release` goal where
the configuration folder holds the project's `jreleaser.yml`, or a
`jreleaser.properties` naming it as `configuration=`, a rehearsal unless told otherwise, and is
how a release reaches Central. A Maven repository of your own
is reached by `release` itself once `jenesis.deploy.uri` names it, as
`maven-deploy-plugin` reaches one: every staged file with its checksums, the
`maven-metadata.xml` merged with the repository's, a SNAPSHOT under a unique
timestamped name. The demo releases into a small repository on this machine.

## 61. Signing in without a stored secret - [`credential-exchange`](demo-79-credential-exchange/README.md)

A CI job needs no stored token to reach a private repository or a cache server.
`-Djenesis.cache.exchange=/api/token` has the build post the identity token its CI
platform issues to that path on the cache server's own host, as OAuth 2.0 Token
Exchange (RFC 8693) lays it out, and send the short-lived token the server issues as
a bearer token; `jenesis.maven.exchange`, `jenesis.module.exchange`,
`jenesis.release.exchange` and `jenesis.deploy.exchange` do the same for the other
credentials. GitHub Actions is asked for the token under `id-token: write`, and
elsewhere `jenesis.exchange.identity` names the variable or file that holds it. A
server whose request differs is described by `encoding` and `parameters`, as JFrog
Artifactory is, and any other is asked by a helper program. The demo runs three
builds against a stand-in server that admits only a token it issued.

## 62. Your own modules from your own Maven repository - [`module-convention`](demo-80-module-convention/README.md)

`publishing` showed the coordinate a module is published under: the groupId from
the first two dotted segments of its name, the artifactId from the whole name.
`module-convention` reads that convention in the other direction, so a
`requires demo.convention.greeter` is served by
`demo.convention:demo.convention.greeter` out of whatever Maven repository you
deploy to - a team on its own Nexus, Artifactory or GitHub Packages keeps no
module registry and no coordinate mapping.

The demo publishes a library into a Maven repository under `target/` and builds
the consumer against it. A repository like that is named as the project's
`module` repository, in code or in the module repository chain, and how deep the
group reaches into the name is configuration too:

    jenesis.maven.segments=3

## 63. Asking a module's domain how it is published - [`discovery-module`](demo-81-discovery-module/README.md)

A module name is a reversed domain, and `discovery-module` lets that domain say how
the module is published. With discovery switched on, a `requires build.jenesis` is
first looked up in the file `jenesis.build` publishes at
`/.well-known/java-repository.properties`, which says where the module's files are
and which Maven artifact it is published as:

    jenesis.repository.discovery=true
    jenesis.maven.uri=
    jenesis.module.uri=

    module[build.jenesis]=https://github.com/jenesis/jenesis/releases/download/v{version}/{module}-{version}{-classifier}.{type}
    moduletomaven=build.jenesis:{module}

The demo builds with `jenesis.project.layout=modular`, which asks `module` first and
downloads the jar from the Jenesis release on GitHub, without a POM and without
Maven. A build that resolves modules through Maven asks `moduletomaven` first and
resolves the artifact as any Maven dependency, from where a `maven` key of the
same file names for the group - so a domain that publishes the file needs no
module repository. The demo empties `jenesis.maven.uri` and `jenesis.module.uri`,
which name no remote at all, so nothing but the domain answers and nothing falls
back. With the remotes in place, `<key>.since` and `<key>.suffixes` leave other
versions to them and a module whose domain publishes nothing resolves as before; the
pin still decides what is accepted.

## 64. The same for a Maven dependency - [`discovery-maven`](demo-82-discovery-maven/README.md)

A groupId is a reversed domain too, and `discovery-maven` resolves a `pom.xml`
dependency on Jenesis from the `maven` key beside the module's:

    maven[build.jenesis]=https://github.com/jenesis/jenesis/releases/download/v{version}/{artifactId}-{version}{-classifier}.{type}
    maven[build.jenesis].suffixes=none

Its location is a template of each file, as here, or the root of a traditional
Maven repository, whose metadata is merged with that of the Maven remotes. A file
the location does not hold is asked of the Maven remotes - here none, as the demo
names no remote either.

## 65. Running a released program - [`jpx`](demo-83-jpx/README.md)

Every demo so far built something. `jpx` builds nothing: it resolves a published
module or Maven artifact, installs its runtime closure once under
`~/.jenesis/jpx/`, and runs its entry point:

    jpx org.junit.platform.console@6.1.3 --version
    jpx org.junit.platform:junit-platform-console@6.1.3 --version

The first names a Java module, the second a Maven coordinate; a module name can
never contain a colon, so the grammar `<name>[@<version>][/<main-class>]` keeps
them apart with no flag. A module name is run on the module path, a coordinate on
the class path.

Naming a version and a digest makes the command reproducible, which is what makes
`jpx` usable in a pipeline rather than only at a prompt:

    jpx --hash=ed5600ef861c7e86cab68c134c6ca0cf org.junit.platform.console@6.1.3 --version

The digest covers every jar of the installation, so a jar swapped underneath an
existing installation is caught as readily as a tampered download. It is matched
as a prefix, with 32 hex characters the shortest accepted. Resolution reaches the
default repositories through your local `~/.jenesis/` and `~/.m2/`, and either can
be pointed at a mirror with `JENESIS_REPOSITORY_URI` and `MAVEN_REPOSITORY_URI`.

The demo runs those same commands from `java build/Demo.java`, with the
installation directed at its own `target/` so your home directory is left alone.

`jpx` also runs a source file, resolving every module that it, or a source file it
refers to, names in an `import module` declaration, which is all it takes to use a
library in a lesson, an exercise or a script:

    jpx Students.java ada alan

A `@jenesis.pin` line in the documentation comment of its `main` method fixes a
version, as it does in a `module-info.java`.

Two options make a program that is run again start faster. `--compile` keeps the
classes of a source file until it changes, and `--aot` has the JVM keep an
ahead-of-time cache of what the first run loaded, for a published program as well:

    jpx --compile Students.java ada alan
    jpx --aot org.junit.platform.console@6.1.3 --version

## 66. Running a build from another program - [`tools-api`](demo-84-tools-api/README.md)

A build does not have to be a process of its own. `build.jenesis` publishes three
`java.util.spi.ToolProvider` tools, named after the commands they answer to, so a
program that has the module on its path can run one in its own JVM:

    ToolProvider.findFirst("jenesis-make").orElseThrow()
            .run(out, err, "-Djenesis.project.version=1.0.0", "build");

The leading `-Djenesis.*` arguments configure that run and that run alone, the rest
is what the command line would take, and everything the tool prints arrives on the
writers you hand it. `jenesis-make` builds, `jenesis-exec` builds and then runs what
it built, and `jpx` runs a published program. A whole command line can come from a
file instead: `@<file>` stands for the arguments it holds, as it does for `javac` and
for the commands here. The demo builds the same project twice in one JVM with a
different version each time, runs the result, asks `jpx` for its help, and shows that
the JVM itself is left holding neither version.

Three settings cannot be honoured in-process, because they replace the process a
build runs in - naming another JDK with `jenesis.toolchain.version`, or a container
with `jenesis.project.docker` or `jenesis.execute.docker` - and each is refused by
name rather than ignored. Reach for the `jenesis` command there.

## 67. A build as a JBang script - [`jbang`](demo-85-jbang/README.md)

A build program can be a [JBang](https://www.jbang.dev) script, and a project of
your own then carries no `build/jenesis` folder: the first lines of its script name
the JDK and a released engine, which JBang resolves from Maven Central,

    //JAVA 25+
    //DEPS build.jenesis:build.jenesis:0.19.0

and its `main` builds the project with `new Make("build.jenesis.Project")`, as the
build programs of the earlier demos do. The demo's own `build/Demo.java` names the
engine of this repository instead, as every demo runs the sources it sits beside:

    //SOURCES ../../../sources/build/**/*.java

`jbang build/Demo.java` compiles those sources with the script, downloads a JDK
where the machine's own is older than 25, stages the module and runs it.

The repository's `jbang-catalog.json` offers the released commands the same way,
without a script: `jbang jenesis-make@jenesis/jenesis` builds the project in the
current folder, `jenesis-exec@jenesis/jenesis` builds and runs it, and
`jpx@jenesis/jenesis` runs a published program.
