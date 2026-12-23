"""Siphon's own picture engine: opens a post in the browser, out of sight, and takes its pictures.

Most sites build their pictures with a program, so the page as it is sent holds none. A browser that has
shown the page knows them all, for any site. What is left is to tell the post's own pictures from the ones
around it, and to find each one's largest copy.

The phone's twins are android engine/PageEye.kt, engine/sites/PageContents.kt and engine/sites/Largest.kt.
"""

from __future__ import annotations

import asyncio
import json
import re
from contextlib import asynccontextmanager
from dataclasses import dataclass
from html.parser import HTMLParser
from pathlib import Path
from typing import Any, AsyncIterator, Awaitable, Callable
from urllib.parse import unquote, urljoin, urlsplit

from .. import events, netcheck
from ..media import safe_filename
from ..models import Candidate
from .cdp import Browser, Session, find_chrome, setup_target, ua_override
from .sniff import NO_WINDOWS_JS

MOST = 300
POST = re.compile(r"/(p|post|posts|photo|photos|pin|artwork|art|gallery|shots|status|comments|album|a|image|view|illust|artworks)/[^/]+|/\d{5,}(/|$)")
_CHECK = re.compile(r"^(just a moment|attention required|access denied|are you a robot|robot check|verify (you|that you)|security check|one moment)"
                    r"|prove your humanity|(^|[-|:•·–]\s*)(log ?in|sign ?in|sign ?up)( (to|or|on|with)\b|\s*$|\s*[-|•·–])", re.I)
_DOOR = re.compile(r"/(accounts/)?(log-?in|sign-?in|signup|checkpoint|captcha)([/?]|$)", re.I)
_FURNITURE = re.compile(r"(^|[^a-z])(sprite|logo|icons?|favicon|avatar|badge|pixel|spacer|blank|emoji|button|loading|placeholder|captcha|tracking|gravatar)([^a-z]|$)", re.I)
_PICTURE = re.compile(r"\.(jpe?g|png|gif|webp|avif|bmp|tiff?|heic)$", re.I)
# What a post's own pictures look like, where nothing else tells them from the others on the page.
_OWN = [
    (re.compile(r"(^|\.)behance\.net$"), re.compile(r"^/gallery/"), re.compile(r"/project_modules/")),
    (re.compile(r"(^|\.)artstation\.com$"), re.compile(r"^/artwork/"), re.compile(r"/assets/images/images/.*/(medium|large|4k|8k)/")),
    (re.compile(r"(^|\.)(x|twitter)\.com$"), re.compile(r"/status/\d"), re.compile(r"pbs\.twimg\.com/media/")),
]
# (host, what it shows, larger copies, largest first)
_LARGER = [
    (r"pinimg\.com", r"^(https?://[^/]+)/\d+x(?:\d+)?(?:_\w+)?/", [r"\1/originals/"]),
    (r"artstation\.com", r"/(?:small|medium|large|4k|smaller_square|small_square)/(?=[^/]+$)", ["/8k/", "/4k/", "/large/"]),
    (r"behance\.net", r"/project_modules/[^/]+/", ["/project_modules/source/", "/project_modules/max_3840/"]),
    (r"twimg\.com", r"([?&]name=)\w+", [r"\1orig", r"\1large"]),
    (r"staticflickr\.com", r"/(\d+_[0-9a-f]+)(?:_[a-z])?\.jpg$", [r"/\1_b.jpg"]),
    (r"wikimedia\.org", r"/thumb/((?:[^/]+/)*?[0-9a-f]/[0-9a-f]{2}/[^/]+)/[^/]+$", [r"/\1"]),
    (r"(?:ggpht|googleusercontent)\.com", r"=[swh]\d+[^/]*$", ["=s0"]),
    (r"imgur\.com", r"/(\w{7})[sbtmlh]\.(\w+)$", [r"/\1.\2"]),
]
_INSIDE = [re.compile(r"/_next/image/?\?(?:.*&)?url=([^&]+)"), re.compile(r"/cdn-cgi/image/[^/]+/(https?://.+)$")]
_PHOTON = re.compile(r"^https?://i\d\.wp\.com/([^?]+)")
_CUT = re.compile(r"-\d{2,4}x\d{2,4}(?=\.\w{3,4}$)")


def is_post(url: str) -> bool:
    """Whether an address is one post, by the way sites write them."""
    return bool(POST.search(urlsplit(url).path))


