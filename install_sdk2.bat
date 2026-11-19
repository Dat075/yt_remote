@echo off
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-17.0.20.8-hotspot
set ANDROID_HOME=C:\Android
set PATH=%JAVA_HOME%\bin;%PATH%

cd /d C:\Android\cmdline-tools\latest\bin

echo Accepting licenses...
echo y | sdkmanager.bat --sdk_root=C:\Android --licenses

echo.
echo Installing packages...
echo y | sdkmanager.bat --sdk_root=C:\Android platforms;android-34 build-tools;34.0.0 platform-tools

echo.
echo Done!