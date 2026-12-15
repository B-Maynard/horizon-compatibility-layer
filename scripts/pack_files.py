"""Resolve FTB release files and verify every local copy against the manifest."""
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
PACK = json.loads((ROOT / "targets/ftb-evolution-2.json").read_text())
WORK = ROOT / ".work" / "ftb" / str(PACK["version_id"])
BASE = "https://api.feed-the-beast.com/v1/modpacks/public/modpack"


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def verified(url, checksum, path):
    if path.is_file() and digest(path) == checksum:
        return path
    path.parent.mkdir(parents=True, exist_ok=True)
    print("Downloading", path.name, flush=True)
    with tempfile.TemporaryDirectory(dir=path.parent) as tmp:
        part = Path(tmp) / "download"
        subprocess.run(fetch_command(url, 900, part), check=True)
        if digest(part) != checksum:
            raise SystemExit(f"SHA-256 mismatch for {path.name}")
        part.replace(path)
    return path


def fetch_command(url, timeout, output=None):
    if shutil.which("curl"):
        return ["curl", "--proto", "=https", "-fsSL", "--retry", "3", "--max-time", str(timeout),
                "-o", output or "-", url]
    if shutil.which("wget"):
        return ["wget", "--https-only", "-q", "-T", str(timeout), "-t", "3", "-O", output or "-", url]
    raise SystemExit("Need curl or wget for HTTPS downloads.")


def download(url):
    return subprocess.run(fetch_command(url, 90),
                          stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=True).stdout


def obtain(f):
    digest = f["hashes"]["sha256"]
    if len(digest) != 64 or not all(x in "0123456789abcdef" for x in digest):
        raise ValueError("Invalid SHA-256")
    dest = WORK / (digest + ".jar")
    if dest.is_file() and hashlib.sha256(dest.read_bytes()).hexdigest() == digest:
        return dest
    for url in [f["url"], *f.get("mirrors", [])]:
        if not url.startswith(("https://edge.forgecdn.net/files/", "https://files.feed-the-beast.com/blob/")):
            continue
        try:
            data = download(url)
        except subprocess.CalledProcessError:
            continue
        if hashlib.sha256(data).hexdigest() == digest:
            dest.write_bytes(data)
            return dest
    raise ValueError("No verified download available")


def release():
    manifest = json.loads(download(f"{BASE}/{PACK['pack_id']}/{PACK['version_id']}"))
    versions = {x["name"]: x["version"] for x in manifest["targets"]}
    if (manifest["id"], manifest["name"], versions) != (PACK["version_id"], PACK["version"], PACK["targets"]):
        raise ValueError("FTB version differs from pinned target")
    return manifest


def stage_claim_mods(folder, ids):
    """Copy only the explicitly pinned test group, verifying cached files too."""
    WORK.mkdir(parents=True, exist_ok=True)
    folder.mkdir()
    manifest = None
    for key in ids:
        pin = PACK["claims"][key]
        cached = WORK / (pin["sha256"] + ".jar")
        if not cached.is_file() or hashlib.sha256(cached.read_bytes()).hexdigest() != pin["sha256"]:
            if not manifest:
                manifest = release()
            source, = [f for f in manifest["files"] if f["type"] == "mod" and not f["clientonly"]
                       and f["name"] == pin["name"] and f["hashes"]["sha256"] == pin["sha256"]]
            cached = obtain(source)
        data = cached.read_bytes()
        if hashlib.sha256(data).hexdigest() != pin["sha256"]:
            raise ValueError(f"Unexpected FTB JAR hash for {key}")
        (folder / pin["name"]).write_bytes(data)


def stage_claim_configs(folder):
    """Install only the two pack config files in a fresh test directory."""
    folder.mkdir()
    WORK.mkdir(parents=True, exist_ok=True)
    for name, pin in PACK["claim_configs"].items():
        cached = WORK / name
        data = cached.read_bytes() if cached.exists() else b""
        if hashlib.sha256(data).hexdigest() != pin["sha256"]:
            data = download(pin["url"])
            if hashlib.sha256(data).hexdigest() != pin["sha256"]:
                raise ValueError(f"Unexpected FTB config hash for {name}")
            cached.write_bytes(data)
        (folder / name).write_bytes(data)


def auroral_jar():
    pin = PACK["recipe_probe"]
    WORK.mkdir(parents=True, exist_ok=True)
    return obtain({"url": pin["url"], "hashes": {"sha256": pin["sha256"]}})


def stage_auroral(folder):
    (folder / "mods" / PACK["recipe_probe"]["name"]).write_bytes(auroral_jar().read_bytes())


def stage_chisel(folder):
    WORK.mkdir(parents=True, exist_ok=True)
    for key, pin in PACK["block_probe"].items():
        jar = obtain({"url": pin["url"], "hashes": {"sha256": pin["sha256"]}})
        (folder / "mods" / pin["name"]).write_bytes(jar.read_bytes())
    return folder / "mods" / PACK["block_probe"]["chisel"]["name"]
