#!/bin/sh
# Explicit opt-in for a disposable --native-terrain install.
set -eu
cd -- "$(dirname -- "$0")"
if [ ! -x ./horizon-server ] && [ -x Evolution2/horizon-server ]; then
    cd Evolution2
fi
if [ ! -f mods/horizon-terrain.jar ] || [ ! -f libhorizon_terrain.so ]; then
    echo "Terrain files missing. Run ./install.sh --native-terrain --dir TerrainTest in the checkout and use TerrainTest/start-fast.sh." >&2
    exit 1
fi
export HORIZON_TERRAIN=on HORIZON_TERRAIN_PIPELINE=on HORIZON_TERRAIN_PARALLEL=on
export HORIZON_TERRAIN_JVM="${HORIZON_TERRAIN_JVM:-on}"
echo "Requesting experimental terrain + parallel pipeline. Check the [Horizon terrain] server log for active status."
exec ./start.sh "$@"
