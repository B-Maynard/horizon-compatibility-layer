"""Select Java runtime inputs independently of Horizon's 26.3 engine pin."""
import json
import os
from pathlib import Path
import shlex

ROOT = Path(__file__).resolve().parents[1]
FTB = json.loads((ROOT / "targets/ftb-evolution-2.json").read_text())


def profile(version=None):
    pins = dict(line.split("=", 1) for line in (ROOT / "versions.env").read_text().splitlines() if "=" in line)
    version = version or os.environ.get("HORIZON_TARGET", FTB["targets"]["minecraft"])
    if version == "26.1.2":
        if FTB["targets"]["minecraft"] != version or FTB["targets"]["neoforge"] != "26.1.2.130":
            raise ValueError("Review loader pins for the new FTB release")
        pins.update(MINECRAFT=version, NEOFORGE=FTB["targets"]["neoforge"], NEOFORM="26.1.2-1",
                    FML_LOADER="11.0.15", NEO_DIR="neo-26.1.2", PROTOCOL="775",
                    NEOFORGE_INSTALLER_SHA256="69f726f2cb88755cb2a3d1dfb1cd36639594e511af00e5e242ed79122a29723f")
    elif version == pins["MINECRAFT"]:
        pins.update(NEO_DIR="neo", PROTOCOL="777")
    else:
        raise ValueError(f"Unsupported HORIZON_TARGET {version!r}")
    return pins


if __name__ == "__main__":
    for key, value in profile().items():
        print(f"{key}={shlex.quote(value)}")
