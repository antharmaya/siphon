"""Album pages: a wall of thumbnails, each opening a page of its own that holds the real file.

File hosts and gallery sites show an album as tiles. A tile's picture is only a preview; for a video
it is a still. So the tiles are read one by one: which ones are videos (a file name like `clip.mp4`,
a running time like `4:21`, a play badge, an address like `/v/…`), and each video's own page is
opened for the file it plays. The stills are never saved as if they were the album's pictures.

The phone's twin is android engine/sites/Album.kt.
"""

from __future__ import annotations

import asyncio
import re
from collections.abc import Callable
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from html.parser import HTMLParser
from urllib.parse import unquote, urljoin, urlsplit

import httpx

from .. import netcheck

MOST_VIDEOS = 60  # tiles followed in one go
BY_BROWSER = 6  # video pages that need a browser to show their file, at most
_VIDEO_FILE = re.compile(r"\.(mp4|m4v|webm|mkv|mov|avi|wmv|flv|mpe?g|3gp|ogv)(?=$|[?#\s\"'<)])", re.I)
_PICTURE_FILE = re.compile(r"\.(jpe?g|png|gif|webp|avif|bmp|heic|tiff?)(?=$|[?#\s\"'<)])", re.I)
_RUNTIME = re.compile(r"(?<![\d:/.-])(?:\d{1,2}:)?[0-5]?\d:[0-5]\d(?![\d:])")
_SAYS_VIDEO = re.compile(r"(^|[^a-z])(video|videos|play|playable|play-?icon|duration|runtime|film|movie|clip|vid)([^a-z]|$)", re.I)
_SAYS_PICTURE = re.compile(r"(^|[^a-z])(image|images|photo|photos|picture|pic|img)([^a-z]|$)", re.I)
_VIDEO_PATH = re.compile(r"/(v|video|videos|watch|embed|clip|clips|movie|movies|vid)/", re.I)
_PICTURE_PATH = re.compile(r"/(i|image|images|img|photo|photos|picture|pictures|pic)/", re.I)
_ALBUM_PATH = re.compile(r"/(a|album|albums|gallery|galleries|folder|folders|collection|collections|set|sets|s|d)/[^/]", re.I)
_FURNITURE = re.compile(r"(^|[^a-z])(logo|icon|avatar|badge|sprite|banner|ads?|sponsor)([^a-z]|$)", re.I)
_VOID = {"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr"}
_QUOTED = re.compile(r"https?:\\?/\\?/[^\s\"'<>]+?\.(?:mp4|m4v|webm|mkv|mov|avi|wmv|flv|mpe?g|3gp|ogv)(?:\?[^\s\"'<>]*)?(?=[\s\"'<>\\]|$)", re.I)
_DATE = re.compile(r"\d{1,4}[/.-]\d{1,2}[/.-]\d{1,4}")
# Asked under Siphon's own name, as follow.py does: some sites refuse a program dressed as a browser.
UA = "Siphon (+https://github.com/antharmaya/siphon)"


@dataclass
class Entry:
    """One tile of an album: the page it opens, what it is, its name and its preview picture."""
    url: str
    kind: str  # video | image | other
    name: str | None = None
    thumb: str | None = None
    stills: set[str] = field(default_factory=set)  # every picture shown in the tile
    file: str | None = None  # the tile links straight to the file


@dataclass
class _Node:
    tag: str
    attrs: dict[str, str]
    parent: _Node | None
    kids: list[_Node] = field(default_factory=list)
    text: list[str] = field(default_factory=list)


class _Tree(HTMLParser):
    """A forgiving tree of the page: unclosed tags close with their parent, stray closings are ignored."""

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.root = _Node("#root", {}, None)
        self.at = self.root
        self.quiet = 0

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        if tag in ("script", "style", "template", "noscript"):
            self.quiet += 1
            return
        if self.quiet:
            return
        n = _Node(tag, {k: v or "" for k, v in attrs}, self.at)
        self.at.kids.append(n)
        if tag not in _VOID:
            self.at = n

    def handle_endtag(self, tag: str) -> None:
        if tag in ("script", "style", "template", "noscript"):
            self.quiet = max(0, self.quiet - 1)
            return
        if self.quiet:
            return
        n = self.at
        while n is not self.root and n.tag != tag:
            n = n.parent  # type: ignore[assignment]
        if n is not self.root:
            self.at = n.parent  # type: ignore[assignment]

    def handle_data(self, data: str) -> None:
        if not self.quiet and data.strip():
            self.at.text.append(data.strip())