def is_wall(title: str | None, at: str, asked: str) -> bool:
    """The site showed its door in place of the link: a sign-in, a check for robots, or just its own name."""
    if _DOOR.search(at) and not _DOOR.search(asked):
        return True
    t = (title or "").strip()
    host = (urlsplit(at).hostname or "").removeprefix("www.").removeprefix("m.")
    names = {host.lower(), host.rsplit(".", 1)[0].rsplit(".", 1)[-1].lower()}
    return bool(t) and (bool(_CHECK.search(t)) or (len(urlsplit(asked).path) > 1 and t.lower() in names))


def copies(shown: str) -> list[str]:
    """Addresses to try, largest first; the one that was shown is always last, so a wrong guess costs a request, never a picture."""
    out: list[str] = []
    for r in _INSIDE:
        if m := r.search(shown):
            u = unquote(m[1])
            if u.startswith("http") or (u.startswith("/") and not u.startswith("//")):
                out.append(urljoin(shown, u))
    if m := _PHOTON.search(shown):
        out.append("https://" + m[1])
    host = urlsplit(shown).hostname or ""
    for h, frm, to in _LARGER:
        if re.search(rf"(^|\.){h}$", host, re.I) and re.search(frm, shown):
            out += [re.sub(frm, t, shown) for t in to]
    if "?" not in shown and _CUT.search(shown):
        out.append(_CUT.sub("", shown))
    return list(dict.fromkeys([*out, shown]))


def _largest(srcset: str) -> str | None:
    best, wide = None, -1.0
    for c in re.split(r",\s+|,(?=https?:)", srcset):
        w = c.split()
        if not w:
            continue
        try:
            n = float(w[1][:-1]) if len(w) > 1 else 1.0
        except ValueError:
            n = 1.0
        if n > wide:
            best, wide = w[0], n
    return best


class _Reader(HTMLParser):
    def __init__(self, page: str) -> None:
        super().__init__()
        self.base = self.page = page
        self.here = urlsplit(page).path.rstrip("/")
        self.pictures: dict[str, str] = {}
        self.away: set[str] = set()
        self.card: str | None = None
        self.opens: str | None = None  # the picture the <a> we are inside of opens
        self.leaves = False
        self.offered: str | None = None
        self.article = self.depth = 0  # which <article> we are in, counted from 1
        self.within: dict[str, int] = {}
        self.quiet = 0  # inside <noscript> or <template>: the same pictures again, for others

    def handle_endtag(self, tag: str) -> None:
        if tag in ("noscript", "template"):
            self.quiet = max(0, self.quiet - 1)
        elif tag == "article":
            self.depth = max(0, self.depth - 1)
        elif tag == "a":
            self.opens, self.leaves = None, False
        elif tag == "picture":
            self.offered = None

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        if tag in ("noscript", "template"):
            self.quiet += 1
        if self.quiet:
            return
        a = {k: v or "" for k, v in attrs}
        if tag == "base" and a.get("href"):
            self.base = urljoin(self.base, a["href"])
        elif tag == "article":
            self.article += self.depth == 0
            self.depth += 1
        elif tag == "meta" and "og:image" in (a.get("property"), a.get("name")) and not self.card:
            self.card = a.get("content")
        elif tag == "source" and a.get("srcset") and not self.offered:
            u = _largest(a["srcset"])
            self.offered = u if u and ".avif" not in u else None
        elif tag == "a":
            self.opens, self.leaves = None, False
            u = urljoin(self.base, a.get("href", "").strip()) if a.get("href") else ""
            if u.startswith("http"):
                p = urlsplit(u)
                if _PICTURE.search(p.path) and "/wiki/" not in p.path:
                    self.opens = u
                else:
                    self.leaves = p.hostname != urlsplit(self.page).hostname or not self.here or not (p.path + "/").startswith(self.here + "/")
        elif tag == "img":
            self._img(a)

    def _img(self, a: dict[str, str]) -> None:
        if not self.opens:
            real = [int(n) for n in a.get("data-siphon", "").split("x") if n.isdigit()]
            if len(real) == 2 and (max(real) < 240 or min(real) < 100):
                return
            if _FURNITURE.search(a.get("class", "") + " " + a.get("id", "")):
                return
        srcset = a.get("data-srcset") or a.get("srcset")
        shown = (_largest(srcset) if srcset else None) or a.get("data-original") or a.get("data-src") or a.get("src")
        raw = self.opens or (self.offered if not a.get("srcset") else None) or shown
        if not raw or raw.startswith(("data:", "blob:")):
            return
        u = urljoin(self.base, raw.strip())
        path = urlsplit(u).path
        if not u.startswith("http") or path.lower().endswith((".svg", ".ico")) or (not self.opens and _FURNITURE.search(path.rsplit("/", 1)[-1])):
            return
        key = _CUT.sub("", u.split("?")[0]).split("://", 1)[-1].lower()
        self.pictures.setdefault(key, u)
        self.within.setdefault(key, self.article if self.depth else 0)
        (self.away.add if self.leaves else self.away.discard)(key)


