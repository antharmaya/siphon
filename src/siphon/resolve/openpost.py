"""Reads a post's pictures, sound and video through the open format its site already speaks.

One reader per format, never one per site: ActivityPub (Mastodon, Pixelfed, Misskey, ...), AT Protocol
(Bluesky, ...), the MediaWiki API, IIIF (libraries and museums) and oEmbed photos. What each reader was
written from is in docs/engine/open-posts.md. The phone's twin is android engine/open/OpenPosts.kt, and both
are held to tests/shared/open_posts.json.

Everything a site answers is data: capped in size, parsed, never run.
"""

from __future__ import annotations

import hashlib
import json
import re
import shutil
from collections.abc import Callable
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any
from urllib.parse import parse_qs, quote, urljoin, urlsplit

import httpx

from .. import netcheck
from ..media import ext_for_mime, safe_filename
from ..models import Candidate
from . import markup

PAGE = "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.5"
ACTIVITY = 'application/activity+json, application/ld+json; profile="https://www.w3.org/ns/activitystreams"'
JSON = "application/json"
MAX_BYTES = 8_000_000  # the manifest of a long book is a few MB
CAP = 80
AT_API = "https://public.api.bsky.app/xrpc/"
UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"


@dataclass
class Answer:
    url: str  # after redirects
    type: str
    body: str


Get = Callable[[str, str], "Answer | None"]  # (address, Accept) -> the answer, None when there is none


@dataclass
class Piece:
    url: str
    kind: str  # image | video | audio
    name: str
    preview: str | None = None
    larger: list[str] = field(default_factory=list)  # guesses at a larger copy, tried before `url`
    referer: str | None = None  # the page the file was found on, when that isn't the post's own


@dataclass
class Post:
    via: str  # which format it was read through
    title: str | None
    author: str | None
    pieces: list[Piece] = field(default_factory=list)
    truncated: bool = False  # the post holds more than was listed


def read(url: str, get: Get, cap: int = CAP) -> Post | None:
    """The post at `url`, or None when it speaks none of these formats or holds nothing to save."""
    if at := _at_address(url):
        return _atproto(at, get)
    asked = parse_qs(urlsplit(url).query)
    for key in ("iiif-content", "manifest"):  # a viewer's address that names the manifest it shows
        if (m := (asked.get(key) or [""])[0]).startswith(("http://", "https://")):
            return _iiif(_json(get(m, JSON)), cap)
    page = get(url, PAGE)
    if page is None:
        return None
    if (data := _json(page)) is not None:
        return _iiif(data, cap) or _activity(data, page.url, cap)

    found: dict[str, str] = {}
    script = ""
    for t in markup.tags(page.body, "link", "a", "script"):
        if t.name == "script":
            if not script and '"wgPageName"' in t.text:
                script = t.text
            continue
        href, kind = t.attrs.get("href", ""), t.attrs.get("type", "").lower()
        rel = t.attrs.get("rel", "").lower().split()
        if not href:
            continue
        if t.name == "a":
            if _MANIFEST.search(href):
                found.setdefault("iiif", urljoin(page.url, href))
        elif "alternate" in rel and href.startswith("at://"):
            found.setdefault("at", href)
        elif "alternate" in rel and ("activity+json" in kind or "ns/activitystreams" in kind):
            found.setdefault("activity", urljoin(page.url, href))
        elif "alternate" in rel and "iiif.io/api/presentation" in kind:
            found["iiif"] = urljoin(page.url, href)
        elif "alternate" in rel and kind == "application/json+oembed":
            found.setdefault("oembed", urljoin(page.url, href))
        elif "edituri" in rel and "api.php" in href:
            found.setdefault("wiki", urljoin(page.url, href).split("?")[0])

    if (at := found.get("at")) and (m := _AT_URI.match(at)):
        if post := _atproto((m[1], m[2]), get):
            return post
    if ap := found.get("activity"):
        post = _activity(_json(get(ap, ACTIVITY)), page.url, cap) or _mastodon(page.url, get, cap)
        if post:
            return post
    if api := found.get("wiki"):
        return _wiki(api, script, page.url, get, cap)
    if m := found.get("iiif"):
        if post := _iiif(_json(get(m, JSON)), cap):
            return post
    if card := found.get("oembed"):
        return _oembed(_json(get(card, JSON)), page.url)
    return None