def _walk(n: _Node):
    yield n
    for k in n.kids:
        yield from _walk(k)


def _words(n: _Node) -> str:
    return " ".join(t for m in _walk(n) for t in m.text)


def _runtime(words: str) -> bool:
    """A running time such as 4:21 or 1:02:33, and not the time of day beside a date."""
    for m in _RUNTIME.finditer(words):
        near = words[max(0, m.start() - 14):m.end() + 14]
        if not _DATE.search(near):
            return True
    return False


def _marks(n: _Node) -> str:
    """What the tile's markup says about itself: classes, labels, titles, alt texts, data fields."""
    keep = ("class", "id", "title", "alt", "aria-label", "data-type", "data-kind", "data-mime", "type", "data-name")
    return " ".join(v for m in _walk(n) for k, v in m.attrs.items() if k in keep or (k.startswith("data-") and len(v) < 80))


def _picture(a: dict[str, str], base: str) -> str | None:
    srcset = a.get("data-srcset") or a.get("srcset")
    best = None
    if srcset:
        parts = [c.split() for c in re.split(r",\s+", srcset) if c.split()]
        best = parts[-1][0] if parts else None
    raw = best or a.get("data-src") or a.get("data-original") or a.get("src")
    if not raw or raw.startswith(("data:", "blob:")):
        return None
    return urljoin(base, raw.strip())


def _host(u: str) -> str:
    return (urlsplit(u).hostname or "").lower().removeprefix("www.")


def entries(page: str, html: str) -> list[Entry]:
    """The tiles of an album page, in page order. Empty when the page isn't an album: fewer than two tiles, or a page
    that neither has an album's address nor names the files its tiles hold (a news page's video links aren't an album)."""
    t = _Tree()
    try:
        t.feed(html)
    except Exception:  # noqa: BLE001  a broken page has fewer tiles, not an error
        pass
    base = page
    for n in _walk(t.root):
        if n.tag == "base" and n.attrs.get("href"):
            base = urljoin(page, n.attrs["href"])
            break
    here = urlsplit(page)
    links: list[tuple[_Node, str]] = []
    for n in _walk(t.root):
        if n.tag != "a" or not n.attrs.get("href"):
            continue
        u = urljoin(base, n.attrs["href"].strip()).split("#")[0]
        p = urlsplit(u)
        if p.scheme not in ("http", "https") or _host(u) != _host(page) or p.path.rstrip("/") in ("", here.path.rstrip("/")):
            continue
        imgs = [m for m in _walk(n) if m.tag == "img"]
        if not _VIDEO_FILE.search(p.path):
            # A tile shows a preview; a logo or a badge isn't one.
            real = [m for m in imgs if not _FURNITURE.search(" ".join((m.attrs.get("class", ""), m.attrs.get("id", ""),
                                                                       m.attrs.get("alt", ""), (m.attrs.get("src") or "").rsplit("/", 1)[-1])))]
            if not real:
                continue
        links.append((n, u))
    if len({u for _, u in links}) < 2:
        return []

    def owner(n: _Node, href: str) -> _Node:
        """The largest box around this tile's link that holds no other tile's link."""
        mine = n
        up = n.parent
        while up is not None and up is not t.root:
            if any(m is not n and v != href and _inside(m, up) for m, v in links):
                break
            mine, up = up, up.parent
        return mine

    out: dict[str, Entry] = {}
    for n, u in links:
        box = owner(n, u)
        words, marks = _words(box), _marks(box)
        stills = list(dict.fromkeys(s for m in _walk(box) if m.tag == "img" and (s := _picture(m.attrs, base))))
        named = next((t for m in _walk(box) for t in m.text if len(t) < 200 and (_VIDEO_FILE.search(t) or _PICTURE_FILE.search(t))), None)
        name = (named or n.attrs.get("title") or "").strip() or None
        path = urlsplit(u).path
        file = u if _VIDEO_FILE.search(path) else None
        if file or (name and _VIDEO_FILE.search(name)) or _VIDEO_PATH.search(path) or _runtime(words) or _SAYS_VIDEO.search(marks):
            kind = "video"
        elif (name and _PICTURE_FILE.search(name)) or _PICTURE_PATH.search(path) or _SAYS_PICTURE.search(marks):
            kind = "image"
        else:
            kind = "other"
        e = out.get(u)
        if e is None:
            out[u] = Entry(u, kind, name, stills[0] if stills else None, set(stills), file)
        else:
            e.stills |= set(stills)
            if e.kind != "video" and kind == "video":
                e.kind = kind
    tiles = list(out.values())
    named = sum(1 for e in tiles if e.file or (e.name and (_VIDEO_FILE.search(e.name) or _PICTURE_FILE.search(e.name))))
    if not _ALBUM_PATH.search(here.path) and named * 2 < len(tiles):
        return []
    return tiles


