"""Links to songs on a service that plays them only in its own app.

The service's public page still says which song it is, and most songs are also published in the open by the
people who made them. Siphon points at those (`offers`) and takes the one the person picks, or the likeliest of each
when they say so for a whole list: as it is, no second squeezing, with the song's name, artist and cover inside.
Nothing is decrypted, and nothing is fetched from another place unasked. A list (playlist, album, an artist's top songs)
is each of its songs. The phone's twin is android engine/sites/Songs.kt; the rules of `rank` are the same.
"""

from __future__ import annotations

import html
import json
import re
import shutil
import subprocess
import tempfile
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, replace
from pathlib import Path
from typing import Any, Callable, Iterator
from urllib.parse import parse_qs, quote, urlsplit

import httpx

from .. import events, netcheck, tools
from ..models import Candidate

UA = "Siphon (+https://github.com/antharmaya/siphon)"


@dataclass
class Song:
    title: str
    artist: str = ""
    seconds: float | None = None
    cover: str | None = None
    id: str | None = None
    album: str | None = None
    n: int | None = None

    @property
    def name(self) -> str:
        return f"{self.artist} - {self.title}" if self.artist else self.title


@dataclass
class Copy:
    url: str
    title: str
    by: str | None = None
    seconds: float | None = None
    verified: bool = False


@dataclass
class Songs:
    name: str
    songs: list[Song]
    said: int  # how many the list says it has


def _parts(url: str) -> tuple[str, list[str], dict[str, list[str]]]:
    u = urlsplit(url)
    return (u.hostname or "").removeprefix("www."), [p for p in u.path.split("/") if p], parse_qs(u.query)


def _spotify(parts: list[str]) -> tuple[str, str] | None:
    for kind in ("track", "playlist", "album", "artist"):
        if kind in parts and (i := parts.index(kind)) + 1 < len(parts) and parts[i + 1].isalnum():
            return kind, parts[i + 1]
    return None


def knows(url: str) -> bool:
    host, parts, q = _parts(url)
    if host == "open.spotify.com":
        return _spotify(parts) is not None
    if host == "music.apple.com":
        return "i" in q or "song" in parts
    if host in ("tidal.com", "listen.tidal.com"):
        return "track" in parts
    if host == "deezer.com":
        return len(parts) > 1 and parts[-2] in ("track", "album", "playlist") and parts[-1].isdigit()
    return False


_META = re.compile(r"<meta\b[^>]*>", re.I)
_NAME = re.compile(r"""(?:property|name)\s*=\s*["']([^"']+)["']""", re.I)
_CONTENT = re.compile(r"""content\s*=\s*(?:"([^"]*)"|'([^']*)')""", re.I)
_APPLE = re.compile(r"^(.+) by (.+?) on Apple[\s\u00a0]Music$")
_LONG = re.compile(r"Duration:?\s*(?:(\d+):)?(\d+):(\d\d)")
_STATE = re.compile(r'<script id="__NEXT_DATA__"[^>]*>(.*?)</script>', re.S)


def parse(page: str) -> Song | None:
    """The song a page says it is about."""
    m: dict[str, str] = {}
    for tag in _META.findall(page):
        k, c = _NAME.search(tag), _CONTENT.search(tag)
        if k and c:
            m.setdefault(k[1].lower(), html.unescape(c[1] or c[2] or "").strip())
    said = m.get("og:title")
    if not m.get("og:type", "").startswith("music.song") or not said:
        return None
    seconds: float | None = None
    try:
        seconds = float(m["music:duration"])
    except (KeyError, ValueError):
        if d := next((d for k in ("description", "og:description") if (d := _LONG.search(m.get(k, "")))), None):
            seconds = int(d[1] or 0) * 3600 + int(d[2]) * 60 + int(d[3])
    cover = m.get("og:image")
    apple = _APPLE.match(said)
    about = m.get("og:description", "")
    by = m.get("music:musician_description") or (apple[2] if apple else None) or (about.split(" · ")[0] if " · " in about else None)
    if apple:
        return Song(apple[1], by or "", seconds, cover)
    if by:
        return Song(said, by, seconds, cover)
    if " - " in said:
        artist, title = said.split(" - ", 1)
        return Song(title, artist, seconds, cover)
    return Song(said, "", seconds, cover)


def _entity(page: str) -> dict[str, Any]:
    m = _STATE.search(page)
    try:
        return json.loads(m[1])["props"]["pageProps"]["state"]["data"]["entity"] if m else {}
    except (ValueError, KeyError, TypeError):
        return {}


