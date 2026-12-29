@echo off
setlocal EnableDelayedExpansion
REM Happy-path test for the Windows jpx launcher (sdk\jpx\bin\jpx.bat).
REM Mirrors sdk\jpx\tests\test.sh: the offline usage and validation paths, then
REM an install and launch of a sample tool from a file-backed Maven repository
REM staged in a temporary directory, with the home redirected so the
REM installation never touches the real %USERPROFILE%. Exits 0 only when every
REM check passes.

REM This script lives at <repo>\sdk\jpx\tests\, so its parent is the SDK home.
for %%i in ("%~dp0..") do set "SDK_HOME=%%~fi"

set "MODULE_JAR="
for %%f in ("%SDK_HOME%\lib\*.jar") do (
    if not defined MODULE_JAR set "MODULE_JAR=%%f"
)
if not defined MODULE_JAR (
    echo jpx-tests: no jar at %SDK_HOME%\lib - stage the SDK first 1>&2
    exit /b 1
)

REM The sample tool is compiled with the same Java the launcher resolves.
set "JAVAC=javac"
set "JAR=jar"
if defined JAVA_HOME (
    if exist "%JAVA_HOME%\bin\javac.exe" (
        set "JAVAC=%JAVA_HOME%\bin\javac.exe"
        set "JAR=%JAVA_HOME%\bin\jar.exe"
    )
)

set "TMPDIR=%TEMP%\jpx-tests-%RANDOM%-%RANDOM%"
mkdir "%TMPDIR%" || exit /b 1
set "OUTFILE=%TMPDIR%\out.txt"

REM [1/10] --help prints the usage and exits 0
echo [1/10] jpx --help
call "%SDK_HOME%\bin\jpx.bat" --help > "%OUTFILE%" 2>&1
if errorlevel 1 goto :fail
findstr /c:"Usage: jpx" "%OUTFILE%" >nul || goto :fail
echo   ok

REM [2/10] no target prints the usage and exits 64
echo [2/10] jpx without a target
call "%SDK_HOME%\bin\jpx.bat" > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
if not "!RC!"=="64" goto :fail
findstr /c:"Usage: jpx" "%OUTFILE%" >nul || goto :fail
echo   ok

REM [3/10] an unknown option prints the usage and exits 64
echo [3/10] jpx with an unknown option
call "%SDK_HOME%\bin\jpx.bat" --unknown target > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
if not "!RC!"=="64" goto :fail
findstr /c:"Unknown option: --unknown" "%OUTFILE%" >nul || goto :fail
echo   ok

REM [4/10] a malformed --hash is rejected before any resolution work
echo [4/10] jpx with a malformed --hash
call "%SDK_HOME%\bin\jpx.bat" --hash=xyz target > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
if "!RC!"=="0" goto :fail
findstr /c:"at least 32 hex characters" "%OUTFILE%" >nul || goto :fail
echo   ok

REM [5/10] install and launch a sample tool from a file-backed Maven repository;
REM the redirected home deliberately has no .m2 repository, so the installation
REM must succeed without a local Maven cache to materialize into.
echo [5/10] jpx install and launch
mkdir "%TMPDIR%\src\exampletool"
mkdir "%TMPDIR%\classes"
mkdir "%TMPDIR%\home"
(
echo package exampletool;
echo public class Main {
echo     public static void main^(String[] arguments^) throws Exception {
echo         java.nio.file.Files.writeString^(java.nio.file.Path.of^(arguments[0]^), "jpx-sdk-test"^);
echo         System.exit^(7^);
echo     }
echo }
) > "%TMPDIR%\src\exampletool\Main.java"
"%JAVAC%" -d "%TMPDIR%\classes" "%TMPDIR%\src\exampletool\Main.java" > "%OUTFILE%" 2>&1
if errorlevel 1 goto :fail
set "REPO=%TMPDIR%\repo\org\example\tool\1.0"
mkdir "%REPO%"
"%JAR%" --create --file "%REPO%\tool-1.0.jar" --main-class exampletool.Main -C "%TMPDIR%\classes" . > "%OUTFILE%" 2>&1
if errorlevel 1 goto :fail
(
echo ^<project xmlns="http://maven.apache.org/POM/4.0.0"^>
echo     ^<groupId^>org.example^</groupId^>
echo     ^<artifactId^>tool^</artifactId^>
echo     ^<version^>1.0^</version^>
echo ^</project^>
) > "%REPO%\tool-1.0.pom"
set "TMPDIR_FWD=%TMPDIR:\=/%"
set "JAVA_OPTS=-Duser.home=%TMPDIR%\home -Djenesis.maven.uri=file:///%TMPDIR_FWD%/repo/"
call "%SDK_HOME%\bin\jpx.bat" org.example:tool@1.0 "%TMPDIR%\marker.txt" > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
if not "!RC!"=="7" goto :fail
findstr /c:"jpx-sdk-test" "%TMPDIR%\marker.txt" >nul || goto :fail
set "DESCRIPTOR=%TMPDIR%\home\.jenesis\jpx\maven\org.example--tool@1.0\jpx.properties"
if not exist "%DESCRIPTOR%" goto :fail
findstr /c:"classpath=org.example~tool~1.0.jar" "%DESCRIPTOR%" >nul || goto :fail
echo   ok