def read(page: str, html: str) -> tuple[list[str], list[str]]:
    """(the post's own pictures, the ones around it that lead to other pages), as the page shows them."""
    r = _Reader(page)
    r.feed(html)
    everything = list(r.pictures.values())
    at = urlsplit(page)

    def split(own: list[str]) -> tuple[list[str], list[str]]:
        return own[:MOST], [u for u in everything if u not in own][:MOST]

    for host, path, looks in _OWN:
        if host.search(at.hostname or "") and path.search(at.path) and (own := [u for u in everything if looks.search(u)]):
            return split(own)
    if re.search(r"(^|\.)pinterest\.", at.hostname or "") and at.path.startswith("/pin/") and r.card:
        name = r.card.rsplit("/", 1)[-1]
        if own := [u for u in everything if u.endswith("/" + name)]:
            return split(own)
    keys = [k for k in r.pictures if k not in r.away]
    # Below a post come other posts, each an article of its own: the first with pictures is this one.
    posts = sorted({r.within[k] for k in keys} - {0})
    if is_post(page) and len(posts) > 1:
        keys = [k for k in keys if r.within[k] == posts[0]]
    main = [r.pictures[k] for k in keys]
    return split(main) if main else (everything[:MOST], [])


def tells_all(url: str) -> bool:
    """A post whose page holds every piece, pictures and videos, in its own data: asked before yt-dlp, which only sees videos."""
    p = urlsplit(url)
    return bool(re.search(r"(^|\.)(instagram\.com|threads\.(net|com))$", p.hostname or "") and re.search(r"/(p|post)/[\w-]{6,}", p.path))


def slides(page: str, html: str) -> list[tuple[str, str, str | None]]:
    """Every piece of the post at [page], from the data the page was built with: (address, image|video, still).

    Instagram and Threads show the first slides and keep the rest here. The post is the one whose `code` is in the
    address, so the posts suggested around it are never taken for it.
    """
    m = re.search(r"/(?:p|reel|reels|tv|post)/([\w-]{6,})", urlsplit(page).path)
    if not m:
        return []

    def largest(d: Any, key: str) -> str | None:
        if key == "image":
            d = (d.get("image_versions2") or {}).get("candidates")
        else:
            d = d.get("video_versions")
        d = [x for x in d or [] if isinstance(x, dict) and str(x.get("url", "")).startswith("http")]
        return max(d, key=lambda x: (x.get("width") or 0) * (x.get("height") or 0))["url"] if d else None

    def piece(d: dict) -> tuple[str, str, str | None] | None:
        still, film = largest(d, "image"), largest(d, "video")
        return (film, "video", still) if film else (still, "image", still) if still else None

    best: list[tuple[str, str, str | None]] = []
    for raw in re.findall(r"<script[^>]*application/json[^>]*>(.*?)</script>", html, re.S):
        if m[1] not in raw or ("image_versions2" not in raw and "video_versions" not in raw):
            continue
        try:
            todo = [json.loads(raw)]
        except ValueError:
            continue
        while todo:
            d = todo.pop()
            if isinstance(d, list):
                todo += d
            elif isinstance(d, dict):
                if d.get("code") == m[1]:
                    got = [p for c in d.get("carousel_media") or [d] if isinstance(c, dict) and (p := piece(c))]
                    best = got if len(got) > len(best) else best
                todo += d.values()
    return best[:MOST]


# First how many real pictures have shown: a page can stand still for a while as an empty frame.
_SIZE = "document.readyState==='loading'?'wait':'ready '+[...document.images].filter(i=>i.naturalWidth>=240&&i.naturalHeight>=100).length+' '+document.title.length+' '+Math.round(document.documentElement.outerHTML.length/2000)"
_DOWN = "(()=>{const e=document.scrollingElement;if(!e)return false;const b=e.scrollTop;e.scrollTop=b+innerHeight*.9;return e.scrollTop>b})()"
_TAKE = """(()=>{for(const i of document.images){if(i.naturalWidth)i.setAttribute('data-siphon',i.naturalWidth+'x'+i.naturalHeight);
if(i.currentSrc&&!i.getAttribute('src'))i.setAttribute('src',i.currentSrc)}
const m=document.querySelector('meta[property="og:title"],meta[name="twitter:title"]');
return [location.href,(m&&m.content)||document.title||'',document.documentElement.outerHTML.slice(0,6000000)]})()"""


