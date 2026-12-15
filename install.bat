@echo off
setlocal
where py >nul 2>&1
if errorlevel 1 (
    python -X utf8 "%~dp0scripts\install_evolution.py" %*
) else (
    py -3 -X utf8 "%~dp0scripts\install_evolution.py" %*
)
if errorlevel 1 (
    echo Installation failed. See the error above.
    if "%~1"=="" pause
    exit /b 1
)
if "%~1"=="" pause
