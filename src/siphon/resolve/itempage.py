"""The page of one thing, read as it is sent: many name their file in a player, a tag or a script.

It answers in a moment. A page that only builds its player with a program is opened in the browser instead
(see pagepost.find). The phone's twin is android engine/sites/ItemPage.kt.
"""

from __future__ import annotations

import re
from dataclasses import dataclass, field
from html.parser import HTMLParser
from urllib.parse import urljoin, urlsplit

import httpx

from .. import netcheck

_VIDEO_FILE = re.compile(r"\.(mp4|m4v|webm|mkv|mov|avi|wmv|flv|mpe?g|3gp|ogv)(?=$|[?#\s\"'<)])", re.I)
MEDIA_FILE = re.compile(r"\.(mp4|m4v|webm|mkv|mov|avi|wmv|flv|mpe?g|3gp|ogv|mp3|m4a|flac|wav|ogg|opus|aac|zip|rar|7z|pdf|epub)$", re.I)
_VOID = {"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr"}
_QUOTED = re.compile(r"https?:\\?/\\?/[^\s\"'<>]+?\.(?:mp4|m4v|webm|mkv|mov|avi|wmv|flv|mpe?g|3gp|ogv)(?:\?[^\s\"'<>]*)?(?=[\s\"'<>\\]|$)", re.I)
# Asked under Siphon's own name, as follow.py does: some sites refuse a program dressed as a browser.
UA = "Siphon (+https://github.com/antharmaya/siphon)"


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


def fetch(url: str, came_from: str, proxy: str | None = None) -> tuple[str, str] | None:
    """(where it ended up, its page), or None when it isn't one."""
    try:
        with httpx.Client(follow_redirects=True, timeout=15, proxy=proxy, headers={"User-Agent": UA, "Referer": came_from},
                          event_hooks={"request": [netcheck.hop_guard(came_from)]}) as c:
            r = c.get(url)
            return None if r.status_code >= 400 or "html" not in r.headers.get("content-type", "html") else (str(r.url), r.text[:3_000_000])
    except Exception:  # noqa: BLE001  the browser may still get there
        return None


def gives(url: str, page: str, proxy: str | None = None) -> bool:
    """Whether [url] answers with a file, asked for its first bytes only."""
    try:
        with httpx.Client(follow_redirects=True, timeout=15, proxy=proxy, headers={"User-Agent": UA, "Referer": page, "Range": "bytes=0-1023"},
                          event_hooks={"request": [netcheck.hop_guard(page)]}) as c, c.stream("GET", url) as r:
            return r.status_code < 400 and "html" not in r.headers.get("content-type", "")
    except Exception:  # noqa: BLE001
        return False
