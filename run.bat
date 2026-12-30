@echo off
rem Double-click to compile the latest code and start Triq without IntelliJ. "run.bat --detector" opens the detector window.
cd /d "%~dp0"
set "REPO=%USERPROFILE%\.m2\repository"
set "OPENCV=%REPO%\org\openpnp\opencv\4.9.0-0\opencv-4.9.0-0.jar"
set "H2=%REPO%\com\h2database\h2\2.2.220\h2-2.2.220.jar"
set "JDK="
for /d %%D in ("%USERPROFILE%\.jdks\*") do if exist "%%D\bin\javac.exe" if exist "%%D\lib\modules" set "JDK=%%D"

if not defined JDK (
  echo No complete JDK was found in %USERPROFILE%\.jdks
  pause
  exit /b 1
)
if not exist "%OPENCV%" (
  echo OpenCV was not found. Open the project in IntelliJ once so it downloads it.
  pause
  exit /b 1
)
rem The database library: from IntelliJ if it has it, otherwise downloaded once into the lib folder.
if not exist "%H2%" set "H2=lib\h2-2.2.220.jar"
if not exist "%H2%" (
  echo Downloading the database library, 3 MB, only the first time...
  if not exist lib mkdir lib
  curl.exe -fsSL -o "lib\h2.part" "https://repo.maven.apache.org/maven2/com/h2database/h2/2.2.220/h2-2.2.220.jar" && move /y "lib\h2.part" "%H2%" >nul
)
if not exist "%H2%" (
  echo The download failed. Check your internet connection and try again.
  pause
  exit /b 1
)
set "JAR=%OPENCV%;%H2%"
echo Starting Triq...
"%JDK%\bin\javac.exe" -nowarn -encoding UTF-8 -d "target\app" -cp "%JAR%" -sourcepath "src\main\java" "src\main\java\ma\emsi\triq\Main.java"
if errorlevel 1 (
  echo The code has an error, see above.
  pause
  exit /b 1
)
"%JDK%\bin\java.exe" --enable-native-access=ALL-UNNAMED -cp "target\app;src\main\resources;%JAR%" ma.emsi.triq.Main %*
pause
