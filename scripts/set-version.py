"""Set siphon's version everywhere it is written, so the app, the package and the extension stay one release.

    python3 scripts/set-version.py 0.5.8     # writes it
    python3 scripts/set-version.py           # says what each place has now
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
V = r"\d+\.\d+\.\d+"
# Each pattern has one group: the version itself.
PLACES = {
    "pyproject.toml": rf'(?m)^version = "({V})"',
    "src/siphon/__init__.py": rf'(?m)^__version__ = "({V})"',
    "extension/manifest.json": rf'(?m)^\s*"version": "({V})"',
    "extension/host/siphon_host.py": rf'(?m)^__version__ = "({V})"',
    "uv.lock": rf'name = "antharmaya-siphon"\nversion = "({V})"',
    "android/app/build.gradle.kts": rf'versionName = "({V})"',
}
CODE = r"versionCode = (\d+)"  # Android wants a number that only grows: 0.5.8 -> 508, 1.12.3 -> 11203


def read(root: Path = ROOT) -> dict[str, str]:
    """Every place and the version it has."""
    out = {}
    for name, pattern in PLACES.items():
        m = re.search(pattern, (root / name).read_text())
        if not m:
            raise SystemExit(f"{name}: no version found")
        out[name] = m[1]
    return out


def code(version: str) -> int:
    major, minor, patch = map(int, version.split("."))
    if minor > 99 or patch > 99:
        raise SystemExit(f"{version}: the Android number has room for two digits each")
    return major * 10_000 + minor * 100 + patch


def write(version: str, root: Path = ROOT) -> None:
    if not re.fullmatch(V, version):
        raise SystemExit(f"{version!r} isn't a version like 0.5.8")
    gradle = (root / "android/app/build.gradle.kts").read_text()
    now = int(re.search(CODE, gradle)[1])
    if code(version) < now:
        raise SystemExit(f"{version} is older than what phones already have ({now}): Android refuses to go back")
    read(root)  # every place has to be there before any is changed
    for name, pattern in PLACES.items():
        f = root / name
        s = f.read_text()
        m = re.search(pattern, s)
        f.write_text(s[: m.start(1)] + version + s[m.end(1):])
    g = root / "android/app/build.gradle.kts"
    g.write_text(re.sub(CODE, f"versionCode = {code(version)}", g.read_text(), count=1))


if __name__ == "__main__":
    if len(sys.argv) > 1:
        write(sys.argv[1])
    for place, version in read().items():
        print(f"{version}  {place}")
