"""The out-of-sight browser opens no new window (resolve/sniff.py NO_WINDOWS_JS), run by Node in a make-believe page."""

import shutil
import subprocess
from pathlib import Path

import pytest


@pytest.mark.skipif(shutil.which("node") is None, reason="needs Node")
def test_no_windows():
    here = Path(__file__).parent
    r = subprocess.run(["node", "--test", str(here / "js" / "windows.test.mjs")], capture_output=True, text=True, timeout=60)
    assert r.returncode == 0, r.stdout[-4000:] + r.stderr[-1000:]
