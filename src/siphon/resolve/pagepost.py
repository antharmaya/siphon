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
from html.parser import HTMLParser
from typing import Any, Callable
from urllib.parse import unquote, urljoin, urlsplit

from .. import netcheck
from . import album
from ..media import safe_filename
from ..models import Candidate
from .cdp import Browser, Session, find_chrome, setup_target, ua_override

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


async def look(url: str, *, cookies: list[dict] | None = None, proxy: str | None = None, longest: float = 22) -> tuple[str, str, str] | None:
    """The page after it settled: (where it ended up, its title, its HTML with each picture's real size). None when it didn't open."""
    exe = find_chrome()
    if not exe:
        return None
    b = await Browser.launch(exe, headless=True, profile=None, proxy=proxy, args=["--mute-audio"])
    main: asyncio.Future[Session] = asyncio.get_running_loop().create_future()
    try:
        agent = ua_override((await b.send("Browser.getVersion", timeout=10)).get("product", ""))

        async def attached(p: dict, _parent: Session | None) -> None:
            t = p.get("targetInfo", {})
            s = Session(b, p["sessionId"], t.get("targetId", ""), t.get("type", ""), t.get("url", ""), t.get("openerId"))
            b.sessions[s.id] = s
            if s.type != "page" or main.done():
                await s.send("Runtime.runIfWaitingForDebugger", timeout=5)
                return
            await setup_target(s, init_scripts=[], bindings=[], blocked=[], user_agent=agent)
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

        async def ask(code: str) -> Any:
            try:
                return (await tab.send("Runtime.evaluate", {"expression": code, "returnByValue": True}, 6)).get("result", {}).get("value")
            except Exception:  # noqa: BLE001  between two pages there is nobody to answer
                return None

        until = asyncio.get_running_loop().time() + longest
        if (await tab.send("Page.navigate", {"url": url}, timeout=30)).get("errorText"):
            return None
        last, still = "", 0
        while asyncio.get_running_loop().time() < until and still < (2 if last[6:7] not in ("", "0") else 12):
            await asyncio.sleep(0.45)
            now = str(await ask(_SIZE) or "")
            if not now.startswith("ready"):
                continue
            still, last = (still + 1 if now == last else 0), now
        for _ in range(14):  # what waits further down is loaded on the way there
            if asyncio.get_running_loop().time() > until or not await ask(_DOWN):
                break
            await asyncio.sleep(0.22)
        await asyncio.sleep(0.4)
        said = await ask(_TAKE)
        return (said[0], said[1].strip(), said[2]) if isinstance(said, list) and len(said) == 3 else None
    finally:
        await b.close()


def probe(url: str, *, cookies: list[dict] | None = None, proxy: str | None = None,
          log: Callable[[str], None] = lambda m: None) -> Candidate | None:
    """The post at this address, when the page shows pictures of its own."""
    from .openpost import Piece

    try:
        seen = asyncio.run(look(url, cookies=cookies, proxy=proxy))
    except Exception:  # noqa: BLE001  no page is an answer too
        return None
    if not seen or is_wall(seen[1], seen[0], url) or netcheck.inward(seen[0], url):
        return None
    post = [s for s in slides(seen[0], seen[2]) if not netcheck.inward(s[0], url)]
    own = [s[0] for s in post] or [u for u in read(seen[0], seen[2])[0] if not netcheck.inward(u, url)]
    # An album: its video tiles show stills, and each opens a page with the real file.
    tiles = [] if post else album.entries(seen[0], seen[2])
    videos = [e for e in tiles if e.kind == "video"]
    found: list[tuple[album.Entry, str]] = []
    missed: list[album.Entry] = []
    if videos:
        stills = {_key(s) for e in videos for s in e.stills}
        own = [u for u in own if _key(u) not in stills]
        found, missed = album.follow(videos, seen[0], proxy=proxy, cookies=cookies, log=log)
    if not own and not found:
        return None
    kinds = {s[0]: (s[1], s[2]) for s in post}
    pieces = []
    for i, u in enumerate(own, 1):
        name = unquote(urlsplit(u).path.rsplit("/", 1)[-1])
        kind, still = kinds.get(u, ("image", None))
        name = name if _PICTURE.search(name) or kind == "video" and name.endswith(".mp4") else f"{name or i}.{'mp4' if kind == 'video' else 'jpg'}"
        pieces.append(Piece(u, kind, safe_filename(name), still, larger=[c for c in copies(u)[:-1] if not netcheck.inward(c, url)]))
    for i, (e, file) in enumerate(found, 1):
        if not netcheck.inward(file, url):
            pieces.append(Piece(file, "video", safe_filename(album.file_name(e, file, i)), e.thumb, referer=e.url))
    films = sum(p.kind == "video" for p in pieces)
    note = f"{len(pieces)} picture(s)" if not films else f"{len(pieces)} piece(s), {films} video"
    if missed:
        note += f"; {len(missed)} video(s) whose file didn't turn up"
    return Candidate(url=url, kind="gallery", source="open", page_url=url, title=seen[1] or None, score=150, note=note,
                     info={"count": len(pieces), "videos": films, "unbounded": False, "via": "album" if videos else "page",
                           "author": None, "pieces": pieces, "missed": [e.url for e in missed]})


def _key(u: str) -> str:
    return _CUT.sub("", u.split("?")[0]).split("://", 1)[-1].lower()
