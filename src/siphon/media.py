"""Pure functions: is this URL/response media, what kind, is it an ad, a segment?

Kept free of I/O so the sniffer's judgement calls are unit-testable without a browser.
"""

from __future__ import annotations

import mimetypes
import re
from urllib.parse import parse_qsl, unquote, urlencode, urlsplit, urlunsplit

from .models import Kind

FILE_EXTS = {
    "mp4", "m4v", "webm", "mkv", "mov", "flv", "avi", "wmv", "3gp", "ogv",
    "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac",
}
SEGMENT_EXTS = {"ts", "m4s", "m4f", "cmfv", "cmfa", "aac", "vtt", "webvtt"}
SEGMENT_HINTS = re.compile(r"(seg(ment)?[-_]?\d+|frag(ment)?[-_\(]?\d+|chunk[-_]?\d+|/range/|init\.mp4|\binit[-_.])", re.I)
# Query params that slice one progressive file into byte ranges (FB/IG, Vimeo CDN, etc).
RANGE_PARAMS = {"bytestart", "byteend", "range", "_nc_rid"}

AD_HOSTS = (
    "doubleclick.net", "googlesyndication.com", "googleadservices.com", "imasdk.googleapis.com",
    "adservice.google.", "moatads.com", "adnxs.com", "criteo.", "taboola.com", "outbrain.com",
    "springserve.com", "spotxchange.com", "spotx.tv", "teads.tv", "amazon-adsystem.com",
    "adsrvr.org", "pubmatic.com", "rubiconproject.com", "openx.net", "smartadserver.com",
    "innovid.com", "serving-sys.com", "flashtalking.com", "aniview.com", "vidoomy.com",
    "exoclick.com", "trafficjunky.", "juicyads.com", "popads.net", "propellerads.", "a-ads.com",
    "adsterra.", "hilltopads.", "clickadu.", "tsyndicate.com", "magsrv.com", "realsrv.com",
)
# IAB display sizes in a path (…/300x250, banner_728x90.mp4) are video *ad* creatives.
# Ad-serving path shapes (…/ads/creatives/x.mp4, /vast/, /preroll/): a stronger, more general
# tell than any host list, which can never be complete.
AD_PATH = re.compile(r"/(ads?|adserver|adserve|creatives?|preroll|midroll|vast|vpaid)/", re.I)
IAB_SIZE = re.compile(r"(?<!\d)(300x250|728x90|970x250|160x600|300x600|320x50|468x60|970x90|336x280)(?!\d)")


def host(url: str) -> str:
    return (urlsplit(url).hostname or "").lower()


def is_ad(url: str) -> bool:
    h = host(url)
    path = urlsplit(url).path
    return any(a in h for a in AD_HOSTS) or bool(IAB_SIZE.search(path) or AD_PATH.search(path))


def ext_of(url: str) -> str:
    path = urlsplit(url).path.lower()
    last = path.rsplit("/", 1)[-1]
    return last.rsplit(".", 1)[-1] if "." in last else ""


def classify(url: str, content_type: str | None = None) -> Kind | None:
    """Return the media kind for a URL (+ optional Content-Type), or None if not media."""
    ct = (content_type or "").split(";")[0].strip().lower()
    ext = ext_of(url)
    low = url.lower()
    if "mpegurl" in ct or ext == "m3u8" or ".m3u8?" in low:
        return "hls"
    if "dash+xml" in ct or ext == "mpd" or ".mpd?" in low:
        return "dash"
    if url.startswith(("blob:", "data:")):
        return None
    if ct.startswith(("video/", "audio/")) or ext in FILE_EXTS:
        # A video/mp2t or .m4s response is a piece of a stream, not a file.
        if ct in ("video/mp2t", "video/iso.segment") or ext in SEGMENT_EXTS:
            return None
        return "file"
    if ct == "application/octet-stream" and ext in FILE_EXTS:
        return "file"
    return None