def _inside(n: _Node, box: _Node) -> bool:
    m: _Node | None = n
    while m is not None:
        if m is box:
            return True
        m = m.parent
    return False


def media_in(page: str, html: str) -> str | None:
    """The video file a single item's page plays or offers, or None."""
    t = _Tree()
    try:
        t.feed(html)
    except Exception:  # noqa: BLE001
        pass
    found: list[str] = []
    metas: list[str] = []
    links: list[str] = []
    for n in _walk(t.root):
        a = n.attrs
        if n.tag in ("video", "source") and a.get("src"):
            if n.tag == "video" or a.get("type", "").startswith("video") or _VIDEO_FILE.search(a["src"]) or not a.get("type"):
                found.append(a["src"])
        elif n.tag == "meta" and (a.get("property") or a.get("name") or "").lower() in (
                "og:video:secure_url", "og:video:url", "og:video", "twitter:player:stream"):
            metas.append(a.get("content", ""))
        elif n.tag == "a" and a.get("href") and _VIDEO_FILE.search(urlsplit(a["href"]).path):
            (links.insert(0, a["href"]) if "download" in a else links.append(a["href"]))
    # A file only a script names: in its data or its settings.
    quoted = [m.group().replace("\\/", "/") for m in _QUOTED.finditer(html)]
    for u in [*found, *metas, *links, *quoted]:
        u = urljoin(page, u.strip())
        named = u in [urljoin(page, f) for f in found + metas]
        if u.startswith(("http://", "https://")) and not netcheck.inward(u, page) and (_VIDEO_FILE.search(urlsplit(u).path) or named):
            return u
    return None


def follow(videos: list[Entry], album: str, *, proxy: str | None = None, cookies: list[dict] | None = None,
           log: Callable[[str], None] = lambda m: None) -> tuple[list[tuple[Entry, str]], list[Entry]]:
    """Each video tile's real file: ((tile, file), …) in album order, and the tiles whose file didn't turn up.

    The tile's own page is read first, as it is sent; a page that only builds its player with a program is
    opened in the browser, for the first few of them."""
    todo = videos[:MOST_VIDEOS]
    found: dict[str, str] = {}

    def plain(e: Entry) -> tuple[Entry, str | None]:
        if e.file:
            return e, e.file
        try:
            with httpx.Client(follow_redirects=True, timeout=15, proxy=proxy, headers={"User-Agent": UA, "Referer": album},
                              event_hooks={"request": [netcheck.hop_guard(album)]}) as c:
                r = c.get(e.url)
                if r.status_code >= 400 or "html" not in r.headers.get("content-type", "html"):
                    return e, None
                return e, media_in(str(r.url), r.text[:3_000_000])
        except Exception:  # noqa: BLE001  that tile is left out, not the album
            return e, None

    with ThreadPoolExecutor(max_workers=6) as pool:
        for e, f in pool.map(plain, todo):
            if f:
                found[e.url] = f
    rest = [e for e in todo if e.url not in found]
    if rest:
        from .pagepost import look

        for e in rest[:BY_BROWSER]:
            log(f"opening {e.name or e.url} to find its file")
            try:
                seen = asyncio.run(look(e.url, cookies=cookies, proxy=proxy, longest=14))
            except Exception:  # noqa: BLE001
                seen = None
            if seen and (f := media_in(seen[0], seen[2])):
                found[e.url] = f
    got = [(e, found[e.url]) for e in todo if e.url in found]
    missed = [e for e in videos if e.url not in found]
    return got, missed


def file_name(e: Entry, file: str, i: int) -> str:
    """The tile's own name when it names a video file, else the file's."""
    if e.name and _VIDEO_FILE.search(e.name):
        return e.name
    tail = unquote(urlsplit(file).path.rsplit("/", 1)[-1])
    return tail if _VIDEO_FILE.search(tail) else f"{(e.name or str(i))[:80]}.mp4"

