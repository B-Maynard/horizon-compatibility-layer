@echo off
setlocal
cd /d "%~dp0" || exit /b 1
if not exist horizon-server.exe if exist "Evolution2\horizon-server.exe" cd Evolution2
if not exist "mods\horizon-terrain.jar" goto missing
if not exist "horizon_terrain.dll" goto missing
set "HORIZON_TERRAIN=on"
set "HORIZON_TERRAIN_PIPELINE=on"
set "HORIZON_TERRAIN_PARALLEL=on"
if not defined HORIZON_TERRAIN_JVM set "HORIZON_TERRAIN_JVM=on"
echo Requesting experimental terrain + parallel pipeline. Check the [Horizon terrain] server log for active status.
call .\start.bat %*
exit /b %errorlevel%
:missing
echo Terrain files missing. Run install.bat --native-terrain --dir TerrainTest in the checkout and use TerrainTest\start-fast.bat.
pause
exit /b 1
