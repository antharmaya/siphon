"""Resolver chain: cheapest and most precise first, the browser last.

  direct  ~0.1s  the URL is itself a media file/manifest (not asked of pages yt-dlp knows)
  ytdlp   ~1-5s  a dedicated extractor knows the site (best metadata, all formats)
  songs   ~1s    a song's page on a service that plays it only in its own app: the same song, where it is open
  open    ~1s    a post on a site that speaks an open format (ActivityPub, AT Protocol, MediaWiki, IIIF)
  embed   ~1-3s  the site refused: try its official embed player with the page as Referer
  sniff   ~5-30s load it in Chrome and watch the network / record the blob: stream
  document ~1s   nothing played: a page that declares its document (citation_pdf_url) gives that file

`auto` stops at the first that answers. The browser is the most general resolver
and also the slowest and the most fragile, so it is the fallback, never the default.
"""

from __future__ import annotations

import asyncio
import re
import time
from dataclasses import dataclass, field, replace
from typing import Callable, Literal

from ..media import classify
from ..models import Candidate
from ..ytdlp import Unsupported, YtdlpEngine, dedicated_extractor
from . import direct, document, embed, follow, openpost, pagepost, songs
from .sniff import SniffOptions, SniffResult, sniff

Engine = Literal["auto", "direct", "ytdlp", "sniff"]

# A site's own extractor saying the post has no video is an answer, not a failure: falling back to the
# browser then saves whatever video the page's own interface plays (on X: its UI animations).
NO_VIDEO = re.compile(r"no video could be found|there'?s no video|does not (contain|have) (a |any )?video|"
                      r"no (video|media) (formats? )?(was |were )?found", re.I)


@dataclass
class Resolution:
    url: str
    candidates: list[Candidate] = field(default_factory=list)
    tried: list[tuple[str, str]] = field(default_factory=list)  # (resolver, outcome)
    sniffed: SniffResult | None = None

    @property
    def best(self) -> Candidate | None:
        usable = [c for c in self.candidates if not c.drm]
        return max(usable, key=lambda c: c.score) if usable else None


def resolve(url: str, engine: Engine, ydl: YtdlpEngine, sopts: SniffOptions, proxy: str | None = None,
            on_found: Callable[[Candidate], None] | None = None, log: Callable[[str], None] = lambda m: None) -> Resolution:
    if engine == "auto" and (there := follow.real(url, proxy)) != url:
        log(f"that link leads to {there}")
        url = there
    if sopts.claims is None:
        sopts = replace(sopts, claims=lambda u: dedicated_extractor(u) is not None)
    res = Resolution(url)
    t = time.monotonic()

    def took() -> str:
        nonlocal t
        now = time.monotonic()
        d, t = now - t, now
        return f" ({d:.1f}s)"

    if engine == "auto" and songs.knows(url):
        c = songs.probe(url, proxy=proxy)
        res.tried.append(("songs", (c.note if c else "the page names no song") + took()))
        if c:
            res.candidates.append(c)
            return res

    # yt-dlp's extractor for this site, looked up once (~20ms on a known site). A page on a site
    # yt-dlp knows, whose URL doesn't look like a media file, isn't one: skip direct's GET of it
    # (0.4-2.5s measured on YouTube, the page fetched only to be thrown away). A URL that looks
    # like media keeps the old order, so a pasted .mp4 never waits for the extractor lookup.
    looks_media = classify(url) is not None
    ded = dedicated_extractor(url) if engine == "auto" and not looks_media else None
    if engine == "direct" or (engine == "auto" and ded is None):
        c = direct.probe(url, proxy=proxy)
        res.tried.append(("direct", ("media URL" if c else "not media") + took()))
        if c:
            res.candidates.append(c)
            return res
        if engine == "direct":
            return res
        if looks_media:
            ded = dedicated_extractor(url)

    # A site that publishes its posts in an open format answers for itself: one or two small requests, ahead
    # of an engine that has to know the site.
    pictures = engine == "auto" and not sopts.headed and not getattr(sopts, "no_gallery", False)
    if pictures and (ded is None or openpost.told_by_address(url)):
        c = openpost.probe(url, proxy=proxy)
        info = (c.info or {}) if c else {}
        if c and (ded is None or info["videos"] < info["count"]):
            res.tried.append(("open", f"{info['via']}: {c.note}" + took()))
            res.candidates.append(c)
            return res
        res.tried.append(("open", ("no open format" if c is None else "video-only, deferring to yt-dlp") + took()))

    # An album: its cards lead to the files, and everything else on the page is only their small pictures.
    if pictures and ded is None and pagepost.is_album(url):
        c = pagepost.probe(url, cookies=sopts.cookies, proxy=proxy)
        res.tried.append(("album", (c.note if c else "no cards") + took()))
        if c and c.kind == "album":
            res.candidates.append(c)
            return res

    # Unknown site (no dedicated extractor): don't make the browser wait for yt-dlp's
    # Generic probe (~5s, usually fruitless). Run both at once; best result wins on score.
    if engine == "auto" and not sopts.headed and ded is None:
        log("unknown site: racing yt-dlp's generic extractor against Chrome…")
        site, r, gen_note = asyncio.run(_race(url, ydl, sopts, on_found))
        res.tried.append(("ytdlp", gen_note))
        if site:
            res.candidates.append(site)
        _absorb(res, r, took())
        _players_if_empty(res, url, ydl, took)
        _document_if_empty(res, url, proxy, took)
        if not res.candidates and pictures and pagepost.is_post(url) and (c := pagepost.probe(url, cookies=sopts.cookies, proxy=proxy)):
            res.tried.append(("page", c.note + took()))
            res.candidates.append(c)
        return res

    if pictures and pagepost.tells_all(url) and (c := pagepost.probe(url, cookies=sopts.cookies, proxy=proxy)):
        res.tried.append(("page", c.note + took()))
        res.candidates.append(c)
        return res

    if engine in ("auto", "ytdlp"):
        log("asking yt-dlp extractors…")
        try:
            c = ydl.probe(url)
            res.tried.append(("ytdlp", c.note + took()))
            res.candidates.append(c)
            return res
        except Unsupported as e:
            res.tried.append(("ytdlp", f"no: {e}"[:110] + took()))
            if engine == "ytdlp":
                return res
            def pictures_there() -> bool:
                if not (ded and pictures and pagepost.is_post(url)):
                    return False
                c = pagepost.probe(url, cookies=sopts.cookies, proxy=proxy)
                res.tried.append(("page", (c.note if c else "no pictures of its own") + took()))
                if c:
                    res.candidates.append(c)
                return c is not None

            if ded and NO_VIDEO.search(str(e)):
                pictures_there()
                return res
            if ded:
                c = _via_embed(url, ydl, proxy, log)
                res.tried.append(("embed", (c.note if c else "no embed player answered") + took()))
                if c:
                    res.candidates.append(c)
                    return res
                # Turned away, and no player either: a post may still show its pictures.
                if pictures_there():
                    return res

    log("opening the page in Chrome and watching the network…" if not sopts.headed
        else "opening Chrome — browse to the video and play it")
    r = asyncio.run(sniff(url, sopts, on_found))
    _absorb(res, r, took())
    _players_if_empty(res, url, ydl, took)
    _document_if_empty(res, url, proxy, took)
    return res


