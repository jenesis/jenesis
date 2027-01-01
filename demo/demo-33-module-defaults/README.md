Module defaults demo
====================

Say once what every module of a build has in common. In a build of many modules, each
`module-info.java` tends to repeat the same two or three lines: the Java release, the
file of pinned versions and, where signatures are verified, the list of signers. Three
settings in `jenesis.properties` name them for all modules instead:

    jenesis.project.release=21
    jenesis.dependency.boms=pin-stable.properties
    jenesis.pin.file=build.jenesis/pin-stable.properties

The first two are the defaults of this demo; the third is where `pin` writes, as below.
`demo.text` and `demo.app` declare neither a release nor a version, although both require
`org.apache.commons.lang3`:

    /**
     * Capitalizes a name with a library whose version the project names.
     */
    module demo.text {
        requires org.apache.commons.lang3;

        exports text;
    }

Build it
--------

From this directory:

    java build/jenesis/Execute.java

The program prints what the build chose for it:

    Hello, Modules!
    app compiles for 21
    legacy compiles for 17
    commons-lang3 is 3.19.0

A module has the last word
--------------------------

A setting is a default, and what a module declares wins over it. `demo.legacy` has to run
on an older Java and says so itself, which is why it compiles for 17:

    /**
     * @jenesis.release 17
     */
    module demo.legacy { ... }

| Setting | Stands in for | Where a module has the tag |
| --- | --- | --- |
| `jenesis.project.release` | `@jenesis.release <release>` | the tag replaces the setting |
| `jenesis.dependency.boms` | `@jenesis.bom pin-<name>.properties` | both are imported, the module's last, so its versions win |
| `jenesis.dependency.signatures` | `@jenesis.signature signature-<name>.properties` | both are read |

A `@jenesis.pin` line wins over every bill of materials, whichever way it was imported. A file
written by `pin` knows a library by its module name and by its Maven coordinate, so a pin that
moves one names both, or the build stops and says that the two versions conflict:

    @jenesis.pin org.apache.commons.lang3 3.20.0
    @jenesis.pin org.apache.commons/commons-lang3 3.20.0

The two lists are comma-separated and name local files alone, `[<group>/]pin-<name>.properties`
and `[<group>/]signature-<name>.properties`, found where the tags find them, in
`build.jenesis/` by default. A bill of materials that is fetched from a repository keeps its
`@jenesis.bom` line, as that line is where `pin` records its version and checksum.

A `pom.xml` reads none of the three: it has a parent POM for the purpose, and Maven would not
see the setting.

Another profile, other defaults
-------------------------------

A profile replaces a setting for the whole build. `jenesis-next.properties` tries the next
Java release and the next version of the library, without a change to any module:

    jenesis.project.release=25
    jenesis.dependency.boms=pin-next.properties
    jenesis.pin.file=build.jenesis/pin-next.properties

    java -Djenesis.make.profiles=next build/jenesis/Execute.java

    Hello, Modules!
    app compiles for 25
    legacy compiles for 17
    commons-lang3 is 3.20.0

Refreshing the versions
-----------------------

`pin` writes the closure of every module to the file that `jenesis.pin.file` names, so each
profile keeps its own file and no `module-info.java` changes:

    java build/jenesis/Make.java pin
    java -Djenesis.make.profiles=next build/jenesis/Make.java pin

The first `pin` creates the file, so a project starts one by naming it in both settings.
Every other build refuses a file that does not exist, as it would resolve whatever versions
are the newest:

    java -Djenesis.dependency.boms=pin-first.properties -Djenesis.pin.file=build.jenesis/pin-first.properties build/jenesis/Make.java pin

These modules name no file, so that a profile can choose one. A project that needs no such
choice sets `jenesis.pin.bom` in place of both settings, and `pin` writes the
`@jenesis.bom` line into every module, as the demo of bills of materials describes.

The file holds one version of each library. Where two modules resolve one at different
versions, `pin` names both and changes nothing, until the modules agree on a version.

Without `jenesis.project.release`, `pin` would also write an `@jenesis.release` into every
module that declares none, naming the JDK the build runs on. The setting already answers for
them, so it leaves them as they are.

Both files carry checksums, so either build passes strict pinning:

    java -Djenesis.dependency.pin=strict build/jenesis/Make.java

Layout
------

    demo/demo-33-module-defaults
    |-- build/jenesis                    symlink to ../../../sources/build/jenesis
    |-- jenesis.properties               the defaults of every module
    |-- jenesis-next.properties          the profile that tries the next versions
    |-- build.jenesis
    |   |-- pin-stable.properties        commons-lang3 3.19.0
    |   `-- pin-next.properties          commons-lang3 3.20.0
    |-- app/sources                      demo.app, the program
    |-- text/sources                     demo.text, which names no version and no release
    `-- legacy/sources                   demo.legacy, which declares its own release
