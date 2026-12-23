"""Embed fallback: when a site's own page refuses (login wall, bot check, 403), its official embed
player often still serves the same video to anyone, as long as the request says which page embeds
it (Referer). Sites publish that player in standard places, so one generic step covers many hosts
(Vimeo, Wistia, Loom, Dailymotion, SoundCloud, ...) instead of a fix per site.

Where the embed is found, in order:
  1. the page's own oEmbed link   <link rel="alternate" type="application/json+oembed" href=...>
  2. the page's player tags        og:video(:secure_url|:url), twitter:player
  3. iframes on the page           that a dedicated yt-dlp extractor claims
  4. the public oEmbed registry    oembed.com/providers.json, for pages too locked to fetch

Each embed URL is then handed back to yt-dlp with the original page as Referer.
"""

from __future__ import annotations

import fnmatch
import html
import json
import re
import time
from pathlib import Path
from urllib.parse import urljoin, urlsplit

import httpx

from .. import netcheck

UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
      "Chrome/140.0.0.0 Safari/537.36")
REGISTRY_URL = "https://oembed.com/providers.json"
REGISTRY_TTL = 7 * 24 * 3600
MAX_PAGE = 2_000_000
MAX_EMBEDS = 4
_MEDIA_TYPES = ("video/", "audio/", "image/", "application/octet-stream")

_OEMBED_LINK = re.compile(r"<link\b[^>]*\btype=[\"']application/(?:json|xml)\+oembed[\"'][^>]*>", re.I)
_META = re.compile(r"<meta\b[^>]*>", re.I)
_IFRAME = re.compile(r"<iframe\b[^>]*\bsrc=[\"']([^\"']+)[\"']", re.I)
_FRAME = re.compile(r"<iframe\b[^>]*>", re.I)
_ATTR = re.compile(r"""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
_PLAYER_KEYS = ("og:video:secure_url", "og:video:url", "og:video", "twitter:player")


def _attrs(tag: str) -> dict[str, str]:
    return {m.group(1).lower(): html.unescape(m.group(2) if m.group(2) is not None else m.group(3))
            for m in _ATTR.finditer(tag)}


def _iframe_src(snippet: str) -> str | None:
    m = _IFRAME.search(snippet or "")
    return html.unescape(m.group(1)) if m else None


def parse_page(page_url: str, text: str, claims=None) -> tuple[list[str], list[str]]:
    """(embed player URLs, oEmbed endpoints) found in a page's HTML. Pure, for tests.

    `claims(url) -> bool` says whether a dedicated extractor handles an iframe's src.
    """
    embeds: list[str] = []
    oembeds: list[str] = []
    for tag in _OEMBED_LINK.findall(text):
        href = _attrs(tag).get("href")
        if href:
            oembeds.append(urljoin(page_url, href))
    metas: dict[str, str] = {}
    for tag in _META.findall(text):
        a = _attrs(tag)
        key = (a.get("property") or a.get("name") or "").lower()
        if key in _PLAYER_KEYS and a.get("content") and key not in metas:
            metas[key] = a["content"]
    for key in _PLAYER_KEYS:
        if key in metas:
            embeds.append(urljoin(page_url, metas[key]))
    embeds += frames(page_url, text, claims)
    return embeds, oembeds


def frames(page_url: str, text: str, claims=None) -> list[str]:
    """The players in a page's own frames. Many pages name the address in data-src until the frame scrolls into sight."""
    out: dict[str, str] = {}
    for tag in _FRAME.findall(text):
        a = _attrs(tag)
        named = next((a[k] for k in ("src", "data-src", "data-lazy-src") if a.get(k) and not a[k].startswith("about:")), None)
        src = urljoin(page_url, named) if named else ""
        if src.startswith("http") and _key(src) != _key(page_url) and (claims is None or claims(src)):
            out.setdefault(_key(src), src)
    return list(out.values())


def _registry(client: httpx.Client, cache: Path) -> list[dict]:
    try:
        if cache.is_file() and time.time() - cache.stat().st_mtime < REGISTRY_TTL:
            return json.loads(cache.read_text())
    except (OSError, ValueError):
        pass
    try:
        r = client.get(REGISTRY_URL, timeout=10)
        r.raise_for_status()
        data = r.json()
        cache.parent.mkdir(parents=True, exist_ok=True)
        cache.write_text(json.dumps(data))
        return data
    except (httpx.HTTPError, ValueError, OSError):
        try:
            return json.loads(cache.read_text())  # stale beats nothing
        except (OSError, ValueError):
            return []


def registry_endpoints(url: str, providers: list[dict]) -> list[str]:
    """oEmbed endpoints whose URL schemes match `url` (the registry's `*` wildcards). Pure, for tests."""
    out = []
    for p in providers:
        for ep in p.get("endpoints") or []:
            schemes = ep.get("schemes") or []
            if any(fnmatch.fnmatchcase(url, s) for s in schemes):
                endpoint = (ep.get("url") or "").replace("{format}", "json")
                if endpoint:
                    out.append(endpoint)
    return out


def _from_oembed(client: httpx.Client, endpoint: str, url: str) -> str | None:
    try:
        params = None if "url=" in endpoint else {"url": url, "format": "json"}
        r = client.get(endpoint, params=params, timeout=8)
        if r.status_code != 200:
            return None
        return _iframe_src(r.json().get("html", ""))
    except (httpx.HTTPError, ValueError, AttributeError, netcheck.LocalNetworkRefused):
        return None


def discover(url: str, proxy: str | None = None, claims=None,
             cache: Path | None = None) -> list[str]:
    """Official embed player URLs for `url`, best first, without the URL itself. Never raises."""
    cache = cache or Path.home() / ".cache/siphon/oembed-providers.json"
    found: list[str] = []
    endpoints: list[str] = []
    with httpx.Client(headers={"User-Agent": UA, "Accept-Language": "en"}, follow_redirects=True,
                      proxy=proxy, timeout=10,
                      event_hooks={"request": [netcheck.hop_guard(url)]}) as client:
        try:
            with client.stream("GET", url) as r:
                # Anything but a media file can carry player tags (some sites send text/plain).
                ctype = r.headers.get("content-type", "").lower()
                if r.status_code < 400 and not ctype.startswith(_MEDIA_TYPES):
                    body = b""
                    for chunk in r.iter_bytes():
                        body += chunk
                        if len(body) > MAX_PAGE:
                            break
                    embeds, endpoints = parse_page(str(r.url), body.decode(r.encoding or "utf-8", "replace"),
                                                   claims)
                    found += embeds
        except (httpx.HTTPError, netcheck.LocalNetworkRefused):
            pass
        if not endpoints and not found:
            endpoints = registry_endpoints(url, _registry(client, cache))
        for ep in endpoints[:2]:
            if src := _from_oembed(client, ep, url):
                found.append(urljoin(url, src))

    seen, out = {_key(url)}, []
    for e in found:
        k = _key(e)
        if k not in seen and e.startswith("http"):
            seen.add(k)
            out.append(e)
    return out[:MAX_EMBEDS]


def _key(u: str) -> str:
    s = urlsplit(u)
    return f"{s.netloc.lower()}{s.path.rstrip('/')}?{s.query}"
