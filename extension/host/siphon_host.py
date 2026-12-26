#!/usr/bin/env python3
"""siphon native-messaging host: the bridge between the browser extension and the CLI.

Chrome speaks native messaging over stdin/stdout: each message is a little-endian uint32
length followed by that many bytes of UTF-8 JSON. We read one request, run `siphon`, and
stream JSON progress events back in the same framing until the download finishes.

Runs as a short-lived process per connection (the extension opens one port per job), so
there is no shared state and a crash in one download can't touch another.
"""

from __future__ import annotations

import json
import os
import re
import shutil
import struct
import subprocess
import sys
import threading
from pathlib import Path

__version__ = "0.10.2"

LOG = Path(os.environ.get("SIPHON_HOST_LOG", Path.home() / ".local/share/siphon/host.log"))


def log(msg: str) -> None:
    try:
        LOG.parent.mkdir(parents=True, exist_ok=True)
        with open(LOG, "a") as f:
            f.write(msg.rstrip() + "\n")
    except OSError:
        pass


# ---- native messaging framing ------------------------------------------------

def read_message() -> dict | None:
    raw_len = sys.stdin.buffer.read(4)
    if len(raw_len) < 4:
        return None
    (length,) = struct.unpack("<I", raw_len)
    data = sys.stdin.buffer.read(length)
    return json.loads(data.decode("utf-8"))


_write_lock = threading.Lock()


def send(obj: dict) -> None:
    data = json.dumps(obj).encode("utf-8")
    with _write_lock:
        sys.stdout.buffer.write(struct.pack("<I", len(data)))
        sys.stdout.buffer.write(data)
        sys.stdout.buffer.flush()


# ---- running siphon ----------------------------------------------------------

def find_siphon() -> list[str] | None:
    if exe := (os.environ.get("SIPHON_BIN") or shutil.which("siphon")):
        return [exe]
    for cand in (Path.home() / ".local/bin/siphon", Path("/usr/local/bin/siphon")):
        if cand.exists():
            return [str(cand)]
    # Dev checkout: run the module with the repo's uv environment.
    repo = Path(__file__).resolve().parents[2]
    if (repo / "pyproject.toml").exists() and shutil.which("uv"):
        return ["uv", "run", "--project", str(repo), "siphon"]
    return None


# ---- where downloads go ------------------------------------------------------
# One answer for this computer, kept in siphon's config.json ("downloads") and shared with the command line and the
# desktop app (src/siphon/paths.py). This file runs without that package, so it reads and writes the entry itself.

CONFIG = Path(os.environ.get("SIPHON_STATE") or Path.home() / ".local/share/siphon") / "config.json"


def load_config() -> dict:
    try:
        cfg = json.loads(CONFIG.read_text())
        return cfg if isinstance(cfg, dict) else {}
    except (OSError, ValueError):
        return {}


def suggested() -> Path:
    """This computer's own Downloads folder, by the name it has in the person's language."""
    try:
        for line in (Path(os.environ.get("XDG_CONFIG_HOME") or Path.home() / ".config") / "user-dirs.dirs").read_text().splitlines():
            if line.startswith("XDG_DOWNLOAD_DIR="):
                d = Path(line.split("=", 1)[1].strip().strip('"').replace("$HOME", str(Path.home())))
                if d.is_absolute() and d != Path.home() and d.is_dir():
                    return d
    except OSError:
        pass
    return Path.home() / "Downloads"


def chosen() -> str | None:
    """The folder the person picked, or None. "." (the folder one is in) means nothing here: that is the usual one."""
    d = os.environ.get("SIPHON_DOWNLOAD_DIR") or load_config().get("downloads")
    if not isinstance(d, str) or not d:
        return None
    return str(suggested()) if d == "." else str(Path(d).expanduser())


def problem(folder: str) -> str | None:
    """Why [folder] can't be saved to, in words for the person; None when it can."""
    d = Path(folder)
    if not d.is_dir():
        return f"{tidy(folder)} isn't there now"
    return None if os.access(d, os.W_OK | os.X_OK) else f"Siphon may not write in {tidy(folder)}"


def keep(folder: str) -> str | None:
    """Keeps the person's answer for everything on this computer. Returns what is wrong with it, or None."""
    d = Path(folder).expanduser()
    if not d.is_absolute():
        return "Give the whole path, starting with / or ~"
    if not d.exists() and d.parent.is_dir():
        try:
            d.mkdir()
        except OSError:
            return f"{tidy(str(d))} can't be made there"
    if why := problem(str(d)):
        return why
    cfg = load_config()
    old = cfg.get("downloads")
    if old and old not in (".", str(d)):
        cfg["downloads_had"] = list(dict.fromkeys([old, *cfg.get("downloads_had", [])]))[:10]
    cfg["downloads"] = str(d)
    CONFIG.parent.mkdir(parents=True, exist_ok=True)
    tmp = CONFIG.with_suffix(".tmp")
    tmp.write_text(json.dumps(cfg, indent=2))
    os.replace(tmp, CONFIG)
    return None


