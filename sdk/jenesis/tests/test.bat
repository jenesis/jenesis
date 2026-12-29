@echo off
setlocal EnableDelayedExpansion
REM Happy-path test for the Windows SDK scripts (sdk\jenesis\bin\jenesis*.bat).
REM Mirrors sdk\tests\test.sh: jenesis-init -> jenesis-version -> jenesis-validate
REM against a freshly-staged SDK at <repo>\sdk\{lib,sources}\. Exits 0 only when
REM every check passes.

REM This script lives at <repo>\sdk\tests\, so its parent is the SDK home.
for %%i in ("%~dp0..") do set "SDK_HOME=%%~fi"

set "SOURCES_JAR="
for %%f in ("%SDK_HOME%\sources\*-sources.jar") do (
    if not defined SOURCES_JAR set "SOURCES_JAR=%%f"
)
if not defined SOURCES_JAR (
    echo sdk-tests: no sources jar at %SDK_HOME%\sources - stage the SDK first 1>&2
    exit /b 1
)

for %%i in ("%SOURCES_JAR%") do set "JAR_NAME=%%~ni"
set "VERSION=!JAR_NAME!"
if /i "!VERSION:~0,14!"=="build.jenesis-" set "VERSION=!VERSION:~14!"
if /i "!VERSION:~-8!"=="-sources" set "VERSION=!VERSION:~0,-8!"
echo sdk-tests: SDK version !VERSION!

REM The floor the launcher refuses through, read from the launcher itself, and a version
REM above it: a project that has to be refused records the floor, a project that has to
REM reach the engine through jenesis records the version above it.
set "UNSAFE_THROUGH="
for /f "usebackq tokens=2 delims==" %%v in (`findstr /c:"UNSAFE_THROUGH=" "%SDK_HOME%\bin\jenesis.bat"`) do (
    if not defined UNSAFE_THROUGH set "UNSAFE_THROUGH=%%v"
)
if defined UNSAFE_THROUGH set "UNSAFE_THROUGH=!UNSAFE_THROUGH:"=!"
if not defined UNSAFE_THROUGH (
    echo sdk-tests: %SDK_HOME%\bin\jenesis.bat records no UNSAFE_THROUGH version 1>&2
    exit /b 1
)
set "SAFE=99.0.0"
echo sdk-tests: unsafe through !UNSAFE_THROUGH!

set "TMPDIR=%TEMP%\sdk-tests-%RANDOM%-%RANDOM%"
mkdir "%TMPDIR%" || exit /b 1
set "PROJ=%TMPDIR%\proj"
mkdir "%PROJ%"
set "OUTFILE=%TMPDIR%\out.txt"

REM [1/14] jenesis-version on fresh directory: exit 1, reports missing build/jenesis
echo [1/14] jenesis-version on fresh directory
call "%SDK_HOME%\bin\jenesis-version.bat" "%PROJ%" > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
if not "!RC!"=="1" goto :fail
findstr /c:"sdk is at version !VERSION!" "%OUTFILE%" >nul || goto :fail
findstr /c:"no build/jenesis found" "%OUTFILE%" >nul || goto :fail
echo   ok

REM [2/14] jenesis-init: populates build\jenesis and writes jenesis.version
echo [2/14] jenesis-init
call "%SDK_HOME%\bin\jenesis-init.bat" "%PROJ%" > "%OUTFILE%" 2>&1
if errorlevel 1 goto :fail
if not exist "%PROJ%\build\jenesis\" goto :fail
if not exist "%PROJ%\build\jenesis\jenesis.version" goto :fail
set "RECORDED="
for /f "usebackq delims=" %%v in ("%PROJ%\build\jenesis\jenesis.version") do if not defined RECORDED set "RECORDED=%%v"
if not "!RECORDED!"=="!VERSION!" goto :fail
echo   ok

REM [3/14] jenesis-version on initialised project: exit 0, reports matching version
echo [3/14] jenesis-version on initialised project
call "%SDK_HOME%\bin\jenesis-version.bat" "%PROJ%" > "%OUTFILE%" 2>&1
if errorlevel 1 goto :fail
findstr /c:"build/jenesis is at version !VERSION!" "%OUTFILE%" >nul || goto :fail
echo   ok

REM [4/14] jenesis-validate: reports zero drift against the bundled sources
echo [4/14] jenesis-validate
call "%SDK_HOME%\bin\jenesis-validate.bat" "%PROJ%" > "%OUTFILE%" 2>&1
findstr /c:"0 differs, 0 missing, 0 additional" "%OUTFILE%" >nul || goto :fail
echo   ok