def _players_if_empty(res: Resolution, url: str, ydl: YtdlpEngine, took: Callable[[], str]) -> None:
    """The page gave nothing itself, but the finished page holds players from sites an extractor knows."""
    if res.best is not None or not res.sniffed or not res.sniffed.players:
        return
    for player in res.sniffed.players[:embed.MAX_EMBEDS]:
        try:
            c = ydl.probe(player, referer=url)
        except Unsupported as e:
            res.tried.append(("embed", f"no: {e}"[:110] + took()))
            continue
        res.tried.append(("embed", c.note + took()))
        res.candidates.append(c)


def _document_if_empty(res: Resolution, url: str, proxy: str | None, took: Callable[[], str]) -> None:
    """Nothing to play: a scholarly or archive page may still declare the one file it stands for."""
    if res.best is not None:
        return
    c = document.discover(url, proxy=proxy)
    res.tried.append(("document", (c.note if c else "no declared document") + took()))
    if c:
        res.candidates.append(c)


def _via_embed(url: str, ydl: YtdlpEngine, proxy: str | None, log: Callable[[str], None]) -> Candidate | None:
    """The site's page refused; its official embed player (found by embed.discover) often doesn't."""
    log("the page refused; looking for its official embed player…")
    for player in embed.discover(url, proxy=proxy, claims=lambda u: dedicated_extractor(u) is not None):
        try:
            return ydl.probe(player, referer=url)
        except Unsupported:
            continue
    return None


async def _race(url: str, ydl: YtdlpEngine, sopts: SniffOptions, on_found):
    t0 = time.monotonic()

    def probe():
        try:
            c = ydl.probe(url)
            return c, f"{c.note} ({time.monotonic() - t0:.1f}s, in parallel)"
        except Unsupported as e:
            return None, f"no: {e}"[:100] + f" ({time.monotonic() - t0:.1f}s, in parallel)"

    (site, note), r = await asyncio.gather(asyncio.to_thread(probe), sniff(url, sopts, on_found))
    return site, r, note


def _absorb(res: Resolution, r: SniffResult, took: str) -> None:
    res.sniffed = r
    res.candidates.extend(r.candidates)
    outcome = f"{len(r.candidates)} candidate(s)"
    if r.segments_seen and not any(c.kind in ("hls", "dash") for c in r.candidates):
        outcome += f", {r.segments_seen} bare segments without a manifest"
    if r.drm:
        outcome += f", DRM requested: {', '.join(sorted(r.drm))}"
    if r.error:
        outcome += f" ({r.error})"
    res.tried.append(("sniff", outcome + took))