def _picture(entity: dict[str, Any]) -> str | None:
    """The largest cover an embed player names."""
    found = [(i.get("maxHeight") or i.get("height") or 0, i.get("url")) for i in
             ((entity.get("visualIdentity") or {}).get("image") or []) + ((entity.get("coverArt") or {}).get("sources") or [])]
    return max(found, key=lambda f: f[0])[1] if found else None


def parse_list(page: str) -> Songs | None:
    """The songs of a list, from the player its service gives to every web page."""
    e = _entity(page)
    rows = [t for t in e.get("trackList") or [] if t.get("title") and t.get("entityType", "track") == "track"]
    if not rows:
        return None
    album = e.get("name") if e.get("type") == "album" else None
    cover = _picture(e) if album else None
    return Songs(e.get("name") or "Songs", [
        Song(t["title"], (t.get("subtitle") or "").replace("\u00a0", " "), (t.get("duration") or 0) / 1000 or None, cover,
             str(t.get("uri", "")).rsplit(":", 1)[-1] or None, album, n) for n, t in enumerate(rows, 1)], len(rows))


def _get(url: str, proxy: str | None) -> str:
    with httpx.Client(follow_redirects=True, timeout=20, proxy=proxy, event_hooks={"request": [netcheck.hop_guard(url)]}) as c:
        r = c.get(url, headers={"User-Agent": UA})
        r.raise_for_status()
        return r.text


def read(url: str, proxy: str | None = None) -> Songs | None:
    host, parts, _ = _parts(url)
    if host == "deezer.com":
        kind, i = parts[-2], parts[-1]
        j = json.loads(_get(f"https://api.deezer.com/{kind}/{i}", proxy))
        if j.get("error") or not j.get("title"):
            return None
        rows = [j] if kind == "track" else (j.get("tracks") or {}).get("data") or []
        cover = lambda t: ((t.get("album") or {}).get("cover_xl") or j.get("cover_xl"))  # noqa: E731
        songs = [Song(t["title"], (t.get("artist") or {}).get("name") or "", t.get("duration"), cover(t), str(t.get("id")),
                      j["title"] if kind == "album" else None, n if kind != "track" else None) for n, t in enumerate(rows, 1)]
        return Songs(songs[0].name if kind == "track" else j["title"], songs, j.get("nb_tracks") or len(songs)) if songs else None
    if host == "open.spotify.com" and (it := _spotify(parts)) and it[0] != "track":
        found = parse_list(_get(f"https://open.spotify.com/embed/{it[0]}/{it[1]}", proxy))
        if found and it[0] == "playlist" and len(found.songs) >= 100:
            try:  # the player names a hundred at most; the page says how many there are
                if m := re.search(r'"music:song_count"[^>]*content="(\d+)"', _get(f"https://open.spotify.com/playlist/{it[1]}", proxy)):
                    found.said = max(found.said, int(m[1]))
            except httpx.HTTPError:
                pass
        return found
    song = parse(_get(url, proxy))
    return Songs(song.name, [song], 1) if song else None


# What makes a recording another one than the song itself, unless the song's own name says it.
OTHER = ("live", "cover", "karaoke", "remix", "instrumental", "sped up", "slowed", "reverb", "8d", "reaction", "tutorial", "lesson",
         "mashup", "nightcore", "acoustic", "1 hour", "10 hours", "loop", "demo", "concert")


def _plain(s: str) -> str:
    return " " + re.sub(r"[\W_]+", " ", s.lower()).strip() + " "


def rank(song: Song, found: list[Copy]) -> list[Copy]:
    """The best copies first: the same length, the same name, by the artist. Another recording goes last; the wildly wrong is left out."""
    title = _plain(song.title.split(" (")[0].split(" - ")[0])
    whole = _plain(song.name)
    artist = _plain(song.artist.split(",")[0])
    named = bool(artist.strip())

    def worth(c: Copy) -> float:
        t, by, w = _plain(c.title), _plain(c.by or ""), 0.0
        if title in t:
            w += 3
        if named and artist in t:
            w += 1.5
        if named and artist in by:
            w += 2.5  # put there by who made it, or their label
        if named and by.strip().removesuffix(" topic").removesuffix("vevo").strip() == artist.strip():
            w += 2
        if c.verified:
            w += .5
        if song.seconds and c.seconds:
            d = abs(song.seconds - c.seconds)
            w += 3 if d <= 3 else 1.5 if d <= 12 else 0 if d <= 40 else -3
        for o in OTHER:
            if f" {o} " in t and f" {o} " not in whole:
                w -= 2.5
            elif f" {o} " in whole and f" {o} " not in t:
                w -= 5
        return w

    seen: dict[str, Copy] = {}
    for c in found:
        seen.setdefault(c.url, c)
    rated = [(worth(c), c) for c in seen.values()]
    return [c for w, c in sorted((r for r in rated if r[0] > 0 or (title in _plain(r[1].title) and r[0] > -3)), key=lambda r: -r[0])]


