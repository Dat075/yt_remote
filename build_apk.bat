@echo off
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-17.0.20.8-hotspot
set ANDROID_HOME=C:\Android
set PATH=%JAVA_HOME%\bin;%PATH%

echo ============================================
echo Building RemoteControl APK
echo ============================================

cd /d d:\DAT\tool\a2

echo.
echo Step 1: Generating Gradle wrapper...
if exist "%TEMP%\gradle-8.5\gradle-8.5\bin\gradle.bat" (
    call "%TEMP%\gradle-8.5\gradle-8.5\bin\gradle.bat" wrapper --gradle-version 8.5
) else (
    echo Gradle not found, downloading...
    curl -L -o "%TEMP%\gradle-8.5-bin.zip" "https://services.gradle.org/distributions/gradle-8.5-bin.zip"
    powershell -Command "Expand-Archive -Path '%TEMP%\gradle-8.5-bin.zip' -DestinationPath '%TEMP%\gradle-8.5' -Force"
    call "%TEMP%\gradle-8.5\gradle-8.5\bin\gradle.bat" wrapper --gradle-version 8.5
)

echo.
echo Step 2: Building debug APK...
call gradlew.bat assembleDebug

echo.
echo Step 3: Checking result...
if exist "app\build\outputs\apk\debug\app-debug.apk" (
    echo ============================================
    echo SUCCESS! APK created at:
    echo d:\DAT\tool\a2\app\build\outputs\apk\debug\app-debug.apk
    echo ============================================
) else (
    echo BUILD FAILED! Check errors above.
)

pause