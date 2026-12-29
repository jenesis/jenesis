@echo off
setlocal EnableDelayedExpansion
for %%i in ("%~dp0..") do set "JPX_HOME=%%~fi"

set "JAVA="
if defined JAVA_HOME (
    if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
)
if not defined JAVA (
    where java >nul 2>&1
    if errorlevel 1 (
        echo jpx: no Java runtime found - set JAVA_HOME or add 'java' to PATH ^(Java 25 or newer required^) 1>&2
        exit /b 1
    )
    set "JAVA=java"
)

set "JAVA_FILE="
if "!JAVA!"=="java" (
    for /f "delims=" %%j in ('where java 2^>nul') do if not defined JAVA_FILE set "JAVA_FILE=%%~fj"
) else (
    set "JAVA_FILE=!JAVA!"
)
set "JAVA_ROOT="
for %%j in ("!JAVA_FILE!") do if /i "%%~nxj"=="java.exe" for %%r in ("%%~dpj..") do set "JAVA_ROOT=%%~fr"
set "JAVA_MAJOR="
set "JAVA_RUNTIME="
if defined JAVA_ROOT if exist "!JAVA_ROOT!\release" (
    for /f "usebackq tokens=1,2 delims==" %%k in ("!JAVA_ROOT!\release") do (
        if "%%k"=="JAVA_VERSION" for /f "tokens=1 delims=.-+_" %%m in ("%%~l") do set "JAVA_MAJOR=%%m"
        if "%%k"=="JAVA_RUNTIME_VERSION" set "JAVA_RUNTIME=%%~l"
    )
)
set "JAVA_NUMBER=0"
if defined JAVA_MAJOR set /a "JAVA_NUMBER=JAVA_MAJOR" >nul 2>&1
if "!JAVA_NUMBER!"=="!JAVA_MAJOR!" if !JAVA_NUMBER! GEQ 25 goto :supported

set "JAVA_VERSION="
for /f "usebackq tokens=3" %%v in (`""!JAVA!" -version 2^>^&1 ^| findstr /i version"`) do (
    if not defined JAVA_VERSION set "JAVA_VERSION=%%~v"
)
if not defined JAVA_VERSION (
    echo jpx: failed to determine Java version from '!JAVA! -version' 1>&2
    exit /b 1
)

set "JAVA_MAJOR="
for /f "tokens=1 delims=." %%m in ("!JAVA_VERSION!") do set "JAVA_MAJOR=%%m"
echo !JAVA_MAJOR!| findstr /r "^[0-9][0-9]*$" >nul
if errorlevel 1 (
    echo jpx: Java 25 or newer required, but '!JAVA!' reports version '!JAVA_VERSION!' 1>&2
    exit /b 1
)
if !JAVA_MAJOR! LSS 25 (
    echo jpx: Java 25 or newer required, but '!JAVA!' reports version '!JAVA_VERSION!' 1>&2
    exit /b 1
)

:supported
if defined JENESIS_TOOLCHAIN_INSTALLER goto :launch
set "SCOOP_APPS=%USERPROFILE%\scoop\apps\jpx\"
if defined SCOOP set "SCOOP_APPS=%SCOOP%\apps\jpx\"
set "BELOW_SCOOP=!JPX_HOME!\"
set "BELOW_SCOOP=!BELOW_SCOOP:*%SCOOP_APPS%=!"
if /i not "!BELOW_SCOOP!"=="!JPX_HOME!\" set "JENESIS_TOOLCHAIN_INSTALLER=!JPX_HOME!\bin\jpx-jdk.bat"

:launch
set "AOT="
set "VALUE="
:argument
set "ARGUMENT=%~1"
if not defined ARGUMENT goto :arguments
if "!ARGUMENT!"=="--aot" set "AOT=true"
if "!ARGUMENT:~0,2!"=="--" goto :option
if "!ARGUMENT:~0,2!"=="-J" goto :option
if not defined VALUE goto :arguments
set "VALUE="
shift
goto :argument
:option
set "VALUE=true"
shift
goto :argument
:arguments
set "GIVEN_OPTIONS=!JAVA_OPTS! !JAVA_TOOL_OPTIONS! !JDK_JAVA_OPTIONS! !_JAVA_OPTIONS!"
if not "!GIVEN_OPTIONS:-XX:AOT=!"=="!GIVEN_OPTIONS!" set "AOT="
if not "!GIVEN_OPTIONS:-XX:SharedArchiveFile=!"=="!GIVEN_OPTIONS!" set "AOT="
if not "!GIVEN_OPTIONS:-Xshare=!"=="!GIVEN_OPTIONS!" set "AOT="
set CACHE_OPTIONS=
if defined AOT if defined JAVA_RUNTIME (
    set "CACHE=!JAVA_ROOT::=!"
    set "CACHE=!CACHE:\=-!"
    set "CACHE=!CACHE: =-!"
    set "CACHE=!JPX_HOME!\aot\!CACHE!\!JAVA_RUNTIME!.aot"
    set CACHE_OPTIONS="-Djenesis.jpx.cache=!CACHE!"
    if exist "!CACHE!" set CACHE_OPTIONS=!CACHE_OPTIONS! "-XX:AOTCache=!CACHE!" -Xlog:aot=off -Xlog:cds=off
)
"!JAVA!" !CACHE_OPTIONS! %JAVA_OPTS% -p "!JPX_HOME!\lib" -m build.jenesis/build.jenesis.Jpx %*
exit /b %ERRORLEVEL%