# Shared word for word with the phone (android assets/page/wall.js).
_WALL = (Path(__file__).parent / "wall.js").read_text(encoding="utf-8")
_WALL_SAID = re.compile(r'<script type="application/json" id="siphon-wall">(.*?)</script>', re.S)


def wall(html: str) -> dict[str, Any] | None:
    """What an album page's cards lead to: {next, cards: [{url, name, picture, size, seconds, kind}]}."""
    m = _WALL_SAID.search(html)
    try:
        return json.loads(m[1]) if m else None
    except ValueError:
        return None


# On the page of one thing: where the thing is, or press what brings it. Shared too (assets/page/item.js).
_ITEM = (Path(__file__).parent / "item.js").read_text(encoding="utf-8").strip()


class _Tab:
    """One page open in the browser, out of sight."""

    def __init__(self, tab: Session, longest: float) -> None:
        self.tab = tab
        self.until = asyncio.get_running_loop().time() + longest

    @property
    def late(self) -> bool:
        return asyncio.get_running_loop().time() > self.until

    async def ask(self, code: str) -> Any:
        try:
            return (await self.tab.send("Runtime.evaluate", {"expression": code, "returnByValue": True, "userGesture": True}, 6)).get("result", {}).get("value")
        except Exception:  # noqa: BLE001  between two pages there is nobody to answer
            return None

    async def settle(self, rounds: int = 12) -> None:
        last, still = "", 0
        while not self.late and still < (2 if last[6:7] not in ("", "0") else rounds):
            await asyncio.sleep(0.45)
            now = str(await self.ask(_SIZE) or "")
            if not now.startswith("ready"):
                continue
            still, last = (still + 1 if now == last else 0), now


