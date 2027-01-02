jpx demo
========

Runs a **published** program without building anything: `jpx` resolves a released
module (or Maven artifact), installs its runtime dependency closure once, and
launches its entry point - an `npx` for the module path. The program here is the
JUnit Platform Console Launcher, asked for its `--version`, named twice: once by
its Java **module name** and once by its **Maven coordinate**. Both name a
version, and both are verified against the installation's SHA-256 before the JVM
starts. Two further runs exercise that hash: one supplies only the first 32 hex
characters of it, and one supplies a digest that does not match and is refused. A
fourth run **pins** instead of launching: it installs and verifies as the others
do, then prints the two commands the run stands for rather than starting it.

This is the only demo with nothing of its own to build. There is no `pom.xml`,
no `module-info.java` and no `sources/` folder: everything it runs was released by
somebody else, save for `Students.java` and the `Names.java` it uses, two source files
that `jpx` runs over the modules they import.

Build and run it
----------------

From this directory:

    java build/Demo.java

which prints, for each run, the command it stands for, where it installed, and
what it launched:

    jpx --hash=ed5600ef861c7e86cab68c134c6ca0cf3b5265e5f2697c16576281452aa1e2dd org.junit.platform.console@6.1.3 --version
      [verified] target/jpx/modular_to_maven/org.junit.platform.console@6.1.3 as org.junit.platform.console/org.junit.platform.console.ConsoleLauncher over 9 modules
    JUnit Platform Console Launcher 6.1.3
    JVM: 25.0.3 (Eclipse Adoptium OpenJDK 64-Bit Server VM 25.0.3+9-LTS)
    OS: Linux 7.0.0-28-generic amd64

    jpx --hash=ed5600ef861c7e86cab68c134c6ca0cf3b5265e5f2697c16576281452aa1e2dd org.junit.platform:junit-platform-console@6.1.3 --version
      [verified] target/jpx/maven/org.junit.platform--junit-platform-console@6.1.3 as org.junit.platform.console.ConsoleLauncher over 9 jars on the class path
    JUnit Platform Console Launcher 6.1.3
    JVM: 25.0.3 (Eclipse Adoptium OpenJDK 64-Bit Server VM 25.0.3+9-LTS)
    OS: Linux 7.0.0-28-generic amd64

    [... and the module name once more, with a 32-character prefix ...]

    jpx --pin --hash=ed5600ef861c7e86cab68c134c6ca0cf3b5265e5f2697c16576281452aa1e2dd org.junit.platform.console@6.1.3 --version
      [pinned]   jpx --hash=SHA-256/ed5600ef861c7e86cab68c134c6ca0cf3b5265e5f2697c16576281452aa1e2dd org.junit.platform.console@6.1.3 --version
      [expands]  /path/to/bin/java -p target/jpx/modular_to_maven/org.junit.platform.console@6.1.3/org.apiguardian.api-1.1.2.jar:...:target/jpx/modular_to_maven/org.junit.platform.console@6.1.3/org.opentest4j.reporting.tooling.spi-0.2.5.jar -m org.junit.platform.console/org.junit.platform.console.ConsoleLauncher --version

    jpx --hash=ed5600ef861c7e86cab68c134c6ca0cf3b5265e5f2697c16576281452ac0ffee org.junit.platform.console@6.1.3 --version
      [blocked]  Checksum mismatch for org.junit.platform.console@6.1.3: expected a digest starting with 9b60...c0ffee but computed 9b60...cfd3e8

The demo drives the `Jpx` API (`jpx.install(<target>).verify(<hash>).launch(...)`)
so it can install into its own `target/jpx/` folder and leave `~/.jenesis/jpx/`
untouched. That is why it names the whole record - storage folder, repositories,
resolvers, digest function and placement: the short constructor,
`new Jpx(PathPlacement.INFERRED)`, is the command line's and installs under the
home folder, so a folder of your own arrives together with the repositories and
resolvers that go with it. The command line does the same thing:

    java build/jenesis/Jpx.java \
        --hash=ed5600ef861c7e86cab68c134c6ca0cf3b5265e5f2697c16576281452aa1e2dd \
        org.junit.platform.console@6.1.3 --version

    java build/jenesis/Jpx.java \
        --hash=ed5600ef861c7e86cab68c134c6ca0cf3b5265e5f2697c16576281452aa1e2dd \
        org.junit.platform:junit-platform-console@6.1.3 --version

