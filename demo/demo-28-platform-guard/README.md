Platform guard demo
===================

Selects a dependency **variant**, and lets the machine decide which one. Some
artifacts publish several jars under one coordinate, told apart by a Maven
*classifier* - the same module name, different bytes - and a project often wants
a different one per operating system. Both halves live in the pin: the classifier
in its value, and a **guard** at the end of the line that says when the line
applies.

The module is built under Jenesis's pure `MODULAR` layout, selected by the
`jenesis.properties` (`jenesis.project.layout=modular`) in this directory.

Build and run it
----------------

From this directory:

    java build/jenesis/Execute.java

which resolves the unguarded fallback (the modern `mutiny.zero` 1.1.1) and prints:

    Selected variant: the modern mutiny.zero 1.1.1

Then select the guarded variant by adding the `legacy` platform token:

    java -Djenesis.platform.legacy=true build/jenesis/Execute.java

which resolves the classified `jdk-flow` variant of 0.4.3 instead and prints:

    Selected variant: the legacy jdk-flow variant of mutiny.zero 0.4.3

No `target/` cleanup is needed between the two runs: adding or dropping the flag
re-resolves exactly what it affects.

The pins
--------

    /**
     * @jenesis.pin mutiny.zero 1.1.1 SHA-256/2ba03737...
     * @jenesis.pin mutiny.zero :jdk-flow:0.4.3 SHA-256/0556f076... (legacy)
     */
    module demo.platform {
        requires mutiny.zero;
    }

A classifier is part of the pin *value*, with a leading-colon qualifier
`:<classifier>[:<version>]`, so the key stays the bare module name and the choice
applies wherever the module appears in the closure - only one variant of a module
name can be selected, as the module path allows only one module of a name. The
entry point proves the classified variant was resolved: the `jdk-flow` jar
requires nothing but `java.base`, while the default one requires
`org.reactivestreams`.

The active platform starts from the detected operating system and chipset (one of
`windows`/`linux`/`macos` plus one of `x86_64`/`aarch64`); a
`-Djenesis.platform.<token>=true` flag adds a token and a
`-Djenesis.platform.<token>=false` flag removes a detected one (so
`-Djenesis.platform.linux=false -Djenesis.platform.windows=true` cross-resolves a
Windows closure from a Linux host). A guard matches when all of its tokens are
contained in the active set; the most specific match (largest guard) wins, the
unguarded line is the fallback, equally specific distinct matches fail the build,
and an unmatched guard without a fallback leaves the module unpinned (which strict
pinning rejects).

A real OS-dependent project guards with platform tokens, one line per variant:

    @jenesis.pin org.openjfx.javafx.base :win:21.0.3 SHA-256/... (windows)
    @jenesis.pin org.openjfx.javafx.base :mac-aarch64:21.0.3 SHA-256/... (macos,aarch64)
    @jenesis.pin org.openjfx.javafx.base :linux:21.0.3 SHA-256/...

This demo deliberately guards with the neutral token `legacy` instead, so the
differential selection is observable and CI-testable on every machine: both
variants are pure Java, expose the same `java.util.concurrent.Flow` API, and
require nothing but `java.base`. The entry point tells them apart by the declared
module version (1.1.1 declares one, the `jdk-flow` jar does not). Because tokens
are free-form, the same mechanism covers custom build flavors (`fips`, `musl`)
beyond the OS and chipset defaults.

Reproducibility
---------------

Every variant stays committed in source with its own checksum, so the build is
reproducible from the repository alone on any platform: selection only decides
*which* committed, checksum-validated line applies. The `pin` goal applies the
same guard matching: it refreshes only the line that matched the local platform,
keeping its guard, and preserves every non-matching line byte-for-byte, since a
repin on one machine only observes the variant that machine selected. Keys
without guards are rewritten as usual.

A refreshed line keeps its classifier as well, in both modular layouts. To repin
the `legacy` variant under `MODULAR_TO_MAVEN`:

    java -Djenesis.project.layout=modular_to_maven -Djenesis.platform.legacy=true build/jenesis/Make.java pin

The guarded line still reads `mutiny.zero :jdk-flow:0.4.3`. This layout resolves
through Maven, so `pin` also adds a line for the Maven coordinate of the
classified jar and one for each POM it read.