def _called(song: Song, name: str) -> bool:
    """Whether a recording's name is this song's: a remix isn't the song, and the song isn't its remix."""
    said, whole = _plain(name), _plain(song.name)
    return _plain(song.title.split(" (")[0].split(" - ")[0]) in said and not any((f" {o} " in said) != (f" {o} " in whole) for o in OTHER)


def is_it(song: Song, info: dict[str, Any]) -> bool:
    """Whether a published recording is this one: its length, its name, and one of its artists."""
    long = info.get("duration")
    if not long or (song.seconds and abs(song.seconds - long) > 3):
        return False
    if not _called(song, info.get("track") or info.get("title") or ""):
        return False
    by = _plain(" ".join([*(info.get("artists") or []), info.get("channel") or ""]))
    return not song.artist or any(a.strip() and a in by for a in map(_plain, song.artist.split(",")))


def published(song: Song, proxy: str | None = None) -> list[tuple[str, str]]:
    """(address, name) of the recordings a music catalogue lists for it, as their labels handed them in. Not yet checked: see `is_it`."""
    import yt_dlp

    with yt_dlp.YoutubeDL({"quiet": True, "no_warnings": True, "extract_flat": True, "playlistend": 3, "proxy": proxy}) as y:
        got = y.extract_info(f"https://music.youtube.com/search?q={quote(f'{song.artist} {song.title}')}#songs", download=False) or {}
    return [(e["url"], e.get("title") or "") for e in got.get("entries") or [] if e and e.get("url")][:3]


def copies(song: Song, proxy: str | None = None) -> list[Copy]:
    import yt_dlp

    with yt_dlp.YoutubeDL({"quiet": True, "no_warnings": True, "extract_flat": True, "proxy": proxy}) as y:
        got = y.extract_info(f"ytsearch10:{song.artist} {song.title}", download=False) or {}
    return rank(song, [Copy(e["url"], e["title"], e.get("channel") or e.get("uploader"), e.get("duration"), bool(e.get("channel_is_verified")))
                       for e in got.get("entries") or [] if e and e.get("url") and e.get("title")])


def probe(url: str, proxy: str | None = None) -> Candidate | None:
    if not knows(url):
        return None
    try:
        found = read(url, proxy)
    except (httpx.HTTPError, ValueError, KeyError, netcheck.LocalNetworkRefused):
        return None
    if not found:
        return None
    n = len(found.songs)
    note = "a song" if n == 1 else f"{n} songs" if n >= found.said else f"the first {n} of {found.said} songs"
    return Candidate(url=url, kind="song", source="songs", page_url=url, title=found.name, score=200, note=note, info={"songs": found.songs, "count": n, "said": found.said})


def _cover(song: Song, proxy: str | None) -> bytes | None:
    try:
        if not song.cover and song.id and song.id.isalnum() and not song.id.isdigit():
            song.cover = _picture(_entity(_get(f"https://open.spotify.com/embed/track/{song.id}", proxy)))
        if not song.cover:
            return None
        b = httpx.get(song.cover, headers={"User-Agent": UA}, timeout=20, proxy=proxy, follow_redirects=True).content
        return b if b[:2] == b"\xff\xd8" else None
    except httpx.HTTPError:
        return None


