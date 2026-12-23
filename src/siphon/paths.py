"""Where siphon keeps its state — one place, overridable for tests and portable installs.

    $SIPHON_STATE  (default ~/.local/share/siphon)   queue, config, serve token
    $SIPHON_TOOLS  (default $SIPHON_STATE/bin)        binaries siphon fetched for you
                   (not SIPHON_BIN: the extension host uses that for the siphon executable)
"""

from __future__ import annotations

import json
import os
from pathlib import Path

STATE = Path(os.environ.get("SIPHON_STATE", Path.home() / ".local/share/siphon"))
BIN = Path(os.environ.get("SIPHON_TOOLS", STATE / "bin"))
CONFIG = STATE / "config.json"


def use_managed_bin() -> None:
    """Append siphon's bin dir to PATH so yt-dlp, rclone lookups etc. find fetched tools.
    Append, not prepend: a newer system ffmpeg must still win (see tools.py)."""
    parts = os.environ.get("PATH", "").split(os.pathsep)
    if str(BIN) not in parts:
        os.environ["PATH"] = os.pathsep.join([p for p in parts if p] + [str(BIN)])


def load_config() -> dict:
    try:
        return json.loads(CONFIG.read_text())
    except (OSError, ValueError):
        return {}


def save_config(cfg: dict) -> None:
    CONFIG.parent.mkdir(parents=True, exist_ok=True)
    tmp = CONFIG.with_suffix(".tmp")
    tmp.write_text(json.dumps(cfg, indent=2))
    os.replace(tmp, CONFIG)


# ---- where downloads go: asked once, one answer for the command line, the desktop app and the browser button ----
# The button's helper (extension/host/siphon_host.py) runs without this package and reads the same "downloads" entry.

HERE = "."  # the folder a command is run in, each time


def suggested_downloads() -> Path:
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


def chosen_downloads() -> str | None:
    """What the person answered: a folder, `HERE`, or None when nobody has asked yet."""
    if d := os.environ.get("SIPHON_DOWNLOAD_DIR"):
        return str(Path(d).expanduser())
    d = load_config().get("downloads")
    return d if isinstance(d, str) and d else None


class FolderProblem(Exception):
    """A folder that can't be used, in words for the person."""


def usable(folder: str | Path, make: bool = False) -> Path:
    """[folder] as a place to save to. Raises FolderProblem when it isn't one; [make] creates it when only its last part is missing."""
    d = Path(folder).expanduser()
    if not d.is_absolute():
        raise FolderProblem("Give the whole path, starting with / or ~")
    if not d.exists():
        if not make or not d.parent.is_dir():
            raise FolderProblem(f"{tidy(d)} isn't there")
        try:
            d.mkdir()
        except OSError:
            raise FolderProblem(f"{tidy(d)} can't be made there") from None
    if not d.is_dir():
        raise FolderProblem(f"{tidy(d)} is a file, not a folder")
    if not os.access(d, os.W_OK | os.X_OK):
        raise FolderProblem(f"Siphon may not write in {tidy(d)}")
    return d


def choose_downloads(answer: str | Path) -> str:
    """Keeps the person's answer for everything on this computer. Raises FolderProblem."""
    kept = HERE if str(answer) == HERE else str(usable(answer, make=True))
    cfg = load_config()
    if (old := cfg.get("downloads")) and old not in (HERE, kept):  # what was saved there is still served to the phone page
        cfg["downloads_had"] = list(dict.fromkeys([old, *cfg.get("downloads_had", [])]))[:10]
    cfg["downloads"] = kept
    save_config(cfg)
    return kept


def tidy(p: str | Path) -> str:
    """A path the way people write it: ~ for home."""
    s, home = str(p), str(Path.home())
    return "~" + s[len(home):] if s == home or s.startswith(home + os.sep) else s

