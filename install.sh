#!/bin/sh
set -eu
umask 077
root=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
export PATH="${CARGO_HOME:-$HOME/.cargo}/bin:$PATH"
unset PYTHONHOME PYTHONPATH
python="$root/.work/python-3.13.18/python/bin/python3"
if [ ! -x "$python" ]; then
    if python3 -c 'import sys; import requests; sys.exit(sys.version_info < (3,12))' 2>/dev/null; then
        python=python3
    else
        case $(uname -m) in
            x86_64) arch=x86_64; sha=611aa9224aa2888f72cb561e68938a16fd6fdfef92a2bbdaee439adf54b61dca ;;
            aarch64|arm64) arch=aarch64; sha=6e0b9d535850b27141d953ebeec44a92e6bef5fe4e72987b14527e4942b1e6f9 ;;
            *) echo "Unsupported Linux architecture" >&2; exit 1 ;;
        esac
        echo "Preparing private installer Python..."
        mkdir -p "$root/.work"
        tmp=$(mktemp -d "$root/.work/bootstrap.XXXXXXXX")
        trap 'rm -rf "$tmp"' EXIT
        url="https://github.com/astral-sh/python-build-standalone/releases/download/20261211/cpython-3.13.18%2B20261211-$arch-unknown-linux-gnu-install_only_stripped.tar.gz"
        if command -v curl >/dev/null; then
            curl --proto '=https' -fsSL --retry 3 "$url" -o "$tmp/python.tgz"
        else
            wget --https-only -O "$tmp/python.tgz" "$url"
        fi
        (cd "$tmp" && echo "$sha  python.tgz" | sha256sum -c - && tar -xzf python.tgz && rm python.tgz)
        mv -T "$tmp" "$root/.work/python-3.13.18"
        trap - EXIT
    fi
fi
exec "$python" -X utf8 "$root/scripts/install_evolution.py" "$@"
