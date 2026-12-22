@echo off
setlocal
rem Trawl's one build command.
rem   build.bat test      unit tests and the design-standard check
rem   build.bat apk       assemble the debug APKs
rem   build.bat install   install the debug APK that is already built
rem   build.bat go        test + apk + install   (the usual one)
rem   build.bat fast      apk + install
rem It only ever touches the debug app. Exit code is non-zero when a step fails.
cd /d "%~dp0"
set "ADB=D:\Android-SDK\platform-tools\adb.exe"
if not exist "%ADB%" set "ADB=adb"
set "JBR=D:/Program Files/Android-Studio/jbr"
rem One JVM with a capped heap: this PC runs out of memory with a second Kotlin daemon.
set GR=call gradlew.bat "-Dorg.gradle.java.home=%JBR%" "-Dorg.gradle.jvmargs=-Xmx1800m -XX:MaxMetaspaceSize=1400m -XX:+UseSerialGC -Dfile.encoding=UTF-8" -Dorg.gradle.daemon.idletimeout=300000 -Pkotlin.compiler.execution.strategy=in-process --console=plain
if "%~1"=="go" (call :test && call :apk && call :install) & exit /b
if "%~1"=="fast" (call :apk && call :install) & exit /b
if "%~1"=="test" call :test & exit /b
if "%~1"=="apk" call :apk & exit /b
if "%~1"=="install" call :install & exit /b
echo usage: build.bat test ^| apk ^| install ^| go ^| fast
exit /b 2

:test
node tools\check-standard.mjs --selftest || exit /b 1
node tools\check-standard.mjs || exit /b 1
%GR% :app:testGenericDebugUnitTest
exit /b %errorlevel%

:apk
%GR% :app:assembleGenericDebug
exit /b %errorlevel%

:install
set "APK="
for /f "delims=" %%f in ('dir /b /o-d "app\build\outputs\apk\generic\debug\Trawl-*-arm64-v8a.apk" 2^>nul') do if not defined APK set "APK=app\build\outputs\apk\generic\debug\%%f"
if not defined APK (echo No debug APK built yet. & exit /b 1)
echo Installing %APK%
"%ADB%" install -r "%APK%" || exit /b 1
rem A local step after an install, when this checkout has one.
if exist ".git\after-install.cmd" call ".git\after-install.cmd"
exit /b %errorlevel%
