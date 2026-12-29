@echo off
rem Needs JDK 11 or 17
cd /d "%~dp0"
if exist out rmdir /s /q out
mkdir out
javac -g:none --release 7 -d out src\com\xyc\merger\*.java || exit /b 1
jar cfe merger.jar com.xyc.merger.XYCMedia -C out . || exit /b 1
copy /y merger.jar android\app\libs\ >nul
