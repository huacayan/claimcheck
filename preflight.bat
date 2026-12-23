@echo off
rem ============================================================
rem  ClaimCheck preflight (pure ASCII; Chinese notes in README)
rem  Double-click before a demo: checks JDK, Tomcat, war, dist,
rem  db.properties, MySQL port and the running webapp.
rem  Exit code 0 = all green, 1 = at least one FAIL.
rem ============================================================
setlocal EnableExtensions

set "APP_DIR=%~dp0"
for %%I in ("%APP_DIR%..") do set "WORK_DIR=%%~fI"

if not defined CATALINA_HOME set "CATALINA_HOME=C:\Program Files\Java\apache-tomcat-11.0.22\apache-tomcat-11.0.22"
if not defined JAVA_HOME     set "JAVA_HOME=C:\Program Files\Java\jdk-21"
if not defined CATALINA_BASE set "CATALINA_BASE=%WORK_DIR%\.run-claimcheck"
if not defined APP_PORT      set "APP_PORT=8080"
if not defined APP_CONTEXT   set "APP_CONTEXT=claimcheck"
if exist "%APP_DIR%local.env.bat" call "%APP_DIR%local.env.bat"

set "APP_URL=http://localhost:%APP_PORT%/%APP_CONTEXT%/"
set "FAILS=0"

echo.
echo  ClaimCheck preflight
echo  -------------------
echo  APP_DIR       : %APP_DIR%
echo  CATALINA_HOME : %CATALINA_HOME%
echo  CATALINA_BASE : %CATALINA_BASE%
echo  JAVA_HOME     : %JAVA_HOME%
echo  URL           : %APP_URL%
echo.

rem ---- 1. JDK ----
if exist "%JAVA_HOME%\bin\java.exe" (
  echo [PASS] JDK found: %JAVA_HOME%
) else (
  echo [FAIL] java.exe not found under JAVA_HOME. Set it in local.env.bat.
  set /a FAILS+=1
)

rem ---- 2. Tomcat ----
if exist "%CATALINA_HOME%\bin\catalina.bat" (
  echo [PASS] Tomcat found: %CATALINA_HOME%
) else (
  echo [FAIL] catalina.bat not found under CATALINA_HOME.
  set /a FAILS+=1
)

rem ---- 3. war (build output or shipped release) ----
set "HAS_WAR="
for %%F in ("%APP_DIR%backend\target\claimcheck.war" "%APP_DIR%release\claimcheck.war" "%CATALINA_BASE%\webapps\claimcheck.war") do (
  if exist "%%~F" set "HAS_WAR=%%~F"
)
if defined HAS_WAR (
  echo [PASS] claimcheck.war: %HAS_WAR%
) else (
  echo [FAIL] claimcheck.war not found. Build it or use release\claimcheck.war.
  set /a FAILS+=1
)

rem ---- 4. frontend dist ----
set "HAS_DIST="
for %%F in ("%APP_DIR%frontend\dist\index.html" "%APP_DIR%release\dist\index.html" "%CATALINA_BASE%\webapps\claimcheck\index.html") do (
  if exist "%%~F" set "HAS_DIST=%%~F"
)
if defined HAS_DIST (
  echo [PASS] frontend dist: %HAS_DIST%
) else (
  echo [FAIL] frontend dist not found. Run: cd frontend ^&^& npm run build
  set /a FAILS+=1
)

rem ---- 5. db.properties ----
if exist "%APP_DIR%backend\src\main\resources\db.properties" (
  echo [PASS] db.properties present
) else (
  if defined CLAIMCHECK_DB_URL (
    echo [PASS] db.properties missing but CLAIMCHECK_DB_URL is set
  ) else (
    echo [WARN] db.properties missing. Copy db.properties.example to db.properties.
  )
)

rem ---- 6. MySQL port ----
powershell -NoProfile -Command "try { $c = New-Object Net.Sockets.TcpClient; $c.Connect('127.0.0.1', 3306); $c.Close(); exit 0 } catch { exit 1 }"
if %errorlevel%==0 (
  echo [PASS] MySQL port 3306 is listening
) else (
  echo [FAIL] MySQL port 3306 is not reachable. Start MySQL first.
  set /a FAILS+=1
)

rem ---- 7. webapp alive ----
powershell -NoProfile -Command "try { $r = Invoke-WebRequest -Uri '%APP_URL%api/ping' -UseBasicParsing -TimeoutSec 3; if ($r.Content -match 'pong') { exit 0 } else { exit 1 } } catch { exit 1 }"
if %errorlevel%==0 (
  echo [PASS] %APP_URL%api/ping answered pong
) else (
  echo [WARN] webapp is not answering yet. Run start.bat to launch Tomcat.
)

echo.
if %FAILS%==0 (
  echo Result: all checks passed.
) else (
  echo Result: %FAILS% check^(s^) failed. Fix them before the demo.
)
echo.
rem Only pause when double-clicked (not when called from a script with /nopause)
if /i not "%~1"=="/nopause" pause
if %FAILS%==0 exit /b 0
exit /b 1
