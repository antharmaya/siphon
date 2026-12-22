"""The phone's page listener (android/app/src/main/assets/page/listen.js), run by Node in a make-believe browser."""

import shutil
import subprocess
from pathlib import Path

import pytest


@pytest.mark.skipif(shutil.which("node") is None, reason="needs Node")
def test_page_listener():
    here = Path(__file__).parent
    r = subprocess.run(["node", "--test", str(here / "js" / "listen.test.mjs")], capture_output=True, text=True, timeout=60)
    assert r.returncode == 0, r.stdout[-4000:] + r.stderr[-1000:]
