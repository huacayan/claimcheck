@echo off
rem ============================================================
rem  Stop the ClaimCheck Tomcat instance (pure ASCII)
rem ============================================================
setlocal EnableExtensions

set "APP_DIR=%~dp0"
for %%I in ("%APP_DIR%..") do set "WORK_DIR=%%~fI"

if not defined CATALINA_HOME set "CATALINA_HOME=C:\Program Files\Java\apache-tomcat-11.0.22\apache-tomcat-11.0.22"
if not defined JAVA_HOME     set "JAVA_HOME=C:\Program Files\Java\jdk-21"
if not defined CATALINA_BASE set "CATALINA_BASE=%WORK_DIR%\.run-claimcheck"

if exist "%APP_DIR%local.env.bat" call "%APP_DIR%local.env.bat"

echo Stopping Tomcat at %CATALINA_BASE% ...
call "%CATALINA_HOME%\bin\catalina.bat" stop
echo Done.
pause
endlocal
