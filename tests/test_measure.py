"""Versions a site doesn't describe are measured, never passed over (2026-12-22: a reel came at a fifth of its data)."""

import shutil
import subprocess

import pytest

from siphon import measure
from siphon.resolve import follow, pagepost

FF = shutil.which("ffmpeg")


@pytest.mark.skipif(not FF, reason="needs ffmpeg")
@pytest.mark.parametrize("front", [True, False])
def test_a_files_first_bytes_say_what_it_is(tmp_path, monkeypatch, front):
    f = tmp_path / "a.mp4"
    subprocess.run([FF, "-v", "error", "-f", "lavfi", "-i", "testsrc2=s=640x360:r=25:d=2", "-f", "lavfi", "-i", "sine=d=2", "-c:v", "mpeg4", "-c:a", "aac",
                    *(["-movflags", "+faststart"] if front else []), str(f)], check=True)
    data = f.read_bytes()
    monkeypatch.setattr(measure, "HEAD", 40_000)
    monkeypatch.setattr(measure, "_ask", lambda ydl, fmt, a, z: (data[a:z + 1], len(data)))
    got = measure.measure(None, {"url": "https://a.example/x.mp4"})
    assert (got["width"], got["height"], got["acodec"], got["filesize"]) == (640, 360, "mp4a", len(data))
    assert abs(got["seconds"] - 2) < 0.1 and abs(got["fps"] - 25) < 0.5


def _formats():
    return [{"format_id": "a", "url": "https://c/a", "ext": "m4a", "vcodec": "none", "acodec": "mp4a", "tbr": 57},
            {"format_id": "dash", "url": "https://c/d", "ext": "mp4", "height": 608, "width": 1080, "vcodec": "vp09.00", "acodec": "none", "tbr": 92},
            {"format_id": "1", "url": "https://c/1", "ext": "mp4"}, {"format_id": "2", "url": "https://c/2", "ext": "mp4"}]


@pytest.mark.parametrize("tbr,height,first", [(368, 608, True), (100, 608, False), (900, 360, False)])
def test_the_one_that_holds_clearly_more_goes_first(monkeypatch, tbr, height, first):
    monkeypatch.setattr(measure, "measure", lambda y, f: {"width": 1080, "height": height, "vcodec": "avc1", "acodec": "mp4a", "tbr": tbr, "filesize": 9, "seconds": 9.3})
    info = {"formats": _formats()}
    measure.fill_in(None, info)
    assert [f["format_id"] for f in info["formats"]] == ["a", "dash", "1"], "the same file twice is one"
    assert ("quality" in info["formats"][2]) is first


def test_what_cannot_be_measured_stays_as_it_was(monkeypatch):
    def no(y, f):
        raise OSError("gone")

    monkeypatch.setattr(measure, "measure", no)
    info = {"formats": _formats()}
    measure.fill_in(None, info)
    assert info == {"formats": _formats()}


def test_every_slide_of_a_post_and_none_of_the_ones_around():
    img = lambda n: {"image_versions2": {"candidates": [{"url": f"https://c/{n}-s.jpg", "width": 320, "height": 400}, {"url": f"https://c/{n}.jpg", "width": 1080, "height": 1350}]}}  # noqa: E731
    import json

    html = "<script type=\"application/json\">" + json.dumps({"a": [{"code": "OTHER123", "carousel_media": [img("x")] * 5}, {"m": {"code": "DgqSvVqn29N", "carousel_media": [
        img("a"), {**img("f"), "video_versions": [{"url": "https://c/f.mp4", "width": 720, "height": 1280}]}]}}]}) + "</script>"
    assert pagepost.slides("https://www.instagram.com/p/DgqSvVqn29N/", html) == [("https://c/a.jpg", "image", "https://c/a.jpg"), ("https://c/f.mp4", "video", "https://c/f.jpg")]
    assert pagepost.tells_all("https://www.instagram.com/p/DgqSvVqn29N/") and not pagepost.tells_all("https://www.instagram.com/reel/DaJ2jP-pJef/")


def test_only_share_links_are_followed(monkeypatch):
    monkeypatch.setattr(follow.httpx, "Client", lambda **k: pytest.fail("asked the network"))
    for u in ("https://www.instagram.com/p/DgqSvVqn29N/", "https://example.com/share/1"):
        assert follow.real(u) == u
