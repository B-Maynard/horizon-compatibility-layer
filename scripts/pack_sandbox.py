"""Shared Linux isolation for full-pack harnesses."""
import os
from pathlib import Path
import shutil

from neo_profile import ROOT, profile
from pack_files import digest

NEO = ROOT / ".work" / profile("26.1.2")["NEO_DIR"]


def mod_hashes(game):
    return {p.name: digest(p) for p in sorted((game / "mods").glob("*.jar"))}


def sandbox(game):
    home = Path(os.environ["JAVA_HOME"]).resolve()
    command = [
        "bwrap", "--die-with-parent", "--new-session", "--unshare-all", "--clearenv",
        "--ro-bind", "/usr", "/usr", "--symlink", "usr/lib", "/lib", "--symlink", "usr/bin", "/bin",
        "--symlink", "usr/lib64", "/lib64", "--tmpfs", "/tmp", "--proc", "/proc", "--dev", "/dev",
        "--ro-bind", "/etc/ld.so.cache", "/etc/ld.so.cache", "--ro-bind", "/etc/hosts", "/etc/hosts",
        "--ro-bind", home, "/jdk", "--bind", game, "/game",
        "--ro-bind", NEO / "libraries", "/game/libraries", "--chdir", "/game"
    ]
    # Debian/Ubuntu OpenJDK symlinks security data outside JAVA_HOME. Expose only
    # those read-only target directories so Java works without mounting all /etc.
    for link in (home / "conf/security/java.security", home / "lib/security/cacerts"):
        if link.is_symlink():
            target = link.resolve()
            if not target.is_relative_to(home):
                command.extend(["--ro-bind", target.parent, target.parent])
    env = dict(HOME="/tmp", PATH="/jdk/bin:/usr/bin", JAVA_HOME="/jdk", LANG="C.UTF-8",
               XDG_DATA_HOME="/tmp/data", XDG_CONFIG_HOME="/tmp/config", HORIZON_HOME="/tmp/horizon",
               HORIZON_LAUNCHER_HOME="/tmp/launcher", HORIZON_LAUNCHER_NO_SELF_UPDATE="1", HORIZON_NO_AUDIO="1")
    for key, value in env.items():
        command.extend(["--setenv", key, value])
    return command


def display():
    from client_fixture import CLIENT
    command = [
        "--dir", "/tmp/.X11-unix", "--ro-bind", Path("/usr/bin/awk").resolve(), "/etc/alternatives/awk",
        "--ro-bind", CLIENT, "/client", "--ro-bind", "/etc/fonts", "/etc/fonts",
        "--setenv", "PATH", "/jdk/bin:/x11:/usr/bin",
        "--setenv", "LIBGL_ALWAYS_SOFTWARE", "1",
        "--setenv", "ALSOFT_DRIVERS", "null", "--setenv", "LP_NUM_THREADS", "2",
    ]
    for name in ("Xvfb", "xvfb-run"):
        program = shutil.which(name)
        if not program:
            raise RuntimeError(f"Missing {name} on PATH")
        command.extend(["--ro-bind", program, "/x11/" + name])
    return command


def client_args(game, heap, mount="/game", name="Owner"):
    from client_fixture import CLIENT, client_command
    args = client_command(game, heap, optimized=True, name=name)
    args = [str(a).replace(str(CLIENT), "/client").replace(str(game), mount) for a in args]
    args[0] = "/jdk/bin/java"
    return ["/x11/xvfb-run", "-a", "-e", "/dev/stderr", "-s", "-screen 0 1024x768x24", *args]
