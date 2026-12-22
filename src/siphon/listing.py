"""What's in a link, before downloading: one video, or a collection and its entries.

The engine half of link intake's pick step. The phone's `model/LinkLook.kt` follows the same
rules, except that it numbers the entries it shows 1..n (it queues addresses, not `--items`).
yt-dlp's flat extraction lists a playlist, channel or album without opening each video.
"""

from __future__ import annotations

import html
import re
from typing import Any

import yt_dlp

from .ytdlp import YtdlpEngine

MAX_ENTRIES = 1000
# yt-dlp's --playlist-items grammar, limited to positive numbers: 1,3,5-7 or 2:10 or 5- (to the end).
ITEMS_RE = re.compile(r"\d+(?:[-:]\d*)?(?:,\d+(?:[-:]\d*)?)*")


def parse(info: dict[str, Any], cap: int = MAX_ENTRIES) -> dict[str, Any]:
    """yt-dlp's flat info as {kind, title, site, ...}.

    `index` is the entry's place in yt-dlp's own list, so it is always a valid `--items` number;
    entries with no web address or a repeated one are left out and leave a gap. A channel whose
    entries are its tabs is flattened one level, and then has no `--items` numbers (index None).
    """
    site = info.get("extractor_key") or info.get("ie_key")
    title = _text(info.get("title"))
    if info.get("_type") not in ("playlist", "multi_video"):
        return {"kind": "single", "title": title, "site": site, "url": info.get("webpage_url"),
                "duration": info.get("duration")}
    flat: list[tuple[int | None, dict[str, Any]]] = []
    for n, e in enumerate(info.get("entries") or [], 1):
        if not e:
            continue
        if e.get("entries") is not None:
            flat += [(None, x) for x in e["entries"] if x]
        else:
            flat.append((n, e))
    entries: list[dict[str, Any]] = []
    seen: set[str] = set()
    page = info.get("webpage_url")
    for n, e in flat:
        # Several videos on one ordinary page all carry that page as their webpage_url, so it can't tell
        # them apart. Their own media address does, and it needs the page as Referer.
        shared = page is not None and e.get("webpage_url") == page
        own = (e.get("url"), e.get("manifest_url")) if shared else (e.get("webpage_url"), e.get("url"), e.get("original_url"))
        url = next((u for u in own if isinstance(u, str) and u.startswith(("http://", "https://"))), None)
        if url is None or url in seen:
            continue
        seen.add(url)
        entries.append({"index": n, "url": url, "title": _text(e.get("title")), "duration": e.get("duration"),
                        **({"referer": page} if shared else {})})
    # With a cap yt-dlp often gives no total: a full page means there may be more.
    total = info.get("playlist_count")
    truncated = total > len(flat) if isinstance(total, int) else len(flat) >= cap
    return {"kind": "collection", "title": title, "site": site, "entries": entries[:cap], "truncated": truncated}


def look(url: str, ydl: YtdlpEngine, cap: int = MAX_ENTRIES) -> dict[str, Any]:
    """List `url` without downloading. Raises yt_dlp.utils.DownloadError when yt-dlp can't read it."""
    params = ydl.params(extract_flat="in_playlist", playlistend=cap, quiet=True, no_warnings=True, noprogress=True)
    with yt_dlp.YoutubeDL(params) as y:
        info = y.sanitize_info(y.extract_info(url, download=False))
    return {"asked": url, **parse(info or {}, cap)}


def _text(s: Any) -> str | None:
    """Some sites' titles arrive still HTML-escaped in flat listings ("Arc&#039;teryx")."""
    return html.unescape(s) if isinstance(s, str) and s.strip() else None
