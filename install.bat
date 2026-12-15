@echo off
setlocal EnableExtensions DisableDelayedExpansion
set "ROOT=%~dp0"
set "PYDIR=%ROOT%.work\python-3.13.18"
set "PY=%PYDIR%\python\python.exe"
if exist "%PY%" goto ready

rem Do not start Windows' Store aliases or depend on a system Python/py launcher.
echo Preparing private installer Python...
powershell.exe -NoLogo -NoProfile -NonInteractive -Command ^
  "$ErrorActionPreference='Stop'; $ProgressPreference='SilentlyContinue';" ^
  "$url='https://github.com/astral-sh/python-build-standalone/releases/download/20261211/cpython-3.13.18%%2B20261211-x86_64-pc-windows-msvc-install_only_stripped.tar.gz';" ^
  "$sha='4a00e4412e88a7fd2ca85331432f975f1da007e125b304a36c5b21a7a443bdfc';" ^
  "$tmp=$env:PYDIR+'.'+[guid]::NewGuid(); $file=$tmp+'.tgz';" ^
  "try { [void][IO.Directory]::CreateDirectory($tmp);" ^
  "Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $file;" ^
  "if ((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ne $sha) { throw 'Python SHA-256 mismatch' };" ^
  "tar.exe -xzf $file -C $tmp; if ($LASTEXITCODE -ne 0) { throw 'Cannot unpack Python' };" ^
  "if (!(Test-Path -LiteralPath (Join-Path $tmp 'python\python.exe'))) { throw 'Incomplete Python archive' };" ^
  "[IO.Directory]::Move($tmp,$env:PYDIR)" ^
  "} finally { foreach ($p in @($tmp,$file)) { if (Test-Path -LiteralPath $p) { Remove-Item -Force -Recurse -LiteralPath $p } } }"
if errorlevel 1 goto failed
:ready
set "PYTHONHOME="
set "PYTHONPATH="
"%PY%" -X utf8 "%ROOT%scripts\install_evolution.py" %*
if errorlevel 1 goto failed
if "%~1"=="" pause
exit /b 0
:failed
echo Installation failed. See the error above.
if "%~1"=="" pause
exit /b 1