def tidy(p: str) -> str:
    home = str(Path.home())
    return "~" + p[len(home):] if p == home or p.startswith(home + os.sep) else p


def pickers(start: str) -> list[list[str]]:
    """This desktop's own folder windows, the fitting one first."""
    title = "Where should downloads go?"
    if sys.platform == "darwin":
        return [["osascript", "-e", "on run argv", "-e", 'POSIX path of (choose folder with prompt (item 1 of argv) default location POSIX file (item 2 of argv))',
                 "-e", "end run", title, start]]
    zenity = ["zenity", "--file-selection", "--directory", f"--title={title}", f"--filename={start.rstrip('/')}/"]
    kdialog = ["kdialog", "--title", title, "--getexistingdirectory", start]
    both = [kdialog, zenity] if "KDE" in os.environ.get("XDG_CURRENT_DESKTOP", "") else [zenity, kdialog]
    return [c for c in both if shutil.which(c[0])]


def pick(start: str) -> str | None:
    """The folder the person picks in this desktop's own window; None when they close it."""
    if not Path(start).is_dir():
        start = str(Path.home())
    for cmd in pickers(start):
        try:
            r = subprocess.run(cmd, capture_output=True, text=True)
        except OSError:
            continue
        got = r.stdout.strip()
        if r.returncode == 0 and got:
            return got.rstrip("/") or "/"
        if r.returncode == 1:
            return None  # closed
    return None


def place() -> dict:
    now = chosen()
    return {"downloads": now, "suggested": str(suggested()), "home": str(Path.home()), "canPick": bool(pickers("/")),
            "problem": problem(now) if now else None}


def move_here(file: str, folder: str) -> str:
    """A file the browser just saved, put where the person wants it. Returns where it is now; the browser's place when it can't be moved."""
    src = Path(file)
    try:
        if src.is_symlink() or not src.is_file() or src.parent.resolve() == Path(folder).resolve():
            return file
        dest, n = Path(folder) / src.name, 2
        while dest.exists():
            dest, n = Path(folder) / f"{src.stem} ({n}){src.suffix}", n + 1
        shutil.move(str(src), str(dest))
        return str(dest)
    except OSError as e:
        log(f"couldn't move {file}: {e}")
        return file


# Zen, LibreWolf, Floorp and Waterfox say "Firefox" in their user agent but keep profiles elsewhere.
FIREFOX_FORKS = {"zen": "~/.zen", "librewolf": "~/.librewolf", "floorp": "~/.floorp", "waterfox": "~/.waterfox"}


def cookie_source(browser: str, parent_exe: str | None = None) -> str:
    """What to read the login cookies from. For "firefox", look at which browser started this host
    (its parent process) so a fork's own profiles are read, not Firefox's."""
    if browser != "firefox":
        return browser
    if parent_exe is None:
        try:
            parent_exe = os.readlink(f"/proc/{os.getppid()}/exe")
        except OSError:
            return browser
    for name, root in FIREFOX_FORKS.items():
        if name in parent_exe.lower() and Path(root).expanduser().is_dir():
            return f"firefox:{Path(root).expanduser()}"
    return browser


PCT = re.compile(r"(\d{1,3}(?:\.\d+)?)%")
SPEED = re.compile(r"at\s+([\d.]+\s*[KMG]i?B/s)")
SAVED = re.compile(r"(?:✓|Destination:|\[download\] )\s*(/.+?\.(?:mp4|mkv|webm|m4v|mov|m4a|mp3|aac|opus|jpg|jpeg|png|gif|webp|avif))(?:\s|$)")


