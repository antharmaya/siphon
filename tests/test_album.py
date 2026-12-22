"""Album pages: tiles told apart (video or picture), each video tile followed to its real file, stills left out."""

from __future__ import annotations

import asyncio

import pytest

from siphon.resolve import album, pagepost

PAGE = "https://files.example/a/holiday"

# A file host's album, built the common way: each tile a box with a linked preview, the name and size beside it.
WALL = """<html><head><title>Holiday · Album</title></head><body>
<header><a href="/"><img src="/logo.png" class="logo"></a><a href="/faq">FAQ</a></header>
<div class="grid">
  <div class="theItem"><a href="/f/aa11"><img src="https://cdn.files.example/thumbs/aa11.png"></a>
    <p class="theName">beach day.mp4</p><p>48.2 MB</p></div>
  <div class="theItem"><a href="/f/bb22"><img src="https://cdn.files.example/thumbs/bb22.png"></a>
    <p class="theName">sunset.jpg</p><p>2.1 MB</p><p>2024-12-22 18:45:10</p></div>
  <div class="theItem"><a href="/f/cc33"><img data-src="https://cdn.files.example/thumbs/cc33.png" src="data:,"></a>
    <span class="badge">4:21</span></div>
  <div class="theItem"><a href="/f/dd44"><span class="play-icon"></span><img src="https://cdn.files.example/thumbs/dd44.png"></a></div>
  <div class="theItem"><a href="/f/ee55" title="notes.png"><img src="https://cdn.files.example/thumbs/ee55.png"></a></div>
  <div class="theItem"><a href="https://files.example/v/ff66"><img src="https://cdn.files.example/thumbs/ff66.png"></a></div>
</div>
<footer><a href="https://elsewhere.example/a"><img src="https://elsewhere.example/ad.png"></a></footer>
</body></html>"""


def test_tiles_are_told_apart():
    got = {e.url.rsplit("/", 1)[-1]: e for e in album.entries(PAGE, WALL)}
    assert set(got) == {"aa11", "bb22", "cc33", "dd44", "ee55", "ff66"}, "the logo, the FAQ and other sites aren't tiles"
    assert {k for k, e in got.items() if e.kind == "video"} == {"aa11", "cc33", "dd44", "ff66"}
    assert got["bb22"].kind == "image", "a time of day beside a date isn't a running time"
    assert got["ee55"].kind == "image"
    assert got["aa11"].name == "beach day.mp4"
    assert got["cc33"].thumb == "https://cdn.files.example/thumbs/cc33.png"


def test_a_page_with_one_tile_is_not_an_album():
    one = '<div><a href="/f/aa11"><img src="/t.png"></a><p>a.mp4</p></div>'
    assert album.entries(PAGE, one) == []


def test_a_news_page_with_video_links_is_not_an_album():
    news = ('<div class="story video"><a href="/world/1"><img src="/a.jpg"></a><span>3:12</span></div>'
            '<div class="story video"><a href="/world/2"><img src="/b.jpg"></a><span>1:05</span></div>')
    assert album.entries("https://news.example/world", news) == []
    assert len(album.entries("https://news.example/album/world", news)) == 2, "an album's address is enough"


def test_a_tile_linking_straight_to_the_file():
    page = '<div><a href="/d/one.mp4"><img src="/t1.png"></a></div><div><a href="/d/two.mp4"><img src="/t2.png"></a></div>'
    es = album.entries(PAGE, page)
    assert [e.kind for e in es] == ["video", "video"]
    assert es[0].file == "https://files.example/d/one.mp4"


@pytest.mark.parametrize("html,want", [
    ('<video controls><source src="https://cdn.example/v/abc.mp4" type="video/mp4"></video>', "https://cdn.example/v/abc.mp4"),
    ('<video src="/stream/abc" controls></video>', "https://files.example/stream/abc"),
    ('<meta property="og:video:secure_url" content="https://cdn.example/x.webm">', "https://cdn.example/x.webm"),
    ('<a href="https://cdn.example/dl/x.mkv" download>Download</a><a href="https://cdn.example/other.mp4">x</a>', "https://cdn.example/dl/x.mkv"),
    ('<script>var player = {"file":"https:\\/\\/media.example\\/files\\/z.mp4?n=1"};</script>', "https://media.example/files/z.mp4?n=1"),
    ('<p>no video here</p><img src="/a.png">', None),
    ('<video src="http://192.168.1.1/a.mp4"></video>', None),  # a public page doesn't get to point into the local network
])
def test_the_file_an_item_page_plays(html, want):
    assert album.media_in("https://files.example/f/aa11", html) == want