# A response is a page when it says so or its first bytes do; anything else someone links to is a file.
PAGE_TYPES = ("text/html", "application/xhtml+xml")
_HTML_START = re.compile(rb"^\s*(?:\xef\xbb\xbf)?\s*(?:<!doctype\s+html|<html\b|<head\b|<body\b)", re.I)
# Types whose usual extension Python's table gets wrong or lacks.
_MIME_EXT = {
    "application/gzip": "gz", "application/x-gzip": "gz", "application/x-tar": "tar",
    "application/zip": "zip", "application/x-7z-compressed": "7z", "application/vnd.rar": "rar",
    "application/x-rar-compressed": "rar", "application/x-xz": "xz", "application/zstd": "zst",
    "application/vnd.android.package-archive": "apk", "application/x-iso9660-image": "iso",
    "application/x-msdownload": "exe", "application/x-debian-package": "deb",
    "application/epub+zip": "epub", "application/json": "json", "text/plain": "txt",
    "text/csv": "csv", "image/jpeg": "jpg", "image/svg+xml": "svg", "audio/mpeg": "mp3",
    "audio/mp4": "m4a", "video/quicktime": "mov", "application/pdf": "pdf",
    "application/xml": "xml", "text/xml": "xml", "application/rss+xml": "xml", "application/atom+xml": "xml",
}
# A server-side script's address names the script, not what it sends: download.php can answer with a PDF.
SCRIPT_EXTS = {"php", "php5", "phtml", "asp", "aspx", "ashx", "jsp", "jspx", "cgi", "cfm", "do", "action"}
_DISP_PARAM = re.compile(r"""(?:^|;)\s*([\w*-]+)\s*=\s*("(?:[^"\\]|\\.)*"|[^;]*)""")


_XML_ROOT = re.compile(rb"^(?:\xef\xbb\xbf)?(?:\s+|<\?.*?\?>|<!--.*?-->|<!DOCTYPE[^>]*>)*+<([\w:.-]+)", re.S | re.I)
_LISTING_ROOTS = {"rss", "smil", "playlist", "smoothstreamingmedia"}  # the documents yt-dlp reads as lists or streams


def stream_or_listing(head: bytes) -> str | None:
    """"hls", "dash" or "listing" (a feed or playlist document) by a body's first bytes, else None.

    Servers send these as text/plain or application/xml, so the type can't be trusted: without this
    look, a podcast's address saves its XML instead of offering the episodes."""
    if head.removeprefix(b"\xef\xbb\xbf").lstrip().startswith(b"#EXTM3U"):
        return "hls"
    m = _XML_ROOT.match(head)
    root = m.group(1).decode("ascii", "replace").lower() if m else ""
    if root == "mpd":
        return "dash"
    return "listing" if root in _LISTING_ROOTS else None


def is_page(content_type: str | None, head: bytes = b"") -> bool:
    """True for an HTML page (by its Content-Type, or by its first bytes when the type lies)."""
    ct = (content_type or "").split(";")[0].strip().lower()
    return ct in PAGE_TYPES or bool(_HTML_START.match(head))


def is_attachment(disposition: str | None) -> bool:
    return (disposition or "").strip().lower().startswith("attachment")


def disposition_filename(disposition: str | None) -> str | None:
    """The file name a Content-Disposition header gives (RFC 6266), or None.

    `filename*=UTF-8''na%C3%AFve.pdf` (RFC 5987) wins over `filename=`: it is the one that carries
    non-ASCII names correctly. Percent-decoding keeps `+` as `+`. Any path is cut to its last part.
    """
    if not disposition:
        return None
    params: dict[str, str] = {}
    for key, raw in _DISP_PARAM.findall(disposition):
        v = raw.strip()
        if v.startswith('"') and v.endswith('"') and len(v) >= 2:
            v = re.sub(r"\\(.)", r"\1", v[1:-1])
        params[key.lower()] = v
    name = None
    if star := params.get("filename*"):
        charset, _, rest = star.partition("'")
        _lang, _, value = rest.partition("'")
        if value:
            try:
                name = unquote(value, encoding=charset or "utf-8", errors="strict")
            except (LookupError, UnicodeDecodeError):
                name = unquote(value, encoding="latin-1")
    if not name:
        name = params.get("filename")
    if not name:
        return None
    name = name.replace("\\", "/").rsplit("/", 1)[-1].strip().strip(".")
    return name or None