def _dress(sound: Path, song: Song, cover: bytes | None) -> Path:
    """The song's name, artist and cover, inside its file. The sound itself isn't touched."""
    ffmpeg = tools.ffmpeg()
    if not ffmpeg:
        return sound
    out = sound.with_name(f"dressed{sound.suffix}")
    cmd = [ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-i", str(sound)]
    if cover and sound.suffix in (".m4a", ".mp3"):
        (pic := sound.with_name("cover.jpg")).write_bytes(cover)
        cmd += ["-i", str(pic), "-map", "0:a", "-map", "1:v", "-disposition:v:0", "attached_pic"]
    cmd += ["-c", "copy", "-map_metadata", "-1", "-metadata", f"title={song.title}", "-metadata", f"artist={song.artist}"]
    if song.album:
        cmd += ["-metadata", f"album={song.album}"]
    if song.n:
        cmd += ["-metadata", f"track={song.n}"]
    ok = subprocess.run([*cmd, str(out)], capture_output=True).returncode == 0 and out.exists() and out.stat().st_size > sound.stat().st_size * .8
    return out if ok else sound


def service(url: str) -> str:
    host = _parts(url)[0]
    return next((n for k, n in (("spotify", "Spotify"), ("apple", "Apple Music"), ("tidal", "Tidal"), ("deezer", "Deezer")) if k in host), "This service")


def offers(song: Song, engine: Any, proxy: str | None = None) -> list[dict[str, Any]]:
    """Where else the song is, for the person to pick from: the recording its label published first.

    `here`: whether that place gives files to this machine. YouTube doesn't to most servers; it does to a phone at home."""
    out: list[dict[str, Any]] = []
    here: bool | None = None
    try:
        for url, name in published(song, proxy):
            if not _called(song, name):
                continue
            try:
                info, here = engine.probe(url).info or {}, True
            except Exception:  # noqa: BLE001  its name still fits
                info, here = {}, False
            if info and not is_it(song, info):
                continue
            out.append({"url": url.replace("music.youtube.com", "www.youtube.com"), "title": name, "by": info.get("channel") or song.artist.split(",")[0], "seconds": info.get("duration"), "official": True})
            break
    except Exception:  # noqa: BLE001  no answer is an answer
        pass
    try:
        had = {o["url"][-11:] for o in out}
        out += [{"url": c.url, "title": c.title, "by": (c.by or "").strip(), "seconds": c.seconds, "official": False} for c in copies(song, proxy) if c.url[-11:] not in had][:4 - len(out)]
    except Exception:  # noqa: BLE001
        pass
    if out and here is None:
        try:
            engine.probe(out[0]["url"])
            here = True
        except Exception:  # noqa: BLE001
            here = False
    return [{**o, "here": bool(here)} for o in out]


def _places(song: Song, engine: Any, proxy: str | None) -> Iterator[tuple[Candidate, str]]:
    """Where to take it from, the best first, each looked up only when the one before didn't do."""
    try:
        there = published(song, proxy)
    except Exception:  # noqa: BLE001  no answer is an answer
        there = []
    for url, _ in there:
        try:
            c = engine.probe(url)
        except Exception:  # noqa: BLE001
            continue
        if is_it(song, c.info or {}):
            song.album = song.album or (c.info or {}).get("album")
            yield c, f"{(c.info or {}).get('channel') or 'its label'}, the published recording"
            break
    try:
        others = copies(song, proxy)
    except Exception:  # noqa: BLE001
        return
    for at in others[:3]:
        try:
            yield engine.probe(at.url), at.by or at.url
        except Exception:  # noqa: BLE001
            continue


def download(c: Candidate, outdir: Path, ydl: Any, proxy: str | None = None, log: Callable[[str], None] = lambda m: None) -> list[Path]:
    from ..download import safe_filename, unique

    songs: list[Song] = (c.info or {})["songs"]
    where = (c.info or {}).get("from") or "best"
    many = len(songs) > 1
    into = outdir / safe_filename(c.title or "Songs") if many else outdir
    into.mkdir(parents=True, exist_ok=True)
    if many and len(songs) < (c.info or {}).get("said", 0):
        log(f"the service shows the first {len(songs)} of {c.info['said']} songs without an account")
    done = 0

    def one(song: Song) -> Path | None:
        nonlocal done
        with tempfile.TemporaryDirectory(prefix=".siphon-song-", dir=outdir) as tmp:
            engine = type(ydl)(replace(ydl.cfg, outdir=Path(tmp), template="sound.%(ext)s", audio_only=True, preset="best", quiet=many or ydl.cfg.quiet,
                                       format="bestaudio[ext=m4a]/bestaudio/best", no_playlist=True, items=None, archive=None, subs=False, section=None,
                                       extra={**ydl.cfg.extra, **({"progress_hooks": []} if many else {})}))
            for found, by in (_places(song, engine, proxy) if where == "best" else [(engine.probe(where), where)]):
                try:
                    files = engine.download_site(found)
                except Exception as e:  # noqa: BLE001
                    log(f"{song.name}: that copy didn't come ({str(e)[:80]}), trying the next")
                    continue
                if files:
                    kept = _dress(files[0], song, _cover(song, proxy))
                    dest = unique(into / f"{safe_filename(song.name)[:140].strip()}{kept.suffix}")
                    shutil.move(kept, dest)
                    done += 1
                    if many:
                        events.emit("progress", percent=round(done * 100 / len(songs), 1))
                    log(f"{song.name}: from {by}" + (f" ({done} of {len(songs)})" if many else ""))
                    return dest
        log(f"{song.name}: no open copy turned up")
        return None

    if not many:
        got = [one(songs[0])]
    else:
        with ThreadPoolExecutor(3) as pool:
            got = list(pool.map(one, songs))
    files = [f for f in got if f]
    if not files:
        raise RuntimeError("no open copy of it turned up")
    if missing := [s.name for s, f in zip(songs, got) if not f]:
        log(f"{len(files)} of {len(songs)} songs saved; not found: " + "; ".join(missing[:10]))
    return files
