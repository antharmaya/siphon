"""Cheapest resolver: is the URL itself already a file, a media file or a manifest?

One request, no browser, no extractor. Runs first because it costs ~100ms and
short-circuits every paste of a raw .mp4/.m3u8 link, and of any plain file: a PDF, an
archive, an app, an image. The rule is the one a browser uses: an HTML page is a page
(left to the extractors and the browser); anything else, or a response that says
`Content-Disposition: attachment`, is the file itself. Two exceptions, told by the first bytes because
servers mislabel them: a stream manifest is a stream, and a feed is left to yt-dlp, which lists it.
"""

from __future__ import annotations

import re

import httpx

from .. import netcheck
from ..media import classify, file_name, is_attachment, is_page, stream_or_listing
from ..models import Candidate

UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"


def probe(url: str, headers: dict[str, str] | None = None, proxy: str | None = None, timeout: float = 15,
          page: str | None = None) -> Candidate | None:
    """The file or manifest at `url`, or None. Raises LocalNetworkRefused when a redirect leads to a more
    local network than `page` (the link someone asked for; `url` itself when nothing named it)."""
    hdrs = {"User-Agent": UA, "Range": "bytes=0-1023", **(headers or {})}
    try:
        with httpx.Client(follow_redirects=True, timeout=timeout, proxy=proxy,
                          event_hooks={"request": [netcheck.hop_guard(page or url)]}) as c:
            with c.stream("GET", url, headers=hdrs) as r:
                if r.status_code >= 400:
                    return None
                ct = r.headers.get("content-type", "")
                disposition = r.headers.get("content-disposition")
                head = b""
                for chunk in r.iter_bytes(1024):
                    head += chunk
                    if len(head) >= 1024:
                        break
                size = None
                m = re.search(r"/(\d+)$", r.headers.get("content-range", ""))
                if m:
                    size = int(m.group(1))
                elif r.status_code == 200 and r.headers.get("content-length", "").isdigit():
                    size = int(r.headers["content-length"])
                kind = classify(str(r.url), ct)
                if kind is None and not is_attachment(disposition) and (what := stream_or_listing(head)):
                    if what == "listing":
                        return None
                    kind = what
                if kind is None or (kind == "file" and is_attachment(disposition)):
                    return _plain_file(url, str(r.url), ct, disposition, head, size, headers)
                if kind == "file" and head.lstrip()[:1] == b"<":
                    return None  # an HTML error page with a .mp4 name
                is_master = kind == "hls" and b"#EXT-X-STREAM-INF" in head
                return Candidate(url=str(r.url), kind=kind, source="direct", page_url=url,
                                 mime=ct.split(";")[0] or None, size=size, is_master=is_master,
                                 headers={k: v for k, v in (headers or {}).items()}, score=100.0)
    except (httpx.HTTPError, ImportError, ValueError):
        return None


def _plain_file(asked: str, final: str, ct: str, disposition: str | None, head: bytes, size: int | None,
                headers: dict[str, str] | None) -> Candidate | None:
    """Any response that isn't a page is the file. None for a page or an empty body."""
    if not head or (is_page(ct, head) and not is_attachment(disposition)):
        return None
    mime = ct.split(";")[0].strip().lower() or None
    name = file_name(disposition, mime, final, asked)
    # Keep the address that was asked for: a redirect's target is often signed and short-lived
    # (release assets, cloud storage), and every ranged request re-follows the redirect.
    return Candidate(url=asked, kind="file", source="direct", page_url=asked, mime=mime, size=size,
                     filename=name, title=name, headers=dict(headers or {}), note=f"file {name}",
                     score=100.0)