def ext_for_mime(mime: str | None) -> str:
    """The usual extension for a MIME type, without the dot ('' when unknown or generic)."""
    m = (mime or "").split(";")[0].strip().lower()
    if not m or m == "application/octet-stream":
        return ""
    if m in _MIME_EXT:
        return _MIME_EXT[m]
    guess = mimetypes.guess_extension(m, strict=False)
    return guess.lstrip(".") if guess else ""


def url_filename(url: str) -> str:
    """The last part of a URL's path, percent-decoded ('' for a bare host or a trailing slash)."""
    return unquote(urlsplit(url).path.rsplit("/", 1)[-1])


def file_name(disposition: str | None, mime: str | None, *urls: str) -> str:
    """What to call a plain file: the server's own name, else the first address that has one, else the
    type. An address ending in a script (download.php) gives its stem and the type's extension."""
    name = disposition_filename(disposition)
    if not name:
        name = next((n for n in map(url_filename, urls) if n), "")
        stem, _, ext = name.rpartition(".")
        m = (mime or "").split(";")[0].strip().lower()
        if stem and ext.lower() in SCRIPT_EXTS and not m.startswith("text/") and ext_for_mime(m):
            name = f"{stem}.{ext_for_mime(m)}"
    if "." not in name.strip("."):
        name = f"{name or 'download'}.{ext_for_mime(mime) or 'bin'}"
    return name


def is_segment(url: str, content_type: str | None = None) -> bool:
    ct = (content_type or "").split(";")[0].strip().lower()
    return (
        ext_of(url) in SEGMENT_EXTS
        or ct in ("video/mp2t", "video/iso.segment")
        or bool(SEGMENT_HINTS.search(urlsplit(url).path))
    )


def canonical(url: str) -> str:
    """Strip byte-range query params so 40 range requests for one mp4 dedupe to one URL."""
    parts = urlsplit(url)
    q = [(k, v) for k, v in parse_qsl(parts.query, keep_blank_values=True) if k.lower() not in RANGE_PARAMS]
    return urlunsplit((parts.scheme, parts.netloc, parts.path, urlencode(q), ""))


_BAD = re.compile(r'[\x00-\x1f<>:"/\\|?*]+')


def safe_filename(name: str, max_bytes: int = 180) -> str:
    name = _BAD.sub(" ", name).strip(" .")
    name = re.sub(r"\s+", " ", name) or "video"
    b = name.encode()[:max_bytes]
    return b.decode(errors="ignore").strip() or "video"


HLS_DRM = re.compile(r"#EXT-X-(SESSION-)?KEY:[^\n]*METHOD=SAMPLE-AES[^\n]*KEYFORMAT=\"(?!identity)", re.I)
HLS_FAIRPLAY = re.compile(r"KEYFORMAT=\"com\.apple\.streamingkeydelivery\"|skd://", re.I)
DASH_DRM = re.compile(r"edef8ba9-79d6-4ace-a3c8-27dcd51d21ed|9a04f079-9840-4286-ab92-e65be0885f95|<cenc:pssh", re.I)


def manifest_drm(text: str, kind: Kind) -> str | None:
    """Detect DRM in a manifest body. Plain AES-128 HLS is NOT DRM and returns None."""
    if kind == "hls":
        if HLS_FAIRPLAY.search(text):
            return "fairplay"
        if HLS_DRM.search(text):
            return "widevine/playready"
    elif kind == "dash" and DASH_DRM.search(text):
        if "edef8ba9" in text.lower():
            return "widevine"
        return "playready"
    return None
