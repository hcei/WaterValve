@echo off
cd /d "%~dp0"
if not defined JAVA_HOME (
    if exist "D:\Android\jdk21\bin\java.exe" set "JAVA_HOME=D:\Android\jdk21"
)
call gradlew.bat assembleDebug --no-daemon --no-configuration-cache