@asynccontextmanager
async def _open(url: str, cookies: list[dict] | None, proxy: str | None, longest: float, before: Callable[[Browser, Session], Awaitable[None]] | None = None) -> AsyncIterator[_Tab | None]:
    exe = find_chrome()
    if not exe:
        yield None
        return
    b = await Browser.launch(exe, headless=True, profile=None, proxy=proxy, args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
    main: asyncio.Future[Session] = asyncio.get_running_loop().create_future()
    try:
        agent = ua_override((await b.send("Browser.getVersion", timeout=10)).get("product", ""))

        async def attached(p: dict, _parent: Session | None) -> None:
            t = p.get("targetInfo", {})
            s = Session(b, p["sessionId"], t.get("targetId", ""), t.get("type", ""), t.get("url", ""), t.get("openerId"))
            b.sessions[s.id] = s
            if s.type != "page" or main.done():
                await s.send("Runtime.runIfWaitingForDebugger", timeout=5)
                if s.type == "page":  # a window the page opened: nobody here asked for it
                    try:
                        await b.send("Target.closeTarget", {"targetId": s.target_id}, timeout=5)
                    except Exception:  # noqa: BLE001  already gone
                        pass
                return
            await setup_target(s, init_scripts=[NO_WINDOWS_JS], bindings=[], blocked=[], user_agent=agent)
            if not main.done():
                main.set_result(s)

        b.on("Target.attachedToTarget", attached)
        if cookies:
            await b.send("Storage.setCookies", {"cookies": cookies}, timeout=10)
        await b.send("Target.setAutoAttach", {"autoAttach": True, "waitForDebuggerOnStart": True, "flatten": True}, timeout=10)
        await b.send("Target.createTarget", {"url": "about:blank"}, timeout=10)
        tab = await asyncio.wait_for(main, 15)
        # A dense screen, so that a page offers its larger copies.
        await tab.send("Emulation.setDeviceMetricsOverride", {"width": 1280, "height": 1600, "deviceScaleFactor": 2, "mobile": False})
        # In a tab nobody looks at, media waits.
        await tab.send("Page.bringToFront", timeout=10)
        if before:
            await before(b, tab)
        gone = (await tab.send("Page.navigate", {"url": url}, timeout=30)).get("errorText")
        yield None if gone else _Tab(tab, longest)
    finally:
        await b.close()


async def look(url: str, *, cookies: list[dict] | None = None, proxy: str | None = None, longest: float = 22) -> tuple[str, str, str] | None:
    """The page after it settled: (where it ended up, its title, its HTML with each picture's real size). None when it didn't open."""
    async with _open(url, cookies, proxy, longest) as t:
        if t is None:
            return None
        await t.settle()
        for _ in range(14):  # what waits further down is loaded on the way there
            if t.late or not await t.ask(_DOWN):
                break
            await asyncio.sleep(0.22)
        await asyncio.sleep(0.4)
        for _ in range(16):  # an empty player is waiting for its file
            if t.late or await t.ask(f"{_ITEM}('waits')") != "yes":
                break
            await asyncio.sleep(0.5)
        await t.ask(_WALL)
        said = await t.ask(_TAKE)
        return (said[0], said[1].strip(), said[2]) if isinstance(said, list) and len(said) == 3 else None


@dataclass
class Found:
    """The thing a page is about: where it is, the page that gives it, and the name it was given."""

    url: str
    page: str
    name: str | None = None
    html: str = ""


async def find(url: str, *, cookies: list[dict] | None = None, proxy: str | None = None, longest: float = 40, picture: bool = False) -> Found | None:
    """Opens the page of one thing and gets to the thing itself: what its player plays, or what its download button gives, up to three pages in."""
    given: list[tuple[str, str | None]] = []
    played: list[str] = []  # what a player asked for by itself, when the page only shows a blob

    async def before(b: Browser, tab: Session) -> None:
        # The button's answer is only written down; the file is fetched by our own downloader.
        b.on("Browser.downloadWillBegin", lambda p, s: given.append((p.get("url", ""), p.get("suggestedFilename"))) if not p.get("url", "").startswith(("blob:", "data:")) else None)
        b.on("Network.requestWillBeSent", lambda p, s: played.append(p["request"]["url"]) if p.get("type") == "Media" and p["request"]["url"].startswith("http") else None)
        await b.send("Browser.setDownloadBehavior", {"behavior": "deny", "eventsEnabled": True}, timeout=5)

    async with _open(url, cookies, proxy, longest, before) as t:
        if t is None:
            return None
        await t.settle(4)
        at = str(await t.ask("location.href") or url)
        if picture:
            await t.ask(_WALL)
            said = await t.ask(_TAKE)
            own = read(said[0], said[2])[0] if isinstance(said, list) else []
            if own:
                return Found(own[0], at, None, said[2])
        for _ in range(4):
            pressed = False
            for step in range(16):
                if t.late:
                    break
                if given:
                    return Found(given[0][0], at, given[0][1])
                await t.ask(f"{_ITEM}('quiet')")
                media = await t.ask(f"{_ITEM}('media')")
                now = str(await t.ask("location.href") or at)
                if media or played:
                    return Found(str(media or played[0]), now)
                if now != at:
                    at = now
                    await t.settle(4)
                    break
                # An empty player gets a moment before anything is pressed.
                if not pressed and (step >= 6 or await t.ask(f"{_ITEM}('waits')") != "yes"):
                    pressed = True
                    if await t.ask(f"{_ITEM}('press')") == "":
                        return None  # nothing left to press
                await asyncio.sleep(0.5)
        return None


def probe(url: str, *, cookies: list[dict] | None = None, proxy: str | None = None) -> Candidate | None:
    """The post at this address, when the page shows pictures of its own."""
    from .openpost import Piece

    try:
        seen = asyncio.run(look(url, cookies=cookies, proxy=proxy))
    except Exception:  # noqa: BLE001  no page is an answer too
        return None
    if not seen or is_wall(seen[1], seen[0], url) or netcheck.inward(seen[0], url):
        return None
    if w := wall(seen[2]):
        return album(url, seen[1], w, cookies=cookies, proxy=proxy)
    post = [s for s in slides(seen[0], seen[2]) if not netcheck.inward(s[0], url)]
    own = [s[0] for s in post] or [u for u in read(seen[0], seen[2])[0] if not netcheck.inward(u, url)]
    if not own:
        return None
    kinds = {s[0]: (s[1], s[2]) for s in post}
    pieces = []
    for i, u in enumerate(own, 1):
        name = unquote(urlsplit(u).path.rsplit("/", 1)[-1])
        kind, still = kinds.get(u, ("image", None))
        name = name if _PICTURE.search(name) or kind == "video" and name.endswith(".mp4") else f"{name or i}.{'mp4' if kind == 'video' else 'jpg'}"
        pieces.append(Piece(u, kind, safe_filename(name), still, larger=[c for c in copies(u)[:-1] if not netcheck.inward(c, url)]))
    films = sum(p.kind == "video" for p in pieces)
    return Candidate(url=url, kind="gallery", source="open", page_url=url, title=seen[1] or None, score=150,
                     note=f"{len(pieces)} picture(s)" if not films else f"{len(pieces)} piece(s), {films} video",
                     info={"count": len(pieces), "videos": films, "unbounded": False, "via": "page", "author": None, "pieces": pieces})


_ALBUM = re.compile(r"/(a|album|albums|gallery|galleries|folder|folders|collection|set|sets)/[^/]+", re.I)


def is_album(url: str) -> bool:
    return bool(_ALBUM.search(urlsplit(url).path))


def album(url: str, title: str, w: dict[str, Any], *, cookies: list[dict] | None = None, proxy: str | None = None) -> Candidate:
    """An album: every card's page, on all the pages the album has (twenty at most)."""
    cards, seen, nxt = list(w["cards"]), {url}, w.get("next")
    while nxt and nxt not in seen and len(seen) < 20 and len(cards) < 2000 and not netcheck.inward(nxt, url):
        seen.add(nxt)
        try:
            more = asyncio.run(look(nxt, cookies=cookies, proxy=proxy))
        except Exception:  # noqa: BLE001
            break
        got = wall(more[2]) if more else None
        fresh = [c for c in (got or {"cards": []})["cards"] if c["url"] not in {k["url"] for k in cards}]
        if not fresh:
            break
        cards += fresh
        nxt = got["next"] if got else None
    cards = [c for c in cards if not netcheck.inward(c["url"], url)]
    films = sum(c["kind"] == "video" for c in cards)
    return Candidate(url=url, kind="album", source="page", page_url=url, title=title or None, score=180,
                     note=f"{len(cards)} item(s), {films} video", info={"count": len(cards), "videos": films, "cards": cards, "cookies": cookies})


def quick(card: dict[str, Any], album_url: str, proxy: str | None) -> Found | None:
    """Many pages name their file already as they are sent, and then no browser is needed."""
    from . import itempage

    if itempage.MEDIA_FILE.search(urlsplit(card["url"]).path):
        return Found(card["url"], album_url)
    if card["kind"] == "picture":
        return None
    page = itempage.fetch(card["url"], album_url, proxy)
    media = itempage.media_in(*page) if page else None
    # An address in a page's code can be unfinished: its program adds a pass that lasts minutes. Only one that answers with a file counts.
    return Found(media, page[0]) if page and media and itempage.gives(media, page[0], proxy) else None


def download_album(c: Candidate, outdir: Path, ydl: Any, connections: int, proxy: str | None, log: Callable[[str], None]) -> list[Path]:
    from ..download import download

    cards = (c.info or {})["cards"]
    into = outdir / safe_filename(c.title or "Album") if len(cards) > 1 else outdir
    files: list[Path] = []
    for i, card in enumerate(cards, 1):
        try:
            got = quick(card, c.url, proxy) or asyncio.run(find(card["url"], cookies=(c.info or {}).get("cookies"), proxy=proxy, picture=card["kind"] == "picture"))
            if not got or netcheck.inward(got.url, c.url):
                log(f"{card['name'] or card['url']}: its page didn't give the file")
                continue
            name = card["name"] if "." in card["name"][-6:] else got.name or unquote(urlsplit(got.url).path.rsplit("/", 1)[-1])
            sizes = copies(got.url) if card["kind"] == "picture" else [got.url]
            one = Candidate(url=sizes[-1], kind="hls" if ".m3u8" in got.url else "file", source="page", page_url=got.page, title=card["name"] or None, filename=safe_filename(name),
                            headers={"Referer": got.page})
            files += download(one, into, ydl, connections, proxy, log=lambda m: None)
            log(f"{name} ({i} of {len(cards)})")
        except Exception as e:  # noqa: BLE001  one that fails doesn't take the rest with it
            log(f"{card['name'] or card['url']}: {str(e)[:120]}")
        events.emit("progress", percent=round(i * 100 / len(cards), 1))
    if not files:
        raise RuntimeError("none of the album's items gave its file")
    if len(files) < len(cards):
        log(f"{len(files)} of {len(cards)} saved")
    return files