REM [6/10] --hash verifies the recorded checksum prefix and rejects a mismatch
echo [6/10] jpx --hash verification
set "CHECKSUM="
for /f "usebackq tokens=1* delims=/" %%a in (`findstr /b /c:"checksum=SHA-256/" "%DESCRIPTOR%"`) do (
    if not defined CHECKSUM set "CHECKSUM=%%b"
)
if not defined CHECKSUM goto :fail
call "%SDK_HOME%\bin\jpx.bat" --hash=!CHECKSUM:~0,32! org.example:tool@1.0 "%TMPDIR%\marker.txt" > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
if not "!RC!"=="7" goto :fail
call "%SDK_HOME%\bin\jpx.bat" --hash=00000000000000000000000000000000 org.example:tool@1.0 "%TMPDIR%\marker.txt" > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
if "!RC!"=="0" goto :fail
findstr /c:"Checksum mismatch" "%OUTFILE%" >nul || goto :fail
echo   ok

REM [7/10] --pin prints the reproducible command instead of running the tool, filling
REM in the version the target left out and the digest of what was installed
echo [7/10] jpx --pin
del /q "%TMPDIR%\marker.txt" >nul 2>&1
call "%SDK_HOME%\bin\jpx.bat" --pin org.example:tool "%TMPDIR%\marker.txt" > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
if not "!RC!"=="0" goto :fail
findstr /c:"jpx --hash=SHA-256/!CHECKSUM! org.example:tool@1.0" "%OUTFILE%" >nul || goto :fail
findstr /c:"exampletool.Main" "%OUTFILE%" >nul || goto :fail
if exist "%TMPDIR%\marker.txt" goto :fail
echo   ok

REM [8/10] jpx-jdk is the SDK's jenesis-jdk under the jpx name, and jpx names it as the toolchain
REM installer for its one run when Scoop installed it, leaving a variable the user set alone
echo [8/10] jpx-jdk and the toolchain installer of a Scoop install
if exist "%SDK_HOME%\..\jenesis\bin\jenesis-jdk.bat" (
    fc /b "%SDK_HOME%\bin\jpx-jdk.bat" "%SDK_HOME%\..\jenesis\bin\jenesis-jdk.bat" >nul || goto :fail
)
call "%SDK_HOME%\bin\jpx-jdk.bat" 025 > "%OUTFILE%" 2>&1
if not "!ERRORLEVEL!"=="64" goto :fail
findstr /b /c:"jpx-jdk: " "%OUTFILE%" >nul || goto :fail
set "FAKE_JAVA=%TMPDIR%\fake-java"
mkdir "%FAKE_JAVA%"
> "%FAKE_JAVA%\java.cmd" echo @echo off
>> "%FAKE_JAVA%\java.cmd" echo if not "%%~1"=="-version" goto :run
>> "%FAKE_JAVA%\java.cmd" echo echo openjdk version "25" 2025-09-16 1^>^&2
>> "%FAKE_JAVA%\java.cmd" echo exit /b 0
>> "%FAKE_JAVA%\java.cmd" echo :run
>> "%FAKE_JAVA%\java.cmd" echo echo installer=%%JENESIS_TOOLCHAIN_INSTALLER%%
set "SAVED_PATH=%PATH%"
set "SAVED_JAVA_HOME=%JAVA_HOME%"
set "SAVED_SCOOP=%SCOOP%"
set "PATH=%FAKE_JAVA%;%PATH%"
set "JAVA_HOME="
set "JENESIS_TOOLCHAIN_INSTALLER="
set "SCOOP=%TMPDIR%\scoop-root"
set "SCOOP_INSTALL=%SCOOP%\apps\jpx\0.0.0"
xcopy /s /e /y /i /q "%SDK_HOME%\bin" "%SCOOP_INSTALL%\bin" >nul
call "%SCOOP_INSTALL%\bin\jpx.bat" > "%OUTFILE%" 2>&1
findstr /x /c:"installer=%SCOOP_INSTALL%\bin\jpx-jdk.bat" "%OUTFILE%" >nul || goto :fail
set "JENESIS_TOOLCHAIN_INSTALLER=mine"
call "%SCOOP_INSTALL%\bin\jpx.bat" > "%OUTFILE%" 2>&1
set "JENESIS_TOOLCHAIN_INSTALLER="
findstr /x /c:"installer=mine" "%OUTFILE%" >nul || goto :fail
call "%SDK_HOME%\bin\jpx.bat" > "%OUTFILE%" 2>&1
findstr /x /c:"installer=" "%OUTFILE%" >nul || goto :fail
set "PATH=%SAVED_PATH%"
set "JAVA_HOME=%SAVED_JAVA_HOME%"
set "SCOOP=%SAVED_SCOOP%"
echo   ok

