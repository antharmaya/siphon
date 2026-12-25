"""An album page is a wall of small pictures, each leading to a page where the real thing is (2026-12-23: only the small pictures came)."""

import asyncio
import http.server
import threading
from pathlib import Path

import pytest

from siphon.resolve import pagepost
from siphon.resolve.cdp import find_chrome

PIC = '<img src="/t/{i}.png" width="200" height="200">'
FILES = ["one.mp4", "two.jpg", "three.mkv", "four.png"]

# A file host's album, built the common way. Half its cards have no name: a length, a play badge or the address says what they are.
HOST = """<html><head><title>Holiday · Album</title></head><body>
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

PAGES = {
    "/a/holiday": HOST.replace("https://files.example", "").replace("https://cdn.files.example", ""),
    "/a/straight": "".join(f'<div><a href="/d/{n}.mp4"><img src="/t{n}.png" width="200" height="200"></a></div>' for n in ("one", "two")),
    "/album/larger": "".join(f'<div><a href="/full/{n}.jpg"><img src="/t{n}.png" width="200" height="200"></a></div>' for n in ("one", "two")),
    # The link lies over the card; name, size and a date with a clock time stand beside it.
    "/a/over": "<h1>Trip</h1>" + "".join(
        f'<div class="grid"><div class="theItem"><a href="/f/x{i}" class="over"></a>{PIC.format(i=i)}<p>{n}</p><p>{i + 1}.5 MB</p><span>12:3{i}:45 20/01/2025</span></div></div>'
        for i, n in enumerate(FILES)) + '<a href="/faq/x">Help</a><a href="/a/over?page=2">2</a>',
    # Two letters for two kinds, the name only in a title.
    "/album/letters": "".join(f'<li><a href="/{"v" if n.endswith("mp4") else "i"}/{i}k" title="{n}">{PIC.format(i=i)}</a></li>' for i, n in enumerate(["a.mp4", "b.jpg", "c.jpg"])),
    # No names at all: a badge with the length says video.
    "/album/lengths": "".join(f'<div><a href="/watch/{i}">{PIC.format(i=i)}<b>0{i}:12</b></a><h3>Clip {i}</h3></div>' for i in range(1, 5)),
    # A blog's front page, a shop, and what stands beside a video are not walls.
    "/blog": "".join(f'<article><a href="/post/{i}">{PIC.format(i=i)}<h2>Story {i}</h2></a></article>' for i in range(6)),
    "/watch/1": '<video src="/v.mp4"></video>' + "".join(f'<div><a href="/watch/{i}">{PIC.format(i=i)}<b>0{i}:12</b></a></div>' for i in range(2, 8)),
    # A page of shared writing at a share address: one link (a sign-in button with its logo), and a size and a time in the text.
    "/s/t_chat": '<main><div class="turn"><p>' + "A phone backup can grow to 100 GB if every video is kept. " * 6 + '</p><p>Sent at 12:16</p></div>'
                 '<div class="bar"><a href="/auth/login"><img src="/g.png" width="20" height="20">Continue</a></div></main>',
}


# The page of one thing, in the ways sites give it: a player the page's program fills, a play button, a button two pages in, and one that opens an ad beside it.
PAGES |= {
    "/f/player": '<video id="v" width="640" height="360"></video><script>setTimeout(()=>{v.src="/media/real.mp4"},700)</script>',
    "/f/play": '<div class="player"><button class="big-play" onclick="this.parentNode.innerHTML=`<video src=/media/played.mp4 width=640 height=360></video>`">&#9654;</button></div>',
    "/f/button": '<h1>x.zip</h1><a href="/get/9" target="_blank" onclick="window.open(`/ad`)">Download</a>',
    "/get/9": '<p>Your file is ready</p><button onclick="setTimeout(()=>location.href=`/media/x.zip`,600)">Download 3.2 MB</button>',
    # The player's file comes late, from another request; one that only fetches once it plays; and a bare link with no word on it.
    "/f/late": '<video id="v" width="640" height="360"></video><a href="/faq/y">Download help</a><script>setTimeout(()=>{v.src="/media/late.mp4"},4000)</script>',
    "/f/onplay": '<div class="player"><video id="v" width="640" height="360" poster="/t.png"></video><button class="play">&#9654;</button></div>'
                 '<script>document.querySelector(".play").onclick=()=>{const m=new MediaSource();v.src=URL.createObjectURL(m);const a=new Audio("/media/blob.mp4");a.muted=true;a.play().catch(()=>{})}</script>',
    # The address in the code is unfinished; the page's program asks for a pass and adds it.
    "/f/signed": '<div id="w"></div><script>var cdn="http:\\/\\/HOST\\/locked\\/real.mp4";setTimeout(()=>{w.innerHTML=`<video><source src="${cdn}?token=ok" type="video/mp4"></video>`},900)</script>',
    "/f/bare": '<h1>clip</h1><a href="/media/bare.mp4">clip.mp4</a><a href="/faq/z">Help</a>',
    "/f/nothing": "<p>Gone</p><a href='/faq/x'>How to download</a>",
}


@pytest.fixture(scope="module")
def site():
    class H(http.server.BaseHTTPRequestHandler):
        def log_message(self, *a):
            pass

        def do_GET(self):
            if self.path.startswith("/locked/") and "token=ok" not in self.path:
                self.send_response(403)
                self.send_header("content-type", "text/html")
                self.end_headers()
                return
            if self.path.startswith(("/media/", "/locked/")):
                self.send_response(200)
                self.send_header("content-type", "application/zip" if self.path.endswith("zip") else "video/mp4")
                if self.path.endswith("zip"):
                    self.send_header("content-disposition", 'attachment; filename="x.zip"')
                self.end_headers()
                self.wfile.write(b"PK" + bytes(5000))
                return
            page = PAGES.get(self.path.split("?")[0])
            self.send_response(200 if page else 404)
            self.send_header("content-type", "text/html")
            self.end_headers()
            self.wfile.write((page or "").replace("HOST", self.headers["host"]).encode())

    s = http.server.ThreadingHTTPServer(("127.0.0.1", 0), H)
    threading.Thread(target=s.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{s.server_port}"
    s.shutdown()


def seen(url: str):
    at, _, html = asyncio.run(pagepost.look(url))
    return pagepost.wall(html)


@pytest.mark.skipif(not find_chrome(), reason="needs Chrome")
def test_each_card_says_what_stands_behind_it(site):
    w = seen(site + "/a/over")
    assert [(c["name"], c["kind"]) for c in w["cards"]] == [("one.mp4", "video"), ("two.jpg", "picture"), ("three.mkv", "video"), ("four.png", "picture")]
    assert w["cards"][0]["url"] == site + "/f/x0" and w["cards"][0]["size"] == 1572864 and w["cards"][0]["seconds"] == 0, "a time of day is no length"
    assert w["next"].endswith("/a/over?page=2")
    assert [c["kind"] for c in seen(site + "/album/letters")["cards"]] == ["video", "picture", "picture"]
    assert [(c["name"], c["kind"], c["seconds"]) for c in seen(site + "/album/lengths")["cards"]][0] == ("Clip 1", "video", 72)


@pytest.mark.skipif(not find_chrome(), reason="needs Chrome")
def test_cards_without_names_are_told_apart_too(site):
    got = {c["url"].rsplit("/", 1)[-1]: c for c in seen(site + "/a/holiday")["cards"]}
    assert {k for k, c in got.items() if c["kind"] == "video"} == {"aa11", "cc33", "dd44", "ff66"} and got["cc33"]["seconds"] == 261
    assert {k for k, c in got.items() if c["kind"] == "picture"} == {"bb22", "ee55"}
    assert [(c["name"], c["kind"]) for c in seen(site + "/a/straight")["cards"]] == [("one.mp4", "video"), ("two.mp4", "video")]


@pytest.mark.skipif(not find_chrome(), reason="needs Chrome")
def test_what_is_not_a_wall(site):
    assert seen(site + "/album/larger") is None, "small pictures of larger ones are the page's own"
    assert seen(site + "/blog") is None
    assert seen(site + "/watch/1") is None
    assert seen(site + "/s/t_chat") is None, "a size and a time in someone's writing are not a video"


@pytest.mark.skipif(not find_chrome(), reason="needs Chrome")
@pytest.mark.parametrize("page,file,given_by", [
    ("/f/player", "/media/real.mp4", "/f/player"), ("/f/play", "/media/played.mp4", "/f/play"), ("/f/button", "/media/x.zip", "/get/9"), ("/f/late", "/media/late.mp4", "/f/late"), ("/f/onplay", "/media/blob.mp4", "/f/onplay"),
    ("/f/bare", "/media/bare.mp4", "/f/bare"), ("/f/nothing", None, None)])
def test_the_page_of_one_thing_gives_it(site, page, file, given_by):
    got = asyncio.run(pagepost.find(site + page))
    assert (got and got.url) == (file and site + file)
    assert not got or got.page == site + given_by


@pytest.mark.skipif(not find_chrome(), reason="needs Chrome")
def test_an_unfinished_address_is_not_taken_for_the_file(site):
    card = {"url": site + "/f/signed", "kind": "video", "name": "real.mp4"}
    assert pagepost.quick(card, site + "/a/x", None) is None
    assert asyncio.run(pagepost.find(card["url"])).url == site + "/locked/real.mp4?token=ok"
    assert pagepost.quick({**card, "url": site + "/f/bare"}, site + "/a/x", None).url == site + "/media/bare.mp4"


def test_the_phone_runs_the_same_files():
    root = Path(__file__).parent.parent
    for name in ("wall.js", "item.js"):
        assert (root / "src/siphon/resolve" / name).read_text() == (root / "android/app/src/main/assets/page" / name).read_text(), name
