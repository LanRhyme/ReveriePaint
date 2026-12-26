@echo off
@rem SPDX-License-Identifier: GPL-3.0-or-later
setlocal EnableExtensions DisableDelayedExpansion
@rem Java 17 converts argv to the system code page. Share the portable launcher's UTF-16 path.
set "REVERIEPAINT_OPEN_DOCUMENT=%~1"
set "JAVA_EXE=java.exe"
if defined JAVA_HOME set "JAVA_EXE=%JAVA_HOME:"=%\bin\java.exe"
"%JAVA_EXE%" "-Dfile.encoding=UTF-8" %JAVA_OPTS% %REVERIE_PAINT_OPTS% -cp "%~dp0..\lib\*" com.reverie.paint.desktop.MainKt --windows-launcher
exit /b %ERRORLEVEL%
