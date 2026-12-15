#!/bin/sh
set -eu
root=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
export PATH="${CARGO_HOME:-$HOME/.cargo}/bin:$PATH"
exec python3 -X utf8 "$root/scripts/install_evolution.py" "$@"
