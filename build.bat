@echo off
setlocal
rem Trawl's one build command.
rem   build.bat test      unit tests and the design-standard check
rem   build.bat apk       assemble the debug APKs
rem   build.bat install   install the debug APK that is already built
rem   build.bat go        test + apk + install   (the usual one)
rem   build.bat fast      apk + install
rem   build.bat release   the five signed release APKs, shrunk; needs keystore.properties
rem It only ever installs the debug app. Exit code is non-zero when a step fails.
cd /d "%~dp0"
set "ADB=D:\Android-SDK\platform-tools\adb.exe"
if not exist "%ADB%" set "ADB=adb"
set "JBR=D:/Program Files/Android-Studio/jbr"
rem One JVM with a capped heap: this PC runs out of memory with a second Kotlin daemon.
rem The full path to gradlew.bat, because some shells do not look in the current folder.
rem noSplits builds the one APK this phone needs instead of five.
set GR=call "%~dp0gradlew.bat" "-Dorg.gradle.java.home=%JBR%" "-Dorg.gradle.jvmargs=-Xmx1800m -XX:MaxMetaspaceSize=1400m -XX:+UseSerialGC -Dfile.encoding=UTF-8" -Dorg.gradle.daemon.idletimeout=300000 -Pkotlin.compiler.execution.strategy=in-process -PnoSplits --console=plain

rem Each step's own exit code is passed on. A failed build must never look like a finished one.
if "%~1"=="test" goto :test
if "%~1"=="apk" goto :apk
if "%~1"=="install" goto :install
if "%~1"=="fast" goto :fast
if "%~1"=="go" goto :go
if "%~1"=="release" goto :release
echo usage: build.bat test ^| apk ^| install ^| go ^| fast ^| release
exit /b 2

:go
call "%~f0" test
if errorlevel 1 goto :failed
:fast
call "%~f0" apk
if errorlevel 1 goto :failed
call "%~f0" install
if errorlevel 1 goto :failed
exit /b 0

:failed
echo FAILED
exit /b 1

:test
node tools\check-standard.mjs --selftest || exit /b 1
node tools\check-standard.mjs || exit /b 1
%GR% :app:testGenericDebugUnitTest || exit /b 1
exit /b 0

:apk
rem The old APK goes first, so a failed build cannot leave it to be installed.
del /q "app\build\outputs\apk\generic\debug\*.apk" 2>nul
%GR% :app:assembleGenericDebug || exit /b 1
exit /b 0

:release
if not exist keystore.properties (echo No keystore.properties: the APKs would be unsigned. & exit /b 1)
del /q "app\build\outputs\apk\generic\release\*.apk" 2>nul
rem All five phone types, and a bigger heap: shrinking needs it.
set RGR=%GR:-PnoSplits=%
set RGR=%RGR:-Xmx1800m=-Xmx2800m%
%RGR% :app:assembleGenericRelease || exit /b 1
exit /b 0

:install
set "APK="
for /f "delims=" %%f in ('dir /b /o-d "app\build\outputs\apk\generic\debug\Trawl-*-arm64-v8a.apk" 2^>nul') do if not defined APK set "APK=app\build\outputs\apk\generic\debug\%%f"
if not defined APK (echo No debug APK built yet. & exit /b 1)
echo Installing %APK%
"%ADB%" install -r "%APK%" || exit /b 1
rem A local step after an install, when this checkout has one.
if exist ".git\after-install.cmd" call ".git\after-install.cmd"
exit /b %errorlevel%
