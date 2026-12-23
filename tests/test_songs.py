import json

import pytest

from siphon.resolve import songs
from siphon.resolve.songs import Copy, Song


def page(**kv: str) -> str:
    return "".join(f'<meta property="{k.replace("__", ":")}" content="{v}"/>' for k, v in kv.items())


def test_a_song_is_read_from_its_page():
    assert songs.parse(page(og__type="music.song", og__title="Don&#39;t Stop", og__description="Ana · An Album · Song · 1987", music__duration="214")) \
        == Song("Don't Stop", "Ana", 214.0)
    assert songs.parse(page(description="Listen. Duration: 3:34", og__type="music.song", og__title="Never by Rick on Apple\u00a0Music")) == Song("Never", "Rick", 214.0)
    assert songs.parse(page(og__type="music.song", og__title="Michael Jackson - Billie Jean")) == Song("Billie Jean", "Michael Jackson")
    assert songs.parse(page(og__type="music.playlist", og__title="Mix")) is None


def test_which_links_name_songs():
    for yes in ("https://open.spotify.com/intl-de/track/2y8mkajKikV5S1PRCMQ5WL?si=x", "https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M",
                "https://www.deezer.com/en/album/302127", "https://music.apple.com/in/album/x/1?i=2"):
        assert songs.knows(yes), yes
    for no in ("https://open.spotify.com/show/2y8m", "https://open.spotify.com/", "https://example.com/track/1", "https://www.deezer.com/en/show/1"):
        assert not songs.knows(no), no


def test_a_list_is_each_of_its_songs():
    e = {"type": "album", "name": "Warm", "trackList": [
        {"uri": "spotify:track:a1", "title": "One", "subtitle": "Ana,\u00a0Bo", "duration": 85400, "entityType": "track"},
        {"uri": "spotify:episode:e", "title": "Talk", "subtitle": "Ana", "duration": 1, "entityType": "episode"},
        {"uri": "spotify:track:b2", "title": "Two", "subtitle": "Ana", "duration": 2000, "entityType": "track"}]}
    s = {"props": {"pageProps": {"state": {"data": {"entity": e}}}}}
    got = songs.parse_list(f'<script id="__NEXT_DATA__" type="application/json">{json.dumps(s)}</script>')
    assert got and got.name == "Warm" and [(x.title, x.artist, x.seconds, x.album) for x in got.songs] == [("One", "Ana, Bo", 85.4, "Warm"), ("Two", "Ana", 2.0, "Warm")]
    assert songs.parse_list("<html></html>") is None


def test_the_song_itself_comes_before_other_recordings():
    found = [Copy("live", "Michael Jackson - Billie Jean (Live)", "Michael Jackson", 299), Copy("cover", "Billie Jean cover", "Someone", 294),
             Copy("real", "Michael Jackson - Billie Jean (Official Video)", "Michael Jackson", 295), Copy("no", "Cats", "Cats", 10)]
    assert [c.url for c in songs.rank(Song("Billie Jean", "Michael Jackson", 294), found)][0] == "real"
    assert songs.rank(Song("Billie Jean (Live)", "Michael Jackson", 299), found)[0].url == "live"


def test_a_published_recording_is_taken_only_when_everything_agrees():
    remix = Song("KALYANI (with Shreya Ghoshal) - Remix", "ARJN, KDS, FIFTY4, Shreya Ghoshal", 269.4)
    by = {"artists": ["ARJN", "KDS"], "channel": "ARJN"}
    assert songs.is_it(remix, {"duration": 269, "track": "KALYANI (Remix)", **by})
    assert not songs.is_it(remix, {"duration": 234, "track": "KALYANI", **by}), "the song without the remix"
    assert not songs.is_it(remix, {"duration": 269, "track": "KALYANI", **by}), "the same length, another recording"
    assert not songs.is_it(remix, {"duration": 269, "track": "KALYANI (Remix)", "artists": ["Someone"]}), "somebody else's"
    assert not songs.is_it(remix, {"track": "KALYANI (Remix)", **by}), "a length nobody can check"


def test_a_song_is_pointed_at_and_nothing_is_fetched_unasked(tmp_path, monkeypatch, capsys):
    from siphon import cli, events

    song = Song("Never", "Rick", 214.0)
    places = [{"url": "https://www.youtube.com/watch?v=abcdefghijk", "title": "Never", "by": "Rick", "seconds": 214, "official": True}]
    monkeypatch.setattr(songs, "read", lambda url, proxy=None: songs.Songs(song.name, [song], 1))
    monkeypatch.setattr(songs, "offers", lambda *a, **k: places)
    took, said = [], []
    monkeypatch.setattr(songs, "download", lambda c, *a, **k: took.append(c.info["from"]) or [])
    monkeypatch.setattr(events, "emit", lambda event, **f: said.append((event, f)))
    link = "https://open.spotify.com/track/2y8mkajKikV5S1PRCMQ5WL"
    assert cli.main([link, "-o", str(tmp_path)]) != 0 and not took
    there = dict(said)["elsewhere"]
    assert there["why"] == "Spotify plays this song only in its own app." and there["places"] == places
    cli.main([link, "-o", str(tmp_path), "--from", places[0]["url"], "--no-validate"])
    assert took == [places[0]["url"]], "the one that was picked"


def test_a_picked_place_travels_as_a_format():
    from siphon import jobs

    assert jobs.build_args({"url": "x", "audio": True, "format": "from:best"}) == ["-x", "--from", "best"]
    assert jobs.build_args({"url": "x", "format": "from:https://www.youtube.com/watch?v=abcdefghijk"})[-2:] == ["--from", "https://www.youtube.com/watch?v=abcdefghijk"]
    with pytest.raises(jobs.BadRequest):
        jobs.build_args({"url": "x", "format": "from:file:///etc/passwd"})