REM [5/14] jenesis: a recorded version the floor covers is refused, never installed and
REM never run - the floor version itself as much as one below it
echo [5/14] jenesis refuses a version that is no longer considered safe
if not exist "%PROJ%\sources\" mkdir "%PROJ%\sources"
(echo module sdktest {})> "%PROJ%\sources\module-info.java"
set "UNSAFE=%TMPDIR%\unsafe"
xcopy /s /e /y /i /q "%PROJ%" "%UNSAFE%" >nul
<nul set /p ="!UNSAFE_THROUGH!">"%UNSAFE%\build\jenesis\jenesis.version"
pushd "%UNSAFE%"
call "%SDK_HOME%\bin\jenesis.bat" help > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
popd
if not "!RC!"=="1" goto :fail
findstr /c:"every Jenesis up to !UNSAFE_THROUGH! is no longer considered safe" "%OUTFILE%" >nul || goto :fail
findstr /c:"is at version !UNSAFE_THROUGH!" "%OUTFILE%" >nul || goto :fail
findstr /c:"refusing to run" "%OUTFILE%" >nul || goto :fail
findstr /c:"a Java build tool" "%OUTFILE%" >nul && goto :fail
findstr /c:"jenesis-init" "%OUTFILE%" >nul || goto :fail
findstr /c:"jenesis-unsafe [selectors]" "%OUTFILE%" >nul || goto :fail
<nul set /p ="0.0.1">"%UNSAFE%\build\jenesis\jenesis.version"
pushd "%UNSAFE%"
call "%SDK_HOME%\bin\jenesis.bat" help > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
popd
if not "!RC!"=="1" goto :fail
findstr /c:"is at version 0.0.1" "%OUTFILE%" >nul || goto :fail
echo   ok

REM [6/14] jenesis-unsafe: the same version, verified and run, because it carries no floor;
REM `help` is a print-only goal, so it runs offline once a project descriptor exists.
echo [6/14] jenesis-unsafe help
pushd "%PROJ%"
call "%SDK_HOME%\bin\jenesis-unsafe.bat" help > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
popd
if not "!RC!"=="0" goto :fail
findstr /c:"a Java build tool" "%OUTFILE%" >nul || goto :fail
echo   ok

REM [7/14] jenesis-make: runs the installed version directly, without the version lookup
echo [7/14] jenesis-make
pushd "%PROJ%"
call "%SDK_HOME%\bin\jenesis-make.bat" help > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
popd
if not "!RC!"=="0" goto :fail
findstr /c:"a Java build tool" "%OUTFILE%" >nul || goto :fail
echo   ok

REM [8/14] jenesis: a recorded version above the floor is resolved, verified and dispatched
REM to - here out of a Scoop installation the launcher finds under USERPROFILE
echo [8/14] jenesis on a version above the floor
set "SAFE_HOME=%TMPDIR%\home"
mkdir "%SAFE_HOME%\scoop\apps\jenesis"
xcopy /s /e /y /i /q "%SDK_HOME%" "%SAFE_HOME%\scoop\apps\jenesis\%SAFE%" >nul
set "FUTURE=%TMPDIR%\future"
xcopy /s /e /y /i /q "%PROJ%" "%FUTURE%" >nul
<nul set /p ="%SAFE%">"%FUTURE%\build\jenesis\jenesis.version"
set "SAVED_USERPROFILE=%USERPROFILE%"
set "USERPROFILE=%SAFE_HOME%"
pushd "%FUTURE%"
call "%SDK_HOME%\bin\jenesis.bat" help > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
popd
set "USERPROFILE=%SAVED_USERPROFILE%"
if not "!RC!"=="0" goto :fail
findstr /c:"a Java build tool" "%OUTFILE%" >nul || goto :fail
echo   ok