REM [9/10] the release file beside java.exe answers for its version, and java -version only where that
REM file is missing or names no supported version. The stand-in is a program that reports none.
echo [9/10] the version of Java
set "RELEASED=%TMPDIR%\released-java"
mkdir "%RELEASED%\bin"
copy /y "%SystemRoot%\System32\hostname.exe" "%RELEASED%\bin\java.exe" >nul
set "SAVED_JAVA_HOME=%JAVA_HOME%"
set "JAVA_HOME=%RELEASED%"
> "%RELEASED%\release" echo JAVA_VERSION="25.0.1"
call "%SDK_HOME%\bin\jpx.bat" > "%OUTFILE%" 2>&1
findstr /c:"Java version" "%OUTFILE%" >nul && goto :fail
> "%RELEASED%\release" echo JAVA_VERSION="26-ea"
call "%SDK_HOME%\bin\jpx.bat" > "%OUTFILE%" 2>&1
findstr /c:"Java version" "%OUTFILE%" >nul && goto :fail
> "%RELEASED%\release" echo JAVA_VERSION="17.0.1"
call "%SDK_HOME%\bin\jpx.bat" > "%OUTFILE%" 2>&1
findstr /c:"failed to determine Java version" "%OUTFILE%" >nul || goto :fail
> "%RELEASED%\release" echo JAVA_VERSION="unknown"
call "%SDK_HOME%\bin\jpx.bat" > "%OUTFILE%" 2>&1
findstr /c:"failed to determine Java version" "%OUTFILE%" >nul || goto :fail
del /q "%RELEASED%\release"
call "%SDK_HOME%\bin\jpx.bat" > "%OUTFILE%" 2>&1
findstr /c:"failed to determine Java version" "%OUTFILE%" >nul || goto :fail
set "JAVA_HOME=%SAVED_JAVA_HOME%"
echo   ok

REM [10/10] a run with --aot trains a cache for jpx itself inside its installation, which a
REM later one starts from and a run without --aot does not
echo [10/10] the AOT cache of jpx itself
set "INSTALLED=%TMPDIR%\installed jpx"
xcopy /s /e /y /i /q "%SDK_HOME%\bin" "%INSTALLED%\bin" >nul
xcopy /s /e /y /i /q "%SDK_HOME%\lib" "%INSTALLED%\lib" >nul
call "%INSTALLED%\bin\jpx.bat" --help > "%OUTFILE%" 2>&1
if exist "%INSTALLED%\aot" goto :fail
call "%INSTALLED%\bin\jpx.bat" --aot org.example:tool@1.0 "%TMPDIR%\marker.txt" > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
if not "!RC!"=="7" goto :fail
set "CACHE="
for /r "%INSTALLED%\aot" %%f in (*.aot) do set "CACHE=%%f"
if not defined CACHE goto :fail
set "SAVED_JAVA_OPTS=%JAVA_OPTS%"
set "JAVA_OPTS=-Xlog:class+load"
call "%INSTALLED%\bin\jpx.bat" --runtime=runsc --aot --help > "%OUTFILE%" 2>&1
findstr /c:"build.jenesis.Jpx source: shared objects file" "%OUTFILE%" >nul || goto :fail
call "%INSTALLED%\bin\jpx.bat" --help > "%OUTFILE%" 2>&1
findstr /c:"build.jenesis.Jpx source: " "%OUTFILE%" >nul || goto :fail
findstr /c:"build.jenesis.Jpx source: shared objects file" "%OUTFILE%" >nul && goto :fail
set "JAVA_OPTS=-XX:SharedArchiveFile=%TMPDIR%\none.jsa"
call "%INSTALLED%\bin\jpx.bat" --aot --help > "%OUTFILE%" 2>&1
if errorlevel 1 goto :fail
set "JAVA_OPTS=%SAVED_JAVA_OPTS%"
echo   ok

rmdir /s /q "%TMPDIR%" >nul 2>&1
echo jpx-tests: all checks passed
exit /b 0

:fail
echo jpx-tests: failure 1>&2
if exist "%OUTFILE%" type "%OUTFILE%" 1>&2
rmdir /s /q "%TMPDIR%" >nul 2>&1
exit /b 1
