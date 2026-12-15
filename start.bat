@echo off
setlocal
cd /d "%~dp0" || exit /b 1
if not exist horizon-server.exe (
    if not exist "Evolution2\horizon-server.exe" (
        echo Run install.bat first.
        pause
        exit /b 1
    )
    cd Evolution2 || exit /b 1
)
set "HORIZON_EVOLUTION=1"
set "HORIZON_NO_UPDATE_CHECK=1"
set "HORIZON_LAUNCHER_NO_SELF_UPDATE=1"
set "HORIZON_NO_AUDIO=1"
set "HORIZON_HOME=%CD%\.horizon\home"
set "HORIZON_LAUNCHER_HOME=%CD%\.horizon\launcher"
if "%~1"=="" (
    .\horizon-server.exe run
    if errorlevel 1 (
        pause
        exit /b 1
    )
) else (
    .\horizon-server.exe %*
)