def told_by_address(url: str) -> bool:
    """Whether the address alone looks like an open format's, for sites another engine also knows: X or
    Instagram isn't asked for a page that would say nothing."""
    path = urlsplit(url).path
    return bool(_AT_PATH.match(path) or _WIKI_PATH.search(path) or _FEDI_PATH.match(path))


# --- the formats

_WIKI_PATH = re.compile(r"/wiki/[^/:]{2,40}:.")
_FEDI_PATH = re.compile(r"^/@[\w.@-]+/\d{1,20}/?$")

_AT_PATH = re.compile(r"^/profile/(did:[a-z]+:[\w.:%-]+|[\w-]+(?:\.[\w-]+)+)/post/([a-z2-7]{13})/?$")
_AT_URI = re.compile(r"^at://([^/]+)/app\.bsky\.feed\.post/([\w.~:-]+)$")
_MANIFEST = re.compile(r"iiif.*/manifest(?:\.json)?(?:$|\?)", re.I)


def _at_address(url: str) -> tuple[str, str] | None:
    """(who, record) of an AT Protocol app's post address. The record key's shape is the protocol's own."""
    m = _AT_PATH.match(urlsplit(url).path)
    return (m[1], m[2]) if m else None


def _atproto(at: tuple[str, str], get: Get) -> Post | None:
    who, key = at
    if not who.startswith("did:"):
        who = _s(_json(get(f"{AT_API}com.atproto.identity.resolveHandle?handle={quote(who)}", JSON)), "did") or ""
        if not who:
            return None
    uri = quote(f"at://{who}/app.bsky.feed.post/{key}", safe="")
    got = _json(get(f"{AT_API}app.bsky.feed.getPosts?uris={uri}", JSON))
    post = next(iter(_dicts(got, "posts")), None)
    if post is None:
        return None
    embed = post.get("embed") or {}
    embed = embed.get("media") or embed  # a quote with pictures of its own
    author = _s(post.get("author"), "handle")
    pieces = []
    for i in [*_dicts(embed, "images"), *_dicts(embed, "items")]:
        if u := _web(i.get("fullsize")):
            pieces.append(Piece(u, "image", _name(author, key, len(pieces) + 1, u, None, "jpg"),
                                _web(i.get("thumb") or i.get("thumbnail"))))
    return Post("atproto", markup.words(_s(post.get("record"), "text")), author, pieces) if pieces else None


def _activity(data: Any, page: str, cap: int) -> Post | None:
    if isinstance(data, dict) and isinstance(data.get("object"), dict) and data.get("type") in ("Create", "Update"):
        data = data["object"]
    if not isinstance(data, dict) or data.get("type") not in ("Note", "Article", "Page", "Question", "Image"):
        return None
    if "@context" not in data and "attributedTo" not in data:
        return None
    by = data.get("attributedTo")
    by = by[0] if isinstance(by, list) and by else by
    who = by if isinstance(by, str) else (_s(by, "preferredUsername") or _s(by, "id") or "") if isinstance(by, dict) else ""
    author = who.rstrip("/").rsplit("/", 1)[-1].lstrip("@") or None
    key = _last(_s(data, "id") or page)
    attached = data.get("attachment") or []
    if data["type"] == "Image":
        attached = [data]
    found: list[tuple[str, str | None, str | None]] = []
    for a in attached if isinstance(attached, list) else [attached]:
        if not isinstance(a, dict):
            continue
        mime = _s(a, "mediaType")
        best = _best_link(a.get("url") if a.get("url") is not None else a.get("href"), mime)
        if best is None:
            continue
        url, mime = best
        if _kind(mime, url) or a.get("type") == "Image":
            icon = a.get("icon")
            small = _best_link(icon.get("url") if isinstance(icon, dict) else icon, None)
            found.append((url, mime or ("image/jpeg" if a.get("type") == "Image" and not _kind(None, url) else None),
                          small[0] if small else None))
    pieces = _pieces(found, author, key)
    title = markup.words(_s(data, "name")) or markup.words(_s(data, "content")) or markup.words(_s(data, "summary"))
    return Post("activitypub", title, author, pieces[:cap], len(pieces) > cap) if pieces else None


