@echo off
rem ============================================================
rem  ClaimCheck launcher (pure ASCII; see README for Chinese notes)
rem  Double-click to start Tomcat for the ClaimCheck webapp.
rem  Optional: create local.env.bat next to this file to override
rem  CATALINA_HOME / CATALINA_BASE / JAVA_HOME / APP_PORT.
rem ============================================================
setlocal EnableExtensions

set "APP_DIR=%~dp0"
for %%I in ("%APP_DIR%..") do set "WORK_DIR=%%~fI"

rem ---- defaults (edit here or via local.env.bat) ----
if not defined CATALINA_HOME set "CATALINA_HOME=C:\Program Files\Java\apache-tomcat-11.0.22\apache-tomcat-11.0.22"
if not defined JAVA_HOME     set "JAVA_HOME=C:\Program Files\Java\jdk-21"
if not defined CATALINA_BASE set "CATALINA_BASE=%WORK_DIR%\.run-claimcheck"
if not defined APP_PORT      set "APP_PORT=8080"
if not defined APP_CONTEXT   set "APP_CONTEXT=claimcheck"

rem ---- optional local overrides ----
if exist "%APP_DIR%local.env.bat" call "%APP_DIR%local.env.bat"

set "CATALINA_OPTS=-Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8"
set "APP_URL=http://localhost:%APP_PORT%/%APP_CONTEXT%/"

echo.
echo  ClaimCheck launcher
echo  -------------------
echo  CATALINA_HOME : %CATALINA_HOME%
echo  CATALINA_BASE : %CATALINA_BASE%
echo  JAVA_HOME     : %JAVA_HOME%
echo  URL           : %APP_URL%
echo.

if not exist "%CATALINA_HOME%\bin\catalina.bat" (
  echo [ERROR] catalina.bat not found under CATALINA_HOME:
  echo         %CATALINA_HOME%
  echo         Install Tomcat 10/11 or set CATALINA_HOME in local.env.bat.
  echo.
  pause
  exit /b 1
)
if not exist "%JAVA_HOME%\bin\java.exe" (
  echo [ERROR] java.exe not found under JAVA_HOME:
  echo         %JAVA_HOME%
  echo         Set JAVA_HOME to a JDK 17+ in local.env.bat.
  echo.
  pause
  exit /b 1
)

rem ---- already running? just open the browser ----
powershell -NoProfile -Command "try { $null = Invoke-WebRequest -Uri '%APP_URL%api/ping' -UseBasicParsing -TimeoutSec 2; exit 0 } catch { exit 1 }"
if %errorlevel%==0 (
  echo [OK] ClaimCheck is already running. Opening browser...
  start "" "%APP_URL%"
  exit /b 0
)

rem ---- CATALINA_BASE bootstrap (first run only) ----
if not exist "%CATALINA_BASE%\conf\server.xml" (
  echo [INFO] Creating CATALINA_BASE at %CATALINA_BASE%
  mkdir "%CATALINA_BASE%" 2>nul
  mkdir "%CATALINA_BASE%\logs" 2>nul
  mkdir "%CATALINA_BASE%\temp" 2>nul
  mkdir "%CATALINA_BASE%\webapps" 2>nul
  mkdir "%CATALINA_BASE%\work" 2>nul
  xcopy /e /i /y "%CATALINA_HOME%\conf" "%CATALINA_BASE%\conf" >nul
  powershell -NoProfile -Command "$p = Join-Path '%CATALINA_BASE%' 'conf\server.xml'; $x = Get-Content -Raw -LiteralPath $p; $x = $x -replace 'port=\"8005\"', 'port=\"18011\"'; Set-Content -LiteralPath $p -Value $x -Encoding UTF8"
)

set "WAR_SRC=%APP_DIR%backend\target\claimcheck.war"
if not exist "%WAR_SRC%" if exist "%APP_DIR%release\claimcheck.war" set "WAR_SRC=%APP_DIR%release\claimcheck.war"
set "WAR_DST=%CATALINA_BASE%\webapps\claimcheck.war"
set "WAR_CHANGED="

if exist "%WAR_SRC%" (
  if not exist "%WAR_DST%" (
    echo [INFO] Copying backend\target\claimcheck.war into CATALINA_BASE
    copy /y "%WAR_SRC%" "%WAR_DST%" >nul
    set "WAR_CHANGED=1"
  ) else (
    fc /b "%WAR_SRC%" "%WAR_DST%" >nul 2>&1
    if errorlevel 1 (
      echo [INFO] New claimcheck.war detected, updating CATALINA_BASE
      copy /y "%WAR_SRC%" "%WAR_DST%" >nul
      set "WAR_CHANGED=1"
    )
  )
) else (
  if not exist "%WAR_DST%" (
    echo [WARN] claimcheck.war not found. Build it first:
    echo        cd backend
    echo        mvn -Dmaven.repo.local=lib clean package
    echo        or use release\claimcheck.war shipped in the repo.
    echo.
  )
)

if defined WAR_CHANGED (
  echo [INFO] Removing old exploded webapp so Tomcat re-deploys the new war
  rmdir /s /q "%CATALINA_BASE%\webapps\claimcheck" 2>nul
)

rem ---- make sure the exploded webapp also serves the Vue UI (single-port mode) ----
if not exist "%CATALINA_BASE%\webapps\claimcheck\index.html" (
  if not exist "%CATALINA_BASE%\webapps\claimcheck" (
    if exist "%WAR_DST%" (
      echo [INFO] Exploding claimcheck.war for single-port deployment
      powershell -NoProfile -Command "Add-Type -AssemblyName System.IO.Compression.FileSystem; [IO.Compression.ZipFile]::ExtractToDirectory('%WAR_DST%', '%CATALINA_BASE%\webapps\claimcheck')"
    )
  )
)
if exist "%APP_DIR%frontend\dist\index.html" (
  set "DIST_DIR=%APP_DIR%frontend\dist"
) else (
  set "DIST_DIR=%APP_DIR%release\dist"
)
if exist "%DIST_DIR%\index.html" (
  if exist "%CATALINA_BASE%\webapps\claimcheck" (
    echo [INFO] Syncing frontend dist into webapp
    xcopy /e /i /y /d "%DIST_DIR%\*" "%CATALINA_BASE%\webapps\claimcheck\" >nul
  )
) else (
  echo [WARN] frontend dist not found. The UI will not be served until you run:
  echo        cd frontend
  echo        npm install
  echo        npm run build
)

rem ---- open the browser a few seconds later (server needs time) ----
start "" /b powershell -NoProfile -Command "Start-Sleep -Seconds 8; Start-Process '%APP_URL%'"

echo [INFO] Starting Tomcat. Keep this window open. Press Ctrl+C to stop.
echo.
call "%CATALINA_HOME%\bin\catalina.bat" run

endlocal