The two forms
-------------

The target grammar is `<name>[@<version>][/<main-class>]`, and the name decides
how it resolves:

1. **By module name** - `org.junit.platform.console@6.1.3`. The module repository
   is asked for that module's POM, and the dependency graph is read from Maven
   metadata, exactly as the `modular_to_maven` layout resolves a `requires`
   clause. Nothing about the artifact's Maven identity is spelled out.
2. **By Maven coordinate** - `org.junit.platform:junit-platform-console@6.1.3`.
   The `<groupId>:<artifactId>` pair is resolved directly. A Java module name can
   never contain a colon, so the two forms need no flag to tell them apart.

Both install the same nine jars and therefore the same checksum, which is the
point: naming the module and naming its coordinate are two spellings of one
artifact. They install side by side, under folders named for what was asked for
(`org.junit.platform.console@6.1.3` and
`org.junit.platform--junit-platform-console@6.1.3`), because the name is part of
what a run reproduces.

What the name also decides is how the program runs. A module name is run as a
module: every jar that describes one goes on the module path, and the entry point
starts as `-m org.junit.platform.console/...`, which is why the first run reports
nine modules. A coordinate names an artifact rather than a module, so the same
nine jars go on the class path in full and the main class is named directly -
`over 9 jars on the class path` in the second run.

Dropping `@6.1.3` from either form resolves the latest release instead - handy at
a prompt, but then neither the version nor the checksum is fixed, so this demo
names both.

Version and hash
----------------

Each installation is a flat folder of jars beside a `jpx.properties` descriptor:

    name=org.junit.platform.console
    version=6.1.3
    mainClass=org.junit.platform.console.ConsoleLauncher
    mainModule=org.junit.platform.console
    modulepath=org.apiguardian.api-1.1.2.jar,org.jspecify-1.0.0.jar,org.junit.platform.commons-6.1.3.jar,...
    checksum=SHA-256/ed5600ef861c7e86cab68c134c6ca0cf3b5265e5f2697c16576281452aa1e2dd

`--hash=<prefix>` recomputes that digest over every jar the descriptor lists -
each file's name and content hash, in sorted order - and refuses to launch on a
mismatch. It therefore covers the whole closure rather than one artifact, and it
is checked on every run, not only on the run that installed it, so a jar swapped
underneath an existing installation is caught too. The descriptor is written last,
so an interrupted download is recognized and redone, and concurrent installs of
one target coordinate through a file lock.

The value is matched as a **prefix**, which the demo's third run shows by passing
only `ed5600ef861c7e86cab68c134c6ca0cf` - the first 32 hex characters, which is
also the shortest accepted. Anything shorter is refused outright rather than
checked loosely: 32 hex characters is 128 bits, the floor at which a prefix still
pins the bytes. A leading `SHA-256/` is stripped, so the `checksum` line can be
pasted in verbatim. The last run supplies a full-length digest ending in
`c0ffee` instead of `cfd3e8` - the shape a transcription slip takes - and is
blocked before the JVM starts:

    Checksum mismatch for org.junit.platform.console@6.1.3: expected a digest
    starting with 9b60...c0ffee but computed 9b60...cfd3e8

Nothing about that failure depends on the version being wrong or the download
having gone astray: the same message is what a tampered jar produces, because the
check is over bytes rather than over names.

Pinning the run instead of making it
------------------------------------

`--pin` is the demo's fourth run. Everything a real run does still happens - the
target is resolved, the closure is installed, and `--hash` is checked - and only
the last step is replaced: two commands are printed and the JVM is never started.

    java build/jenesis/Jpx.java --pin org.junit.platform.console --version

The first line is the **jpx command that repeats this run**, written so it
reproduces. Whatever was typed, the printed form always names the version that
was resolved and always carries `--hash`, taken from the installation's own
`checksum` line, and it never carries `--pin` itself: the run above named no
version at all, and what comes back is

    jpx --hash=SHA-256/ed5600ef...aa1e2dd org.junit.platform.console@6.1.3 --version

