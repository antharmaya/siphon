"""Siphon's own picture engine: which pictures are the post's, and where their largest copies are."""

import pytest

from siphon.resolve import pagepost as pp


@pytest.mark.parametrize("shown,first", [
    ("https://i.pinimg.com/736x/a7/66/56/a.jpg", "https://i.pinimg.com/originals/a7/66/56/a.jpg"),
    ("https://cdna.artstation.com/p/assets/images/images/104/720/872/large/x-01.jpg?17", "https://cdna.artstation.com/p/assets/images/images/104/720/872/8k/x-01.jpg?17"),
    ("https://mir-s3-cdn-cf.behance.net/project_modules/max_3840_webp/a51.jpg", "https://mir-s3-cdn-cf.behance.net/project_modules/source/a51.jpg"),
    ("https://pbs.twimg.com/media/G?format=jpg&name=small", "https://pbs.twimg.com/media/G?format=jpg&name=orig"),
    ("https://upload.wikimedia.org/wikipedia/commons/thumb/4/47/Mars.jpg/320px-Mars.jpg", "https://upload.wikimedia.org/wikipedia/commons/4/47/Mars.jpg"),
    ("https://live.staticflickr.com/5548/9460188482_677427acae.jpg", "https://live.staticflickr.com/5548/9460188482_677427acae_b.jpg"),
    ("https://blog.example/_next/image?url=%2Fimg%2Fsea.png&w=640&q=75", "https://blog.example/img/sea.png"),
    ("https://blog.example/up/sea-300x200.jpg", "https://blog.example/up/sea.jpg"),
    ("https://other.example/736x/a.jpg", "https://other.example/736x/a.jpg"),
])
def test_the_largest_copy_first_and_the_shown_one_last(shown, first):
    c = pp.copies(shown)
    assert c[0] == first and c[-1] == shown


def test_a_posts_own_pictures_are_told_from_the_ones_that_lead_on():
    more = "".join(f'<a href="/post/{i}"><img src="/m/more{i}.jpg" data-siphon="640x480"></a>' for i in range(1, 9))
    own, others = pp.read("https://art.example/post/77", '<img src="/m/one.jpg" data-siphon="1200x900"><a href="/post/77/media/2">'
                          f'<img src="/m/two.jpg" data-siphon="900x1200"></a><img src="/m/face.jpg" data-siphon="150x150">{more}')
    assert own == ["https://art.example/m/one.jpg", "https://art.example/m/two.jpg"] and len(others) == 8
    assert len(pp.read("https://art.example/", more)[0]) == 8, "a page of nothing but links to pictures holds those"


def test_the_posts_below_a_post_are_not_it():
    page = "".join(f'<article><img src="/m/{i}.jpg" data-siphon="800x800"></article>' for i in range(1, 5))
    assert pp.read("https://blog.example/post/1/x", page)[0] == ["https://blog.example/m/1.jpg"]
    assert len(pp.read("https://blog.example/", page)[0]) == 4, "on the front page they are all wanted"


@pytest.mark.parametrize("title,wall", [
    ("Instagram", True), ("Login • Instagram", True), ("Facebook - Log In or Sign Up", True), ("Just a moment...", True),
    ("Reddit - Prove your humanity", True), ("A log in the river", False), ("Mars at dawn", False), (None, False),
])
def test_a_sites_door_is_not_the_post(title, wall):
    post = "https://www.instagram.com/p/CUb/"
    assert pp.is_wall(title, post, post) is wall
    assert pp.is_wall(title, "https://www.instagram.com/accounts/login/?next=x", post)


def test_a_wrong_guess_costs_a_request_and_never_a_picture(tmp_path, monkeypatch):
    from siphon.download import segmented
    from siphon.models import Candidate
    from siphon.resolve import openpost

    asked = []

    class Fake:
        def __init__(self, **kw): ...

        def download(self, url, dest, headers, page=None):
            asked.append(url)
            if "8k" in url:
                raise RuntimeError("404")
            dest.write_bytes(b"<html>no</html>" if "4k" in url else b"\xff\xd8\xff\xe0 a picture")

    monkeypatch.setattr(segmented, "SegmentedDownloader", Fake)
    piece = openpost.Piece("https://a.example/large/x.jpg", "image", "x.jpg", larger=["https://a.example/8k/x.jpg", "https://a.example/4k/x.jpg"])
    c = Candidate(url="https://a.example/p/1", kind="gallery", source="open", info={"pieces": [piece]})
    out = openpost.download(c, tmp_path)
    assert [f.name for f in out] == ["x.jpg"] and out[0].read_bytes().startswith(b"\xff\xd8")
    assert [u.split("/")[3] for u in asked] == ["8k", "4k", "large"]


def test_siphon_runs_without_any_gpl_part():
    """What siphon asks for, and the FFmpeg it fetches."""
    import tomllib
    from pathlib import Path

    need = " ".join(tomllib.loads((Path(__file__).parents[1] / "pyproject.toml").read_text())["project"]["dependencies"])
    assert "gallery" not in need and "mutagen" not in need and "yt-dlp[" not in need  # its [default] brings mutagen
    from siphon.tools import _ffmpeg_src

    for key in ("linux-x64", "linux-arm64", "win-x64"):
        assert "-lgpl" in _ffmpeg_src(key)[0]