REM [9/14] jenesis-unsafe: a patched vendored tree is refused, never run and never built from
echo [9/14] jenesis-unsafe refuses an engine the vendored sources do not match
set "PATCHED=%TMPDIR%\patched"
xcopy /s /e /y /i /q "%PROJ%" "%PATCHED%" >nul
echo // local patch>> "%PATCHED%\build\jenesis\Platform.java"
pushd "%PATCHED%"
call "%SDK_HOME%\bin\jenesis-unsafe.bat" help > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
popd
if not "!RC!"=="1" goto :fail
findstr /c:"does not match the sources" "%OUTFILE%" >nul || goto :fail
findstr /c:"refusing to run" "%OUTFILE%" >nul || goto :fail
findstr /c:"a Java build tool" "%OUTFILE%" >nul && goto :fail
findstr /c:"jenesis-make [selectors]" "%OUTFILE%" >nul || goto :fail
findstr /c:"builds this project as a standard build" "%OUTFILE%" >nul || goto :fail
findstr /c:"Neither of these executes the vendored build code" "%OUTFILE%" >nul || goto :fail
findstr /c:"java build\jenesis\Make.java [selectors]" "%OUTFILE%" >nul || goto :fail
findstr /c:"compiles the engine into .jenesis\classes" "%OUTFILE%" >nul || goto :fail
findstr /c:"the project root at %PATCHED%" "%OUTFILE%" >nul || goto :fail
findstr /c:"may drive it from one of its own" "%OUTFILE%" >nul || goto :fail
findstr /c:"that command executes unreviewed code" "%OUTFILE%" >nul || goto :fail
findstr /c:"run builds from sources you" "%OUTFILE%" >nul || goto :fail
echo   ok

REM [10/14] jenesis: a stamp above the floor naming a version that cannot be installed is
REM refused, not built
echo [10/14] jenesis on an uninstalled stamp
set "UNSTAMPED=%TMPDIR%\unstamped"
xcopy /s /e /y /i /q "%PROJ%" "%UNSTAMPED%" >nul
<nul set /p ="99.9.9-ABSENT">"%UNSTAMPED%\build\jenesis\jenesis.version"
pushd "%UNSTAMPED%"
call "%SDK_HOME%\bin\jenesis.bat" help > "%OUTFILE%" 2>&1
set "RC=!ERRORLEVEL!"
popd
if not "!RC!"=="1" goto :fail
findstr /c:"no installed Jenesis matches" "%OUTFILE%" >nul || goto :fail
findstr /c:"refusing to run" "%OUTFILE%" >nul || goto :fail
echo   ok

REM [11/14] jenesis-validate: a class file beside its source is inert and stays unreported,
REM one whose source is gone is live code and is named
echo [11/14] jenesis-validate on locally compiled classes
set "COMPILED=%TMPDIR%\compiled"
xcopy /s /e /y /i /q "%PROJ%" "%COMPILED%" >nul
pushd "%COMPILED%"
javac -nowarn build\jenesis\Project.java >nul 2>&1
popd
if not exist "%COMPILED%\build\jenesis\Project.class" goto :fail
call "%SDK_HOME%\bin\jenesis-validate.bat" "%COMPILED%" > "%OUTFILE%" 2>&1
findstr /c:"0 differs, 0 missing, 0 additional" "%OUTFILE%" >nul || goto :fail
del "%COMPILED%\build\jenesis\BuildExecutorCallback.java"
call "%SDK_HOME%\bin\jenesis-validate.bat" "%COMPILED%" > "%OUTFILE%" 2>&1
findstr /c:"build/jenesis/BuildExecutorCallback.class additional" "%OUTFILE%" >nul || goto :fail
findstr /c:"build/jenesis/BuildExecutorCallback.java missing" "%OUTFILE%" >nul || goto :fail
echo   ok

REM [12/14] jenesis-jdk: a toolchain version becomes the Scoop package of its vendor and feature
REM release, and an unknown vendor word or an early-access build is refused
echo [12/14] jenesis-jdk with Scoop
set "FAKE_BIN=%TMPDIR%\fake-bin"
mkdir "%FAKE_BIN%"
set "SCOOP_LOG=%TMPDIR%\scoop.log"
> "%FAKE_BIN%\scoop.cmd" echo @echo off
>> "%FAKE_BIN%\scoop.cmd" echo ^>^> "%SCOOP_LOG%" echo %%*
>> "%FAKE_BIN%\scoop.cmd" echo if /i "%%~1"=="bucket" if /i "%%~2"=="list" echo java  https://github.com/ScoopInstaller/Java
>> "%FAKE_BIN%\scoop.cmd" echo if /i "%%~1"=="prefix" exit /b 1
>> "%FAKE_BIN%\scoop.cmd" echo exit /b 0
set "SAVED_PATH=%PATH%"
set "PATH=%FAKE_BIN%;%PATH%"
call "%SDK_HOME%\bin\jenesis-jdk.bat" 25.0.3-temurin > "%OUTFILE%" 2>&1
if errorlevel 1 goto :fail
findstr /x /c:"install java/temurin25-jdk" "%SCOOP_LOG%" >nul || goto :fail
findstr /c:"installs the newest temurin25-jdk" "%OUTFILE%" >nul || goto :fail
call "%SDK_HOME%\bin\jenesis-jdk.bat" 25-zulu > "%OUTFILE%" 2>&1
if errorlevel 1 goto :fail
findstr /x /c:"install java/zulu25-jdk" "%SCOOP_LOG%" >nul || goto :fail
call "%SDK_HOME%\bin\jenesis-jdk.bat" 25-nosuchvendor > "%OUTFILE%" 2>&1
if not "!ERRORLEVEL!"=="2" goto :fail
call "%SDK_HOME%\bin\jenesis-jdk.bat" 26-ea > "%OUTFILE%" 2>&1
if not "!ERRORLEVEL!"=="2" goto :fail
set "PATH=%SAVED_PATH%"
echo   ok