def _best_link(value: Any, mime: str | None) -> tuple[str, str | None] | None:
    """`url` is an address, a Link, or several Links to the same thing: the largest one siphon can keep."""
    options = []
    for v in value if isinstance(value, list) else [value]:
        if isinstance(v, str):
            options.append((0, _web(v), mime))
        elif isinstance(v, dict):
            m = _s(v, "mediaType") or mime
            options.append((_n(v, "height") * max(_n(v, "width"), 1), _web(v.get("href") or v.get("url")), m))
    options = [o for o in options if o[1] and (o[2] is None or _kind(o[2], o[1]))]
    if not options:
        return None
    best = max(options, key=lambda o: o[0])
    return best[1], best[2]


def _mastodon(page: str, get: Get, cap: int) -> Post | None:
    """A server that gives ActivityPub only to servers that sign still answers its own public client API."""
    parts = urlsplit(page)
    key = parts.path.rstrip("/").rsplit("/", 1)[-1]
    if not re.fullmatch(r"\d{1,20}", key):
        return None
    data = _json(get(f"{parts.scheme}://{parts.netloc}/api/v1/statuses/{key}", JSON))
    if not isinstance(data, dict):
        return None
    data = data["reblog"] if isinstance(data.get("reblog"), dict) else data
    author = _s(data.get("account"), "acct")
    found = []
    for m in _dicts(data, "media_attachments"):
        u = _web(m.get("remote_url")) or _web(m.get("url"))
        kind = {"image": "image/jpeg", "gifv": "video/mp4", "video": "video/mp4", "audio": "audio/mpeg"}.get(_s(m, "type") or "")
        if u and (kind or _kind(None, u)):
            found.append((u, None if _kind(None, u) else kind, _web(m.get("preview_url"))))
    pieces = _pieces(found, author, key)
    title = markup.words(_s(data, "spoiler_text")) or markup.words(_s(data, "content"))
    return Post("mastodon", title, author, pieces[:cap], len(pieces) > cap) if pieces else None


_WG_NAME = re.compile(r'"wgPageName":("(?:[^"\\]|\\.){1,600}")')
_WG_SPACE = re.compile(r'"wgNamespaceNumber":(-?\d{1,4})')