def _site_album(site):
    root, base = site["root"], site["base"]
    (root / "album" / "f").mkdir(parents=True, exist_ok=True)
    (root / "album" / "f" / "one.html").write_text('<html><body><video><source src="/media/clip.mp4" type="video/mp4"></video></body></html>')
    (root / "album" / "f" / "two.html").write_text('<html><body><a href="/media/clip.mp4" download>Get it</a></body></html>')
    (root / "album" / "f" / "three.html").write_text('<html><body><div id="player"></div></body></html>')  # built by a program
    wall = (f'<div><a href="/album/f/one.html"><img src="{base}/t/one.png"></a><p>first.mp4</p></div>'
            f'<div><a href="/album/f/two.html"><img src="{base}/t/two.png"></a><span>0:06</span></div>'
            f'<div><a href="/album/f/three.html"><img src="{base}/t/three.png"></a><p>third.mp4</p></div>'
            f'<div><a href="/album/f/pic.html"><img src="{base}/t/pic.jpg"></a><p>pic.jpg</p></div>')
    return f"{base}/album/a/trip", f"<html><head><title>Trip</title></head><body>{wall}</body></html>"


def test_each_video_tile_is_followed_to_its_file(site, monkeypatch):
    page, wall = _site_album(site)
    videos = [e for e in album.entries(page, wall) if e.kind == "video"]
    assert len(videos) == 3

    async def no_browser(*a, **k):  # no Chrome here: the page built by a program stays unfound
        return None

    monkeypatch.setattr(pagepost, "look", no_browser)
    got, missed = album.follow(videos, page)
    assert [(e.url.rsplit("/", 1)[-1], f) for e, f in got] == [
        ("one.html", f"{site['base']}/media/clip.mp4"), ("two.html", f"{site['base']}/media/clip.mp4")]
    assert [e.url.rsplit("/", 1)[-1] for e in missed] == ["three.html"]


def test_album_post_saves_the_videos_and_not_their_stills(site, monkeypatch):
    page, wall = _site_album(site)

    async def seen(url, **k):
        if url == page:
            return page, "Trip", wall
        return None

    monkeypatch.setattr(pagepost, "look", seen)
    c = pagepost.probe(page)
    assert c is not None and c.info["via"] == "album"
    pieces = c.info["pieces"]
    names = [p.name for p in pieces]
    assert "first.mp4" in names and any(p.kind == "video" and p.referer.endswith("/two.html") for p in pieces)
    assert not any("/t/one.png" in p.url or "/t/two.png" in p.url or "/t/three.png" in p.url for p in pieces), "a video's still isn't a picture"
    assert any(p.url.endswith("/t/pic.jpg") and p.kind == "image" for p in pieces), "a picture tile stays a picture"
    assert c.info["videos"] == 2 and "1 video(s) whose file didn't turn up" in c.note


def test_follow_with_no_videos_does_nothing():
    assert album.follow([], PAGE) == ([], [])


def test_names():
    e = album.Entry("https://x/f/1", "video", "beach day.mp4")
    assert album.file_name(e, "https://cdn/x/abc.mp4", 1) == "beach day.mp4"
    assert album.file_name(album.Entry("https://x/f/1", "video", None), "https://cdn/x/abc.webm?t=1", 2) == "abc.webm"
    assert album.file_name(album.Entry("https://x/f/1", "video", "Clip"), "https://cdn/stream/9", 3) == "Clip.mp4"


def test_look_is_async():
    assert asyncio.iscoroutinefunction(pagepost.look)


def test_album_videos_download(site, monkeypatch, tmp_path):
    from siphon.resolve import openpost
    from siphon.validate import inspect_media_bytes

    page, wall = _site_album(site)

    async def seen(url, **k):
        return (page, "Trip", wall) if url == page else None

    monkeypatch.setattr(pagepost, "look", seen)
    c = pagepost.probe(page)
    files = openpost.download(c, tmp_path)
    videos = [f for f in files if f.suffix == ".mp4"]
    assert sorted(f.name for f in videos) == ["clip.mp4", "first.mp4"], "a tile's own name, else the file's"
    assert all(inspect_media_bytes(f).ok for f in videos)
