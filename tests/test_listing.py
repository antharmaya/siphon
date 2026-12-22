"""Listing a collection before downloading, and picking entries from it."""

from __future__ import annotations

import json

import pytest

from siphon import listing
from siphon.cli import main
from siphon.ytdlp import YtdlpConfig, YtdlpEngine


def test_parse_collection_keeps_item_numbers():
    d = listing.parse({"_type": "playlist", "title": "A &amp; B", "extractor_key": "X", "entries": [
        {"url": "https://v.example/1", "title": "Arc&#039;teryx", "duration": 61},
        {"url": "not-an-address"},
        {"url": "https://v.example/1", "title": "repeat"},
        {"url": "id4", "webpage_url": "https://v.example/4"}]}, cap=10)
    assert (d["kind"], d["title"], d["truncated"]) == ("collection", "A & B", False)
    assert [(e["index"], e["url"]) for e in d["entries"]] == [(1, "https://v.example/1"), (4, "https://v.example/4")]
    assert d["entries"][0]["title"] == "Arc'teryx"


def test_videos_on_one_page_stay_apart():
    # yt-dlp gives every video on an ordinary page that page's address; the three used to become one.
    page = "https://blog.example/post"
    d = listing.parse({"_type": "playlist", "webpage_url": page, "entries": [
        {"webpage_url": page, "url": "https://cdn.example/1.mp4"}, {"webpage_url": page, "url": "https://cdn.example/2.mp4"},
        {"webpage_url": page, "manifest_url": "https://cdn.example/3.m3u8"}, {"webpage_url": "https://blog.example/other"}]})
    assert [(e["index"], e["url"], e.get("referer")) for e in d["entries"]] == [
        (1, "https://cdn.example/1.mp4", page), (2, "https://cdn.example/2.mp4", page),
        (3, "https://cdn.example/3.m3u8", page), (4, "https://blog.example/other", None)]


def test_parse_channel_tabs_cap_and_single():
    tabs = {"_type": "playlist", "entries": [
        {"_type": "playlist", "entries": [{"url": "https://v.example/1"}, {"url": "https://v.example/2"}]},
        {"_type": "playlist", "entries": [{"url": "https://v.example/s1"}]}]}
    assert [e["index"] for e in listing.parse(tabs)["entries"]] == [None, None, None]
    many = {"_type": "playlist", "entries": [{"url": f"https://v.example/{i}"} for i in range(5)]}
    assert listing.parse(many, cap=5)["truncated"] is True
    assert listing.parse({**many, "playlist_count": 5}, cap=5)["truncated"] is False
    assert listing.parse({"title": "One", "duration": 3})["kind"] == "single"


@pytest.mark.parametrize("ok", ["1", "1,3,5-7", "2:10", "5-"])
def test_items_accepted(ok):
    assert listing.ITEMS_RE.fullmatch(ok)
    assert YtdlpEngine(YtdlpConfig(items=ok)).params()["playlist_items"] == ok


@pytest.mark.parametrize("bad", ["", "a", "1,,2", "--exec", "1;2"])
def test_items_refused(bad):
    assert not listing.ITEMS_RE.fullmatch(bad)


def test_cli_entries_and_bad_items(monkeypatch, capsys, tmp_path):
    monkeypatch.setattr("siphon.cli.look", lambda url, ydl: {"asked": url, **listing.parse(
        {"_type": "playlist", "title": "Talks", "entries": [{"url": "https://v.example/1", "title": "One", "duration": 3725}]})})
    assert main(["https://v.example/list", "--entries", "-o", str(tmp_path)]) == 0
    out = capsys.readouterr().out
    assert "Talks: 1 entries" in out and "1:02:05  One" in out
    assert main(["https://v.example/list", "--entries", "--json", "-o", str(tmp_path)]) == 0
    assert json.loads(capsys.readouterr().out)[0]["entries"][0]["url"] == "https://v.example/1"
    assert main(["https://v.example/list", "--items", "x", "-o", str(tmp_path)]) == 2
    assert not list(tmp_path.iterdir())