def _wiki(api: str, script: str, page: str, get: Get, cap: int) -> Post | None:
    """A file's page gives the file; a category gives its files. Other pages are for reading."""
    name, space = _WG_NAME.search(script), _WG_SPACE.search(script)
    title = _loads(name[1]) if name else None
    number = int(space[1]) if space else None
    if not isinstance(title, str) or number is None:
        q = parse_qs(urlsplit(page).query).get("title")
        title = q[0] if q else _unquote(urlsplit(page).path.rsplit("/", 1)[-1])
        head = title.split(":")[0].lower()
        number = 6 if head in ("file", "image") else 14 if head == "category" else None
    if number not in (6, 14):
        return None
    title = title.replace("_", " ")
    what = "url|size|mime|user"
    base = f"{api}?action=query&format=json&formatversion=2&prop=imageinfo&iiprop={quote(what)}&iiurlwidth=640"
    if number == 6:
        ask = f"{base}&titles={quote(title)}"
    else:  # 50 is the most the API makes small versions for at once
        ask = f"{base}&generator=categorymembers&gcmtype=file&gcmlimit=50&gcmtitle={quote(title)}"
    pieces: list[Piece] = []
    author, more = None, ""
    for _ in range(cap // 50 + 2):
        data = _json(get(ask + more, JSON))
        for p in _dicts(data.get("query") if isinstance(data, dict) else None, "pages"):
            info = next(iter(_dicts(p, "imageinfo")), None)
            u = _web((info or {}).get("url"))
            mime = _s(info, "mime")
            if not u or not (_kind(mime, u) or number == 6):
                continue
            called = (_s(p, "title") or _unquote(_last(u))).split(":", 1)[-1]
            pieces.append(Piece(u, _kind(mime, u) or "file", safe_filename(called), _web(info.get("thumburl"))))
            author = author or _s(info, "user")
        go_on = data.get("continue") if isinstance(data, dict) else None
        if number == 6 or len(pieces) > cap or not isinstance(go_on, dict):
            break
        more = "".join(f"&{quote(str(k))}={quote(str(v))}" for k, v in sorted(go_on.items()))
    if not pieces:
        return None
    called = title.split(":", 1)[-1]
    if number == 6:
        called = called.rsplit(".", 1)[0]
    return Post("mediawiki", called, author if number == 6 else None, pieces[:cap], len(pieces) > cap)


def _iiif(data: Any, cap: int) -> Post | None:
    if not isinstance(data, dict):
        return None
    says = data.get("@context")
    if not any("iiif.io/api/presentation" in str(c) for c in (says if isinstance(says, list) else [says])):
        return None
    bodies: list[dict] = []
    for canvas in _dicts(data, "items"):  # version 3
        for sheet in _dicts(canvas, "items"):
            for note in _dicts(sheet, "items"):
                if note.get("motivation") in (None, "painting", ["painting"]):
                    bodies += _choice(note.get("body"), "items")
    for order in _dicts(data, "sequences")[:1]:  # version 2
        for canvas in _dicts(order, "canvases"):
            for note in _dicts(canvas, "images"):
                bodies += _choice(note.get("resource"), "default")
    title = markup.words(_label(data.get("label")))
    pieces: list[Piece] = []
    for b in bodies:
        u = _web(b.get("id") or b.get("@id"))
        kind = _kind(_s(b, "format"), u or "") or {"image": "image", "video": "video", "sound": "audio"}.get(
            (_s(b, "type") or _s(b, "@type") or "").rsplit(":", 1)[-1].lower())
        service = b.get("service")
        service = next((s for s in (service if isinstance(service, list) else [service]) if isinstance(s, dict)), {})
        at = _web(service.get("id") or service.get("@id"))
        small = None
        if at and kind == "image":
            at = at.rstrip("/")
            about = f"{service.get('type')} {service.get('@type')} {service.get('@context')} {service.get('profile')}"
            three = "ImageService3" in about or "api/image/3" in about
            u = f"{at}/full/{'max' if three else 'full'}/0/default.jpg"
            if "level0" not in about:
                small = f"{at}/full/400,/0/default.jpg"
        if u and kind:
            ext = "jpg" if at and kind == "image" else _ext(u, _s(b, "format"), "jpg")
            stem = safe_filename(title or "page", 120)
            pieces.append(Piece(u, kind, f"{stem} {len(pieces) + 1:03d}.{ext}", small))
        if len(pieces) > cap:
            break
    return Post("iiif", title, None, pieces[:cap], len(pieces) > cap) if pieces else None


def _choice(body: Any, key: str) -> list[dict]:
    """A page of a book has one picture. Where it offers several of the same page, the first is the default."""
    body = body[0] if isinstance(body, list) and body else body
    if isinstance(body, dict) and str(body.get("type") or body.get("@type")).endswith("Choice"):
        inner = body.get(key)
        body = inner[0] if isinstance(inner, list) and inner else inner
    if isinstance(body, dict) and isinstance(body.get("source"), dict):  # a part of a picture: take all of it
        body = body["source"]
    return [body] if isinstance(body, dict) else []


def _label(v: Any) -> str | None:
    """A IIIF label is a text, a list, {"@value": text}, or {"en": [text]}."""
    while isinstance(v, (list, dict)):
        v = (v[0] if v else None) if isinstance(v, list) else v.get("@value") or v.get("en") or next(iter(v.values()), None)
    return v if isinstance(v, str) else None


def _oembed(data: Any, page: str) -> Post | None:
    if _s(data, "type") != "photo" or not (u := _web(data.get("url"))):
        return None
    author = _s(data, "author_name")
    name = _name(author, _last(page), 1, u, None, "jpg")
    return Post("oembed", markup.words(_s(data, "title")), author, [Piece(u, "image", name, _web(data.get("thumbnail_url")))])


# --- small things

_KINDS = {
    "image": {"jpg", "jpeg", "png", "gif", "webp", "avif", "heic", "bmp", "tif", "tiff", "svg", "jxl"},
    "video": {"mp4", "webm", "mov", "m4v", "mkv", "ogv"},
    "audio": {"mp3", "m4a", "ogg", "oga", "opus", "flac", "wav", "aac"},
}


def _pieces(found: list[tuple[str, str | None, str | None]], author: str | None, key: str) -> list[Piece]:
    out = []
    for url, mime, small in dict.fromkeys(found):
        kind = _kind(mime, url)
        if kind:
            out.append(Piece(url, kind, _name(author, key, len(out) + 1, url, mime, {"image": "jpg", "video": "mp4", "audio": "mp3"}[kind]), small))
    return out


def _kind(mime: str | None, url: str) -> str | None:
    head = (mime or "").split("/")[0].lower()
    if head in _KINDS:
        return head
    if mime == "application/ogg":
        return "audio"
    if mime:
        return None
    ext = _url_ext(url)
    return next((k for k, exts in _KINDS.items() if ext in exts), None)


def _url_ext(url: str) -> str:
    """The extension in an address: `/a.jpg`, or `/a@jpeg` as AT Protocol's picture hosts write it."""
    m = re.search(r"[.@]([A-Za-z0-9]{2,5})$", urlsplit(url).path)
    return m[1].lower() if m else ""


def _ext(url: str, mime: str | None, usual: str) -> str:
    ext = _url_ext(url)
    if any(ext in exts for exts in _KINDS.values()):
        return {"jpeg": "jpg"}.get(ext, ext)
    return ext_for_mime(mime) or usual


def _name(author: str | None, key: str, n: int, url: str, mime: str | None, usual: str) -> str:
    return safe_filename("_".join(p for p in (author, key, str(n)) if p)) + "." + _ext(url, mime, usual)


def _last(url: str) -> str:
    return re.sub(r"[^\w.-]", "", urlsplit(url).path.rstrip("/").rsplit("/", 1)[-1])[:60]


def _unquote(s: str) -> str:
    from urllib.parse import unquote
    return unquote(s)


def _web(v: Any) -> str | None:
    if not isinstance(v, str):
        return None
    v = "https:" + v if v.startswith("//") else v.strip()
    return v if v.startswith(("http://", "https://")) and urlsplit(v).hostname else None


def _s(d: Any, key: str) -> str | None:
    v = d.get(key) if isinstance(d, dict) else None
    return v if isinstance(v, str) and v.strip() else None


def _n(d: dict, key: str) -> int:
    v = d.get(key)
    return v if isinstance(v, int) and not isinstance(v, bool) and v > 0 else 0


def _dicts(d: Any, key: str) -> list[dict]:
    v = d.get(key) if isinstance(d, dict) else None
    return [x for x in v if isinstance(x, dict)] if isinstance(v, list) else []


def _loads(text: str) -> Any:
    try:
        return json.loads(text)
    except (ValueError, RecursionError):
        return None


def _json(a: Answer | None) -> Any:
    return _loads(a.body) if a is not None and a.body.lstrip()[:1] in ("{", "[") else None


# --- on the engine: asking the site, and saving what it holds

def getter(client: httpx.Client) -> Get:
    def get(url: str, accept: str) -> Answer | None:
        try:
            with client.stream("GET", url, headers={"Accept": accept}) as r:
                kind = r.headers.get("content-type", "").lower()
                if r.status_code >= 400 or not ("html" in kind or "json" in kind):
                    return None
                body = b""
                for chunk in r.iter_bytes():
                    body += chunk
                    if len(body) > MAX_BYTES:
                        return None
                return Answer(str(r.url), kind, body.decode(r.encoding or "utf-8", "replace"))
        except (httpx.HTTPError, ValueError, LookupError, netcheck.LocalNetworkRefused):
            return None
    return get


def probe(url: str, proxy: str | None = None, cap: int = CAP, timeout: float = 8) -> Candidate | None:
    """The post at `url` as one Candidate. Never raises."""
    with httpx.Client(headers={"User-Agent": UA, "Accept-Language": "en"}, follow_redirects=True, proxy=proxy,
                      timeout=timeout, event_hooks={"request": [netcheck.hop_guard(url)]}) as client:
        try:
            post = read(url, getter(client), cap)
        except (ValueError, RecursionError):
            return None
    if post is None:
        return None
    pieces = [p for p in post.pieces if not netcheck.inward(p.url, url)]
    if not pieces:
        return None
    videos = sum(p.kind != "image" for p in pieces)
    note = f"{len(pieces)}{'+' if post.truncated else ''} item(s)" + (f" ({videos} video)" if videos else "")
    return Candidate(url=url, kind="gallery", source="open", page_url=url, title=post.title, score=155, note=note,
                     info={"count": len(pieces), "videos": videos, "unbounded": post.truncated, "via": post.via,
                           "author": post.author, "pieces": pieces})


def _is_picture(f: Path) -> bool:
    with f.open("rb") as h:
        b = h.read(16)
    return b.startswith((b"\xff\xd8", b"\x89PNG", b"GIF8", b"BM", b"II*\0", b"MM\0*")) or b[:4] == b"RIFF" or b[4:8] == b"ftyp"


GONE = (401, 403, 404, 410)


def download(cand: Candidate, outdir: Path, proxy: str | None = None, everything: bool = False, rate: float | None = None,
             log: Callable[[str], None] = lambda m: None) -> list[Path]:
    """Every piece of the post into `outdir`. A piece the site no longer has is left out. Any other failure is
    raised once the rest is here, and the next run carries on with what's missing: a post with holes isn't done."""
    from ..download import unique
    from ..download.segmented import SegmentedDownloader

    info = cand.info or {}
    if info.get("unbounded"):
        if not everything:
            raise RuntimeError(f"{cand.note}: more than one post's worth; re-run with --gallery-all to fetch it all")
        whole = probe(cand.url, proxy=proxy, cap=5_000)
        info = whole.info if whole and whole.info else info
    pieces = info.get("pieces") or []
    work = outdir / f".siphon-post-{hashlib.sha256(cand.url.encode()).hexdigest()[:12]}"
    work.mkdir(parents=True, exist_ok=True)
    here: list[tuple[Path, str]] = []
    gone, why = 0, None
    for i, p in enumerate(pieces, 1):
        done = work / f"{i:04d} {p.name}"
        if not done.is_file():
            part = work / f"{i}.part"
            try:
                for n, address in enumerate([*p.larger, p.url]):
                    try:
                        SegmentedDownloader(connections=2, proxy=proxy, rate=rate).download(
                            address, part, {"User-Agent": UA, "Referer": p.referer or cand.url}, page=cand.url)
                        if n < len(p.larger) and not _is_picture(part):
                            raise RuntimeError("not a picture")
                        break
                    except Exception:  # noqa: BLE001  a guess may be wrong; the address that was shown may not
                        if n == len(p.larger):
                            raise
                        part.unlink(missing_ok=True)
                part.rename(done)
            except Exception as e:  # noqa: BLE001  the rest of the post is still wanted
                if isinstance(e, httpx.HTTPStatusError) and e.response.status_code in GONE:
                    gone += 1
                else:
                    why = why or e
                log(f"piece {i} of {len(pieces)} didn't come: {type(e).__name__}: {str(e)[:120]}")
                continue
        here.append((done, p.name))
    if why:
        raise RuntimeError(f"{len(here)} of {len(pieces)} pieces came; run it again for the rest: {why}") from why
    if not here:
        shutil.rmtree(work, ignore_errors=True)
        raise RuntimeError("the site no longer has this post's files")
    out = []
    for f, name in here:
        dest = unique(outdir / name)
        f.rename(dest)
        out.append(dest)
    shutil.rmtree(work, ignore_errors=True)
    return out