def run_download(req: dict) -> None:
    base = find_siphon()
    if not base:
        send({"event": "error", "message": "siphon CLI not found (set SIPHON_BIN or install it)"})
        return
    folder = chosen() or str(suggested())
    if req.get("ask"):
        folder = pick(folder)
        if not folder:
            send({"event": "error", "message": "Nothing was downloaded", "cancelled": True})
            return
    elif not chosen():
        if req.get("sub"):  # "its own folder in Downloads", picked before this program was connected
            folder = str(suggested() / "Siphon")
        Path(folder).mkdir(parents=True, exist_ok=True)
    if why := problem(folder):  # unplugged, renamed: said, and never put somewhere else instead
        send({"event": "error", "message": why, "folder": True})
        return
    outdir = Path(folder)
    # Prefer the specific stream the user clicked; fall back to the page URL (siphon resolves it).
    target = req.get("media") or req.get("page")
    if not target:
        send({"event": "error", "message": "no URL given"})
        return
    cmd = [*base, target, "-o", str(outdir), "-P", req.get("preset", "best")]
    if req.get("audioOnly"):
        cmd.append("-x")
    if req.get("video"):
        cmd.append("--no-gallery")  # the click was on a video: skip the image-post check
    # Logged-in sites (X/Instagram image posts, age-gated video) need the browser's cookies.
    # The extension sends which browser it is; SIPHON_COOKIES_BROWSER overrides, "none" disables.
    cookies = os.environ.get("SIPHON_COOKIES_BROWSER") or req.get("browser")
    if cookies and cookies.lower() not in ("none", "off", ""):
        cmd += ["--cookies-from-browser", cookie_source(cookies.lower()), "--cookies-optional"]
    # A direct media URL from the page may 403 without the page context; pass the page too
    # by preferring it when the click was the page-level button (media is None).
    env = dict(os.environ)
    log(f"run: {' '.join(cmd)}")
    send({"event": "resolving", "message": "finding the stream…"})

    # siphon records every saved file in <outdir>/siphon.jsonl. Reading that back is exact and
    # unaffected by console line-wrapping, which can split a long "✓ /path" across two lines and
    # defeat stdout parsing. Snapshot the log's size now; new records are from this run.
    prov = outdir / "siphon.jsonl"
    prov_before = prov.stat().st_size if prov.exists() else 0

    code, saved_files, out = stream(cmd, env)
    if code == 2 and "--cookies-optional" in cmd and any("unrecognized arguments" in x for x in out):
        # The siphon this host runs is older than the host (an upgrade left them out of step): retry without
        # the newer flag rather than fail every click.
        log("siphon predates --cookies-optional; retrying without it")
        cmd.remove("--cookies-optional")
        code, saved_files, out = stream(cmd, env)
    if code is None:
        return
    if code != 0:
        send({"event": "error", "message": f"siphon exited with code {code} (see {LOG})"})
        return

    files = read_saved(prov, prov_before, outdir) or saved_files
    if len(files) > 1:
        send({"event": "done", "file": f"{len(files)} files in {outdir}", "files": files})
    else:
        send({"event": "done", "file": files[0] if files else f"(saved to {outdir})"})


def stream(cmd: list[str], env: dict) -> tuple[int | None, list[str], list[str]]:
    """Run siphon, relaying progress to the browser. Returns (exit code or None if it didn't start,
    stdout-parsed saved files, the last lines of output)."""
    try:
        proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, env=env,
                                text=True, bufsize=1)
    except OSError as e:
        send({"event": "error", "message": f"couldn't launch siphon: {e}"})
        return None, [], []

    saved_files = []  # stdout-parsed, used only if the provenance log is empty (e.g. --no-log)
    last_pct = -1
    tail: list[str] = []
    for line in proc.stdout:
        line = line.rstrip()
        if not line:
            continue
        tail = (tail + [line])[-20:]
        log("  " + line)
        if ("✓" in line or "Destination:" in line) and (m := SAVED.search(line)):
            saved_files.append(m.group(1))
            continue
        if m := PCT.search(line):
            pct = float(m.group(1))
            if pct - last_pct >= 1 or pct >= 100:
                last_pct = pct
                spd = SPEED.search(line)
                send({"event": "progress", "percent": pct, "speed": spd.group(1) if spd else None})
        elif "watching the network" in line or "finding" in line.lower() or "Chrome" in line:
            send({"event": "resolving", "message": "finding the stream…"})

    return proc.wait(), saved_files, tail


def read_saved(prov: Path, since: int, outdir: Path) -> list[str]:
    """Full paths of the files this run recorded in siphon.jsonl (new records only)."""
    if not prov.exists():
        return []
    out = []
    try:
        with open(prov) as f:
            f.seek(since)
            for line in f:
                line = line.strip()
                if not line:
                    continue
                try:
                    rec = json.loads(line)
                except ValueError:
                    continue
                name = rec.get("file")
                if name:
                    out.append(str(outdir / name))
    except OSError:
        pass
    return out


def main() -> None:
    try:
        msg = read_message()
    except Exception as e:
        send({"event": "error", "message": f"bad message: {e}"})
        return
    if msg is None:
        return
    action = msg.get("action")
    if action == "hello":
        send({"event": "hello", "version": __version__, **place()})
    elif action == "pick":  # this desktop's folder window; the answer is kept only by "keep"
        send({"event": "picked", "folder": pick(msg.get("start") or chosen() or str(suggested()))})
    elif action == "keep":
        why = keep(str(msg.get("folder") or ""))
        send({"event": "kept", "ok": not why, "problem": why, **place()})
    elif action == "move":
        folder = pick(chosen() or str(suggested())) if msg.get("ask") else chosen()
        why = problem(folder) if folder else None
        file = str(msg.get("file") or "")
        send({"event": "moved", "file": move_here(file, folder) if folder and not why else file, "problem": why})
    elif action == "download":
        run_download(msg)
    else:
        send({"event": "error", "message": f"unknown action: {action}"})


if __name__ == "__main__":
    main()
