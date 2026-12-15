#!/bin/sh
set -eu
umask 077
cd -- "$(dirname -- "$0")"
if [ ! -x ./horizon-server ]; then
    [ -x Evolution2/horizon-server ] || { echo "Run ./install.sh first." >&2; exit 1; }
    cd Evolution2
fi
export HORIZON_EVOLUTION=1 HORIZON_NO_UPDATE_CHECK=1 HORIZON_LAUNCHER_NO_SELF_UPDATE=1 HORIZON_NO_AUDIO=1
export HORIZON_HOME="$PWD/.horizon/home" HORIZON_LAUNCHER_HOME="$PWD/.horizon/launcher"
export XDG_DATA_HOME="$PWD/.horizon/data" XDG_CONFIG_HOME="$PWD/.horizon/config"
if [ "$#" -eq 0 ]; then set -- run; fi
exec ./horizon-server "$@"