which is the line to paste into a CI step, a README or a script. `--modular` and
`--docker` are carried through where they were given, because they change what
gets installed and where it runs.

That digest is never taken on trust. `--pin` verifies the installed jars before it
prints anything, against `--hash` where one was given and against the
installation's own `checksum` where none was, so a jar swapped underneath an
existing installation fails the pin rather than being pinned. A short prefix comes
back at full length: pass `--hash=ed5600ef861c7e86cab68c134c6ca0cf` and the printed
command carries all 64 characters.

The second line is the **java command that one expands to**: the JVM jpx itself
runs on, the module or class path with every jar named in full, whatever the
installation records in `javaOptions`, and the entry point as
`-m <module>/<main-class>` or as a bare class name. A real launch moves the two
long path options into a temporary argument file, which is deleted as the process
exits and would be useless in a printed line, so this form spells them out. Take
it where jpx should not sit in front of the program at all - a service unit, a
container image, a profiler's launch configuration. With `--docker`, this is the
`docker run` command, mounts and all.

Both are calls on the installation, one step short of the process:

    jpx.install(<target>).verify(<hash>).pinned(<arguments>)
    jpx.install(<target>).verify(<hash>).command(<arguments>)

Running a source file
---------------------

A target that ends in `.java` is a source file rather than a published module.
`Students.java` is a complete program of this kind - a compact source file, with
no class, no project and no build around it:

    import module tools.jackson.databind;

    record Student(String name, int grade) {
    }

    /**
     * Prints each named student as JSON.
     *
     * @jenesis.pin tools.jackson.databind 3.1.2
     * @jenesis.pin org.apache.commons.lang3 3.20.0
     */
    void main(String... names) {
        ObjectMapper mapper = new ObjectMapper();
        for (String name : names) {
            IO.println(mapper.writeValueAsString(new Student(Names.display(name), 1)));
        }
    }

It refers to a class in `Names.java`, which lies beside it and uses a library of its
own:

    import module org.apache.commons.lang3;

    class Names {

        static String display(String name) {
            return StringUtils.capitalize(name);
        }
    }

Only the program is named to run both:

    java build/jenesis/Jpx.java Students.java ada alan

    {"name":"Ada","grade":1}
    {"name":"Alan","grade":1}

The `import module` declarations are all that names the dependencies. `jpx` reads
those of the named file and of every source file it refers to, directly or through
another, resolves each module the JDK does not hold itself the way it resolves a
module name on its command line - so with everything that module requires in turn -
and starts `java Students.java` with the result on the module path. The compiling is
left to `java`, which keeps the class files in memory, so an error in the source reads
as it always does and nothing is written beside the file. A class with a `main` method
runs the same way.

A source file that the program does not refer to is not read, so a folder can hold many
programs without one resolving what another imports. Nor is an `import` of a single
class or package, which names no module: a program states what it depends on by `import
module` alone. A class that is only ever looked up by name, through reflection, is not
found either, and its module is imported by the file that looks it up.

Leave the pins away and the program still runs, on the latest release of each module.
What was resolved first is kept, for every program that imports the same modules, until
a pin asks for another version. A pin is the line a `module-info.java` would carry: a
module, its version and, where wanted, the checksum of its jar as `SHA-256/<hash>`. All
of them belong to the documentation comment of the `main` method that is run, those of
a module that only `Names.java` imports included, so that one place states what the
program runs on. A pin anywhere else is refused, and so is any other `@jenesis` tag, as
a program that needs one has outgrown a source file and is better declared as a module
of a project. The one exception is the `main` method of a file that is referred to: its
pins count when that file is run, and not here.

`--pin` and `--hash` work as they do for a module. As a program is its own record of
versions, `--pin` refuses one that leaves a module unpinned and prints the lines to
add:

    Students.java imports modules without a version, so that no command repeats
    this run - pin what they resolved to in the documentation comment of its main
    method:

    /**
     * @jenesis.pin tools.jackson.databind 3.3.1
     * @jenesis.pin org.apache.commons.lang3 3.22.0
     */

