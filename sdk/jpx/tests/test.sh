#!/usr/bin/env bash
#
# Happy-path test for the POSIX jpx launcher (sdk/jpx/bin/jpx). Exercises the
# offline usage and validation paths, then installs and launches a sample tool
# from a file-backed Maven repository staged in a temporary directory, with the
# home redirected so the installation never touches the real ~/.jenesis/jpx.
# Exits 0 only when every check passes.
#
# Prerequisite: the SDK must have been staged before this script runs
# (the matching GitHub Actions job builds Jenesis with `stage` and copies
# the produced modular jar into sdk/jpx/lib).

set -eu

# This script lives at <repo>/sdk/jpx/tests/, so its parent is the SDK home.
SDK_HOME="$(cd "$(dirname "$0")/.." && pwd -P)"

MODULE_JAR=""
for candidate in "${SDK_HOME}/lib"/*.jar; do
    if [ -f "$candidate" ]; then
        MODULE_JAR="$candidate"
        break
    fi
done
if [ -z "$MODULE_JAR" ]; then
    echo "jpx-tests: no jar at ${SDK_HOME}/lib - stage the SDK first" >&2
    exit 1
fi

# The sample tool is compiled with the same Java the launcher resolves.
if [ -n "${JAVA_HOME:-}" ] && [ -x "${JAVA_HOME}/bin/javac" ]; then
    JAVAC="${JAVA_HOME}/bin/javac"
    JAR="${JAVA_HOME}/bin/jar"
else
    JAVAC="javac"
    JAR="jar"
fi

TMPDIR="$(mktemp -d)"
trap 'rm -rf "$TMPDIR"' EXIT

dump_and_fail() {
    echo "  fail: $1" >&2
    [ -n "${2:-}" ] && printf '%s\n' "$2" >&2
    exit 1
}

# [1/11] --help prints the usage and exits 0
echo "[1/11] jpx --help"
OUT="$("${SDK_HOME}/bin/jpx" --help 2>&1)" || dump_and_fail "jpx --help exited non-zero" "$OUT"
printf '%s' "$OUT" | grep -qF "Usage: jpx" || dump_and_fail "missing usage banner" "$OUT"
echo "  ok"

# [2/11] no target prints the usage and exits 64
echo "[2/11] jpx without a target"
set +e
OUT="$("${SDK_HOME}/bin/jpx" 2>&1)"
RC=$?
set -e
[ "$RC" = "64" ] || dump_and_fail "expected exit 64, got $RC" "$OUT"
printf '%s' "$OUT" | grep -qF "Usage: jpx" || dump_and_fail "missing usage banner" "$OUT"
echo "  ok"

# [3/11] an unknown option prints the usage and exits 64
echo "[3/11] jpx with an unknown option"
set +e
OUT="$("${SDK_HOME}/bin/jpx" --unknown target 2>&1)"
RC=$?
set -e
[ "$RC" = "64" ] || dump_and_fail "expected exit 64, got $RC" "$OUT"
printf '%s' "$OUT" | grep -qF "Unknown option: --unknown" || dump_and_fail "missing unknown-option line" "$OUT"
echo "  ok"

# [4/11] a malformed --hash is rejected before any resolution work
echo "[4/11] jpx with a malformed --hash"
set +e
OUT="$("${SDK_HOME}/bin/jpx" --hash=xyz target 2>&1)"
RC=$?
set -e
[ "$RC" != "0" ] || dump_and_fail "expected a validation failure" "$OUT"
printf '%s' "$OUT" | grep -qF "at least 32 hex characters" || dump_and_fail "missing checksum complaint" "$OUT"
echo "  ok"

# [5/11] install and launch a sample tool from a file-backed Maven repository;
# the redirected home deliberately has no .m2 repository, so the installation
# must succeed without a local Maven cache to materialize into.
echo "[5/11] jpx install and launch"
mkdir -p "$TMPDIR/src/exampletool" "$TMPDIR/classes" "$TMPDIR/home"
cat > "$TMPDIR/src/exampletool/Main.java" <<'SOURCE'
package exampletool;
public class Main {
    public static void main(String[] arguments) throws Exception {
        java.nio.file.Files.writeString(java.nio.file.Path.of(arguments[0]), "jpx-sdk-test");
        System.exit(7);
    }
}
SOURCE
"$JAVAC" -d "$TMPDIR/classes" "$TMPDIR/src/exampletool/Main.java"
REPO="$TMPDIR/repo/org/example/tool/1.0"
mkdir -p "$REPO"
"$JAR" --create --file "$REPO/tool-1.0.jar" --main-class exampletool.Main -C "$TMPDIR/classes" .
cat > "$REPO/tool-1.0.pom" <<'POM'
<project xmlns="http://maven.apache.org/POM/4.0.0">
    <groupId>org.example</groupId>
    <artifactId>tool</artifactId>
    <version>1.0</version>
</project>
POM
export JAVA_OPTS="-Duser.home=$TMPDIR/home -Djenesis.maven.uri=file://$TMPDIR/repo/"
set +e
"${SDK_HOME}/bin/jpx" org.example:tool@1.0 "$TMPDIR/marker.txt"
RC=$?
set -e
[ "$RC" = "7" ] || dump_and_fail "expected the tool's exit 7, got $RC"
[ "$(cat "$TMPDIR/marker.txt")" = "jpx-sdk-test" ] || dump_and_fail "marker file not written by the tool"
DESCRIPTOR="$TMPDIR/home/.jenesis/jpx/maven/org.example--tool@1.0/jpx.properties"
[ -f "$DESCRIPTOR" ] || dump_and_fail "no descriptor at $DESCRIPTOR"
grep -qF "classpath=org.example~tool~1.0.jar" "$DESCRIPTOR" || dump_and_fail "descriptor does not record the encoded coordinate" "$(cat "$DESCRIPTOR")"
echo "  ok"

# [6/11] --hash verifies the recorded checksum prefix and rejects a mismatch
echo "[6/11] jpx --hash verification"
CHECKSUM="$(sed -n 's/^checksum=SHA-256\///p' "$DESCRIPTOR")"
[ -n "$CHECKSUM" ] || dump_and_fail "no checksum recorded in $DESCRIPTOR"
set +e
"${SDK_HOME}/bin/jpx" --hash="$(printf '%.32s' "$CHECKSUM")" org.example:tool@1.0 "$TMPDIR/marker.txt"
RC=$?
set -e
[ "$RC" = "7" ] || dump_and_fail "expected the tool's exit 7 under --hash, got $RC"
set +e
OUT="$("${SDK_HOME}/bin/jpx" --hash=00000000000000000000000000000000 org.example:tool@1.0 "$TMPDIR/marker.txt" 2>&1)"
RC=$?
set -e
[ "$RC" != "0" ] || dump_and_fail "expected a checksum mismatch failure" "$OUT"
printf '%s' "$OUT" | grep -qF "Checksum mismatch" || dump_and_fail "missing mismatch message" "$OUT"
echo "  ok"

# [7/11] --pin prints the reproducible command instead of running the tool, filling
# in the version the target left out and the digest of what was installed
echo "[7/11] jpx --pin"
rm -f "$TMPDIR/marker.txt"
set +e
OUT="$("${SDK_HOME}/bin/jpx" --pin org.example:tool "$TMPDIR/marker.txt" 2>&1)"
RC=$?
set -e
[ "$RC" = "0" ] || dump_and_fail "expected --pin to exit 0, got $RC" "$OUT"
printf '%s\n' "$OUT" | head -1 | grep -qF "jpx --hash=SHA-256/${CHECKSUM} org.example:tool@1.0" \
    || dump_and_fail "the pinned command does not carry the digest and the resolved version" "$OUT"
printf '%s\n' "$OUT" | tail -1 | grep -qF "exampletool.Main" \
    || dump_and_fail "the expanded command does not name the main class" "$OUT"
[ ! -f "$TMPDIR/marker.txt" ] || dump_and_fail "--pin launched the tool" "$OUT"
echo "  ok"

# [8/11] jpx linked onto PATH, the way mise installs it, follows the link back to its
# installation, through a relative link as well as an absolute one
echo "[8/11] jpx through a linked command"
mkdir -p "$TMPDIR/links" "$TMPDIR/path"
ln -s "${SDK_HOME}/bin/jpx" "$TMPDIR/links/jpx"
ln -s ../links/jpx "$TMPDIR/path/jpx"
OUT="$("$TMPDIR/path/jpx" --help 2>&1)" || dump_and_fail "a linked jpx did not find its installation" "$OUT"
printf '%s' "$OUT" | grep -qF "Usage: jpx" || dump_and_fail "a linked jpx did not print the usage banner" "$OUT"
echo "  ok"

# [9/11] jpx-jdk is the SDK's jenesis-jdk under the jpx name, and jpx names it as the toolchain
# installer for its one run when SDKMAN or mise installed it, leaving a variable the user set,
# even an empty one, alone
echo "[9/11] jpx-jdk and the toolchain installer of an SDKMAN or mise install"
if [ -f "${SDK_HOME}/../jenesis/bin/jenesis-jdk" ]; then
    cmp -s "${SDK_HOME}/bin/jpx-jdk" "${SDK_HOME}/../jenesis/bin/jenesis-jdk" \
        || dump_and_fail "jpx-jdk differs from jenesis-jdk"
fi
set +e
OUT="$("${SDK_HOME}/bin/jpx-jdk" 025 2>&1)"
RC=$?
set -e
[ "$RC" = "64" ] || dump_and_fail "jpx-jdk did not refuse a malformed version, got $RC" "$OUT"
printf '%s' "$OUT" | grep -q "^jpx-jdk: " || dump_and_fail "jpx-jdk did not speak under its own name" "$OUT"
FAKE_JAVA="$TMPDIR/fake-java"
mkdir -p "$FAKE_JAVA/bin"
cat > "$FAKE_JAVA/bin/java" <<'EOL'
#!/bin/sh
if [ "$1" = "-version" ]; then
    echo 'openjdk version "25" 2025-09-16' >&2
else
    echo "installer=${JENESIS_TOOLCHAIN_INSTALLER-unset}"
fi
EOL
chmod +x "$FAKE_JAVA/bin/java"
CANDIDATE="$TMPDIR/sdkman-home/candidates/jpx/0.0.0"
MISE_INSTALL="$TMPDIR/mise-data/installs/jpx/0.0.0"
mkdir -p "$CANDIDATE" "$MISE_INSTALL"
cp -R "${SDK_HOME}/bin" "$CANDIDATE/bin"
cp -R "${SDK_HOME}/bin" "$MISE_INSTALL/bin"
CANDIDATE="$(cd "$CANDIDATE" && pwd -P)"
MISE_INSTALL="$(cd "$MISE_INSTALL" && pwd -P)"
OUT="$(unset JENESIS_TOOLCHAIN_INSTALLER; SDKMAN_DIR="$TMPDIR/sdkman-home" JAVA_HOME="$FAKE_JAVA" "$CANDIDATE/bin/jpx" 2>&1)"
[ "$OUT" = "installer=$CANDIDATE/bin/jpx-jdk" ] || dump_and_fail "jpx installed by SDKMAN did not name its jpx-jdk" "$OUT"
OUT="$(unset JENESIS_TOOLCHAIN_INSTALLER; MISE_DATA_DIR="$TMPDIR/mise-data" JAVA_HOME="$FAKE_JAVA" "$MISE_INSTALL/bin/jpx" 2>&1)"
[ "$OUT" = "installer=$MISE_INSTALL/bin/jpx-jdk" ] || dump_and_fail "jpx installed by mise did not name its jpx-jdk" "$OUT"
OUT="$(JENESIS_TOOLCHAIN_INSTALLER= SDKMAN_DIR="$TMPDIR/sdkman-home" JAVA_HOME="$FAKE_JAVA" "$CANDIDATE/bin/jpx" 2>&1)"
[ "$OUT" = "installer=" ] || dump_and_fail "jpx replaced an installer the user left empty" "$OUT"
OUT="$(unset JENESIS_TOOLCHAIN_INSTALLER; SDKMAN_DIR="$TMPDIR/sdkman-home" JAVA_HOME="$FAKE_JAVA" "${SDK_HOME}/bin/jpx" 2>&1)"
[ "$OUT" = "installer=unset" ] || dump_and_fail "jpx outside SDKMAN and mise named an installer" "$OUT"
echo "  ok"

# [10/11] the release file beside java answers for its version, and java -version only where that file
# is missing or does not name a supported version, so that it never refuses a Java that works
echo "[10/11] the version of Java"
RELEASED="$TMPDIR/released-java"
mkdir -p "$RELEASED/bin" "$TMPDIR/released-link"
cat > "$RELEASED/bin/java" <<EOL
#!/bin/sh
if [ "\$1" = "-version" ]; then
    echo called >> "$TMPDIR/version-calls"
    echo "openjdk version \\"\${REPORTED:-25}\\" 2025-09-16" >&2
else
    echo launched
fi
EOL
chmod +x "$RELEASED/bin/java"
ln -s "$RELEASED/bin/java" "$TMPDIR/released-link/java"
expect_version_calls() {
    [ "$OUT" = "launched" ] || dump_and_fail "jpx did not launch with a release file of '$2'" "$OUT"
    [ "$(wc -l < "$TMPDIR/version-calls" | tr -d ' ')" = "$1" ] \
        || dump_and_fail "jpx did not run java -version $1 times with a release file of '$2'"
}
for CASE in '0 JAVA_VERSION="25.0.1"' '0 JAVA_VERSION="26-ea"' '1 JAVA_VERSION="17.0.1"' \
        '1 JAVA_VERSION="1.8.0_402"' '1 JAVA_VERSION=unknown' '1 '; do
    printf '%s\n' 'IMPLEMENTOR="Example"' "${CASE#* }" > "$RELEASED/release"
    : > "$TMPDIR/version-calls"
    OUT="$(JAVA_HOME="$RELEASED" "${SDK_HOME}/bin/jpx" 2>&1)"
    expect_version_calls "${CASE%% *}" "${CASE#* }"
done
echo 'JAVA_VERSION="25"' > "$RELEASED/release"
: > "$TMPDIR/version-calls"
OUT="$(unset JAVA_HOME; PATH="$TMPDIR/released-link:$PATH" "${SDK_HOME}/bin/jpx" 2>&1)"
expect_version_calls 0 'JAVA_VERSION="25" behind a link'
rm "$RELEASED/release"
set +e
OUT="$(REPORTED=21.0.1 JAVA_HOME="$RELEASED" "${SDK_HOME}/bin/jpx" 2>&1)"
RC=$?
set -e
[ "$RC" = "1" ] || dump_and_fail "expected jpx to refuse Java 21, got $RC" "$OUT"
printf '%s' "$OUT" | grep -qF "reports version '21.0.1'" || dump_and_fail "missing version complaint" "$OUT"
echo "  ok"

# [11/11] the jar is an agent, which has java resolve what a source file imports
echo "[11/11] java with the jar as an agent"
mkdir -p "$TMPDIR/agent"
echo 'void main(String[] arguments) { IO.println(String.join("|", arguments)); }' > "$TMPDIR/agent/Plain.java"
echo 'import module example.absent; void main() { }' > "$TMPDIR/agent/Absent.java"
JAVA_COMMAND="java"
[ -z "${JAVA_HOME:-}" ] || JAVA_COMMAND="${JAVA_HOME}/bin/java"
OUT="$("$JAVA_COMMAND" ${JAVA_OPTS} -javaagent:"$MODULE_JAR" "$TMPDIR/agent/Plain.java" one "two words" 2>&1)" \
    || dump_and_fail "java did not run a source file beside the agent" "$OUT"
printf '%s' "$OUT" | grep -qF "one|two words" || dump_and_fail "the agent changed a program it has nothing to add to" "$OUT"
set +e
OUT="$("$JAVA_COMMAND" ${JAVA_OPTS} -Djenesis.module.uri="file://$TMPDIR/repo/" -javaagent:"$MODULE_JAR" \
    "$TMPDIR/agent/Absent.java" 2>&1)"
RC=$?
set -e
[ "$RC" = "1" ] || dump_and_fail "expected the agent to refuse a missing module, got $RC" "$OUT"
printf '%s' "$OUT" | grep -q "^jpx: .*example.absent" || dump_and_fail "the agent did not name the module" "$OUT"
echo "  ok"

echo "jpx-tests: all checks passed"