REM [13/14] jenesis-make and jenesis-exec name their own jenesis-jdk as the toolchain installer
REM when Scoop installed them, and leave a variable the user set alone
echo [13/14] the toolchain installer of a Scoop install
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
set "SCOOP_INSTALL=%SCOOP%\apps\jenesis\%VERSION%"
xcopy /s /e /y /i /q "%SDK_HOME%\bin" "%SCOOP_INSTALL%\bin" >nul
for %%c in (jenesis-make jenesis-exec) do (
    call "%SCOOP_INSTALL%\bin\%%c.bat" > "%OUTFILE%" 2>&1
    findstr /x /c:"installer=%SCOOP_INSTALL%\bin\jenesis-jdk.bat" "%OUTFILE%" >nul || goto :fail
    set "JENESIS_TOOLCHAIN_INSTALLER=mine"
    call "%SCOOP_INSTALL%\bin\%%c.bat" > "%OUTFILE%" 2>&1
    set "JENESIS_TOOLCHAIN_INSTALLER="
    findstr /x /c:"installer=mine" "%OUTFILE%" >nul || goto :fail
    call "%SDK_HOME%\bin\%%c.bat" > "%OUTFILE%" 2>&1
    findstr /x /c:"installer=" "%OUTFILE%" >nul || goto :fail
)
set "PATH=%SAVED_PATH%"
set "JAVA_HOME=%SAVED_JAVA_HOME%"
set "SCOOP=%SAVED_SCOOP%"
echo   ok

REM [14/14] the release file beside java.exe answers for its version, and java -version only where that
REM file is missing or names no supported version. The stand-in is a program that reports none.
echo [14/14] the version of Java
set "RELEASED=%TMPDIR%\released-java"
mkdir "%RELEASED%\bin"
copy /y "%SystemRoot%\System32\hostname.exe" "%RELEASED%\bin\java.exe" >nul
set "SAVED_JAVA_HOME=%JAVA_HOME%"
set "JAVA_HOME=%RELEASED%"
for %%c in (jenesis-make jenesis-exec) do (
    > "%RELEASED%\release" echo JAVA_VERSION="25.0.1"
    call "%SDK_HOME%\bin\%%c.bat" > "%OUTFILE%" 2>&1
    findstr /c:"Java version" "%OUTFILE%" >nul && goto :fail
    > "%RELEASED%\release" echo JAVA_VERSION="26-ea"
    call "%SDK_HOME%\bin\%%c.bat" > "%OUTFILE%" 2>&1
    findstr /c:"Java version" "%OUTFILE%" >nul && goto :fail
    > "%RELEASED%\release" echo JAVA_VERSION="17.0.1"
    call "%SDK_HOME%\bin\%%c.bat" > "%OUTFILE%" 2>&1
    findstr /c:"failed to determine Java version" "%OUTFILE%" >nul || goto :fail
    > "%RELEASED%\release" echo JAVA_VERSION="unknown"
    call "%SDK_HOME%\bin\%%c.bat" > "%OUTFILE%" 2>&1
    findstr /c:"failed to determine Java version" "%OUTFILE%" >nul || goto :fail
    del /q "%RELEASED%\release"
    call "%SDK_HOME%\bin\%%c.bat" > "%OUTFILE%" 2>&1
    findstr /c:"failed to determine Java version" "%OUTFILE%" >nul || goto :fail
)
set "JAVA_HOME=%SAVED_JAVA_HOME%"
echo   ok

rmdir /s /q "%TMPDIR%" >nul 2>&1
echo sdk-tests: all checks passed
exit /b 0

:fail
echo sdk-tests: failure 1>&2
if exist "%OUTFILE%" type "%OUTFILE%" 1>&2
rmdir /s /q "%TMPDIR%" >nul 2>&1
exit /b 1
