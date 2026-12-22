"""Open posts against tests/shared/open_posts.json; android's OpenPostsTest.kt reads the same file."""

from __future__ import annotations

import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import pytest

from siphon.cli import main
from siphon.resolve import markup, openpost

CASES = json.loads((Path(__file__).parent / "shared" / "open_posts.json").read_text(encoding="utf-8"))["cases"]


def web(case):
    asked = []

    def get(url, accept):
        asked.append(url)
        a = case["web"].get(url)
        if a is None:
            return None
        return openpost.Answer(url, a["type"], a["body"] if isinstance(a["body"], str) else json.dumps(a["body"]))
    get.asked = asked
    return get


@pytest.mark.parametrize("case", CASES, ids=lambda c: c["why"])
def test_reads(case):
    get = web(case)
    post = openpost.read(case["url"], get, case.get("cap", openpost.CAP))
    want = case["post"]
    if want is None:
        assert post is None
        return
    assert post, f"asked {get.asked}"
    got = {"via": post.via, "title": post.title, "author": post.author, "truncated": post.truncated,
           "pieces": [{"url": p.url, "kind": p.kind, "name": p.name, "preview": p.preview} for p in post.pieces]}
    assert got == want
    assert not any("/" in p.name or "\\" in p.name or p.name.startswith(".") for p in post.pieces)


def test_a_known_site_is_asked_only_when_its_address_says_so():
    for url in ("https://bsky.app/profile/a.example/post/3lbp2abcdefgh", "https://wiki.example/wiki/File:A.jpg", "https://social.example/@mira/112"):
        assert openpost.told_by_address(url), url
    for url in ("https://x.com/NASA/status/123", "https://www.instagram.com/p/abc/", "https://vimeo.com/76979871", "https://wiki.example/wiki/Rabbit"):
        assert not openpost.told_by_address(url), url


@pytest.fixture
def fedi():
    """A small server with one post: two pictures and a file that is gone."""
    png = b"\x89PNG\r\n\x1a\n" + bytes(3000)

    class H(BaseHTTPRequestHandler):
        b = 200

        def log_message(self, *a):
            pass

        def do_GET(self):
            base = f"http://127.0.0.1:{self.server.server_port}"
            note = {"@context": "https://www.w3.org/ns/activitystreams", "id": f"{base}/n/7", "type": "Note",
                    "attributedTo": f"{base}/users/mira", "content": "<p>Fog</p>", "attachment": [
                        {"type": "Document", "mediaType": "image/png", "url": f"{base}/{n}"} for n in ("a.png", "gone.png", "b.png")]}
            page = f'<html><link rel="alternate" type="application/activity+json" href="{base}/n/7"></html>'
            code, kind, body = {
                "/@mira/7": (200, "text/html", page.encode()), "/n/7": (200, "application/activity+json", json.dumps(note).encode()),
                "/a.png": (200, "image/png", png), "/b.png": (H.b, "image/png", png)}.get(self.path, (404, "text/html", b"gone"))
            self.send_response(code)
            self.send_header("Content-Type", kind)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    s = ThreadingHTTPServer(("127.0.0.1", 0), H)
    threading.Thread(target=s.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{s.server_port}", H
    s.shutdown()


def test_cli_saves_a_post_and_keeps_what_came(fedi, tmp_path):
    base, _ = fedi
    assert main([f"{base}/@mira/7", "-o", str(tmp_path), "-q"]) == 0
    assert sorted(p.name for p in tmp_path.glob("*.png")) == ["mira_7_1.png", "mira_7_3.png"]


def test_a_post_with_holes_is_not_done_and_carries_on(fedi, tmp_path, monkeypatch):
    base, server = fedi
    from siphon.download import segmented
    real = segmented.SegmentedDownloader.__init__
    monkeypatch.setattr(segmented.SegmentedDownloader, "__init__", lambda self, **k: real(self, **{**k, "retries": 0}))
    server.b = 500
    assert main([f"{base}/@mira/7", "-o", str(tmp_path), "-q"]) == 1
    assert not list(tmp_path.glob("*.png"))
    server.b = 200
    assert main([f"{base}/@mira/7", "-o", str(tmp_path), "-q"]) == 0
    assert sorted(p.name for p in tmp_path.glob("*.png")) == ["mira_7_1.png", "mira_7_3.png"]
    assert not list(tmp_path.glob(".siphon-post-*"))


def test_a_public_page_cannot_name_a_picture_on_the_local_network(fedi, monkeypatch):
    from siphon import netcheck
    base, _ = fedi
    monkeypatch.setattr(netcheck, "scope", lambda host: 0 if host == "social.example" else 2)
    monkeypatch.setattr(openpost, "read", lambda url, get, cap: openpost.Post(
        "activitypub", None, None, [openpost.Piece(f"{base}/a.png", "image", "a.png")]))
    assert openpost.probe("https://social.example/@mira/7") is None


def test_no_page_can_make_the_scanner_slow():
    start = time.monotonic()
    for page in ("<a " * 300_000, "<script>" * 100_000, "<" * 1_000_000, "<a x=\"" * 200_000, "<!--" * 200_000, "<a =" * 200_000):
        list(markup.tags(page, "a", "link"))
        markup.words(page)
    assert time.monotonic() - start < 5
