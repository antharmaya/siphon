"""Runners must not call a job done when its output isn't real media (validate.check_outputs)."""

import functools
import http.server
import shutil
import subprocess
import threading

import pytest

from siphon import validate
from siphon.cli import main


def init_only(fragmented: bytes) -> bytes:
    """Keep only ftyp + moov of a fragmented MP4: a CMAF init segment, no media (the X sniffer bug)."""
    out, pos = b"", 0
    while pos + 8 <= len(fragmented):
        size = int.from_bytes(fragmented[pos:pos + 4], "big")
        kind = fragmented[pos + 4:pos + 8]
        if kind not in (b"ftyp", b"moov"):
            break
        out += fragmented[pos:pos + size]
        pos += size
    return out


@pytest.fixture
def media_site(tmp_path):
    root = tmp_path / "www"
    root.mkdir()
    if not shutil.which("ffmpeg"):
        pytest.skip("ffmpeg required")
    subprocess.run(["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc=size=160x120:rate=25", "-f", "lavfi",
                    "-i", "sine=frequency=440", "-t", "2", "-c:v", "libx264", "-c:a", "aac", "-shortest",
                    str(root / "real.mp4")], check=True)
    subprocess.run(["ffmpeg", "-loglevel", "error", "-i", str(root / "real.mp4"), "-c", "copy", "-movflags",
                    "frag_keyframe+empty_moov+default_base_moof", str(root / "frag.mp4")], check=True)
    # An init segment served as if it were the whole video: 200 OK, video/mp4, .mp4 path.
    (root / "fake.mp4").write_bytes(init_only((root / "frag.mp4").read_bytes()))

    class H(http.server.SimpleHTTPRequestHandler):
        def guess_type(self, path):
            return "video/mp4"

        def log_message(self, *a):
            pass

    srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), functools.partial(H, directory=str(root)))
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{srv.server_address[1]}"
    srv.shutdown()


def run(url, out, *extra):
    return main([url, "-o", str(out), "-e", "direct", "--no-netcheck", "--no-log", "-q", *extra])


def test_init_only_segment_never_counts_as_done(media_site, tmp_path):
    out = tmp_path / "out"
    assert run(f"{media_site}/fake.mp4", out) == 1
    assert not any(p.suffix == ".mp4" for p in out.iterdir() if p.is_file())
    rejected = list((out / validate.REJECTED_DIR).iterdir())
    assert len(rejected) == 1 and rejected[0].name == "fake.mp4"
    assert not validate.inspect_media_bytes(rejected[0]).ok


def test_no_validate_keeps_the_file(media_site, tmp_path):
    out = tmp_path / "out"
    assert run(f"{media_site}/fake.mp4", out, "--no-validate") == 0
    assert [p.name for p in out.iterdir() if p.is_file()] == ["fake.mp4"]


def test_real_media_passes(media_site, tmp_path):
    out = tmp_path / "out"
    assert run(f"{media_site}/real.mp4", out) == 0
    assert (out / "real.mp4").is_file() and not (out / validate.REJECTED_DIR).exists()


@pytest.mark.skipif(not shutil.which("ffprobe"), reason="ffprobe required")
def test_check_outputs_reads_streams_for_intent(tmp_path):
    clip = tmp_path / "clip.mp4"
    subprocess.run(["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc=size=160x120:rate=25", "-t", "1",
                    "-c:v", "libx264", str(clip)], check=True)
    assert validate.check_outputs([clip]).ok
    res = validate.check_outputs([clip], audio_only=True)
    assert not res.ok and any("no audio stream" in r for r in res.reasons)


def test_quarantine_keeps_both_on_name_clash(tmp_path):
    a = tmp_path / "x.mp4"
    a.write_bytes(b"1")
    (tmp_path / validate.REJECTED_DIR).mkdir()
    (tmp_path / validate.REJECTED_DIR / "x.mp4").write_bytes(b"0")
    moved = validate.quarantine([a], tmp_path)
    assert [m.name for m in moved] == ["x (1).mp4"] and not a.exists()