`--modular`, `--docker`, `--java` and `-J` apply unchanged.

Starting faster
---------------

A source file is read and compiled for every run. `--compile` keeps its classes, and
starts from them for as long as neither the sources, the resolved modules nor the JDK
change:

    java build/jenesis/Jpx.java --compile Students.java ada alan

An edit to `Students.java` or `Names.java`, or a new source file beside them, compiles
the program again and replaces what was kept.

`--aot` goes further and has the JVM keep an ahead-of-time cache of the classes the
program loads. The first run trains that cache and takes a moment longer for it; every
later one starts from it:

    java build/jenesis/Jpx.java --aot Students.java ada alan

It implies `--compile` for a source file, and applies to a published program as well,
named by its module or its coordinate:

    java build/jenesis/Jpx.java --aot org.junit.platform.console@6.1.3 --version

The cache holds what the first run loaded, so let that run do what the later ones will.
Another JDK, another `-J` option or an edited source file trains it anew. With
`--docker`, the program is trained in its container and never outside of it, into a
cache that only such runs use. `--hash` covers the installed jars and neither the kept
classes nor the cache.

Running it with java
--------------------

The jar of `jpx` is a Java agent as well. With it, `java` itself runs `Students.java`,
which it refuses otherwise, as it finds neither of the imported modules:

    java -javaagent:/path/to/build.jenesis.jar Students.java ada alan

    {"name":"Ada","grade":1}
    {"name":"Alan","grade":1}

An installed `jpx` keeps that jar in its `lib` folder. Name the option in
`JDK_JAVA_OPTIONS` and every source file runs this way, with nothing else to type:

    export JDK_JAVA_OPTIONS="-javaagent:/path/to/build.jenesis.jar"
    java Students.java ada alan

The agent resolves, pins and installs as `jpx` does and keeps the classes as `--compile`
does, but the program runs in the process of `java` rather than in a second one. It steps
in only where a source file imports a module that is missing: any other file, and any
other use of `java`, runs as if it was not there.

A file that lacks no module is therefore compiled by `java` for every run, as always. With
`compile` as its argument, the agent keeps the classes of such a file as well and starts
from them until it changes, which a small program gains the most from:

    java -javaagent:/path/to/build.jenesis.jar=compile Hello.java

What it cannot run as `java` does, a file with a class path for example, is left to `java`.

Three things differ from a run by `jpx`. The agent combines what it resolves with no
class or module path, so `-cp` and `-p` are refused. An option that the compiler needs as
well, as `--enable-preview`, is named on the command line and not in `JDK_JAVA_OPTIONS`.
And Windows does not tell a process its arguments, so a program that takes any is run with
`jpx` there; the agent says so rather than guessing where one argument ends. As the option
lets any source file that you run download what it imports, set it where you trust those
files.

Where it resolves from
----------------------

By default `jpx` reaches the same repositories the build does: the Jenesis module
repository at `https://repo.jenesis.build/` for module names, Maven Central for
coordinates, both fronted by the local exports in `~/.jenesis/` and by `~/.m2/`.
`JENESIS_REPOSITORY_URI` and `MAVEN_REPOSITORY_URI` (or
`-Djenesis.module.uri` / `-Djenesis.maven.uri`) redirect them at a mirror or an
internal repository.

Two further flags round it out, neither used here: `--modular` resolves purely
over module descriptors, walking `requires` clauses like the `modular` layout, and
runs the whole closure on the module path; `--docker[=<image>]` runs the launched
process in a container while resolution and installation stay on the host, so the
containerized run needs no network and no credentials.

A leading `-J` hands an option to the JVM that runs the program, as the JDK's own
launchers read it:

    java build/jenesis/Jpx.java -J-Xlog:gc org.junit.platform.console@6.1.3 --version

    [0.003s][info][gc] Using G1
    JUnit Platform Console Launcher 6.1.3

`--pin` keeps the option in both lines it prints. Run as a tool, through
`ToolProvider.findFirst("jpx")`, `jpx` refuses `-J`, as the JDK's own tools do.

