"""The same video where it is open, for one that only plays on its own site.

Strict on purpose: the whole name and the same length. A near miss is another video.
The phone's twin is `Songs.same` in android engine/sites/Songs.kt.
"""

from __future__ import annotations

import re
from typing import Any


def _plain(s: str) -> list[str]:
    return re.sub(r"[^\w]+", " ", s.lower()).split()


def is_same(title: str, seconds: float, other: str, length: float) -> bool:
    words = _plain(title)
    return len(words) >= 2 and set(words) <= set(_plain(other)) and abs(seconds - length) <= max(2.0, seconds * 0.01)


def find(title: str | None, seconds: float | None) -> dict[str, Any] | None:
    """{url, title, channel, duration} of the likeliest copy, or None."""
    if not title or not seconds:
        return None
    import yt_dlp

    try:
        with yt_dlp.YoutubeDL({"quiet": True, "no_warnings": True, "extract_flat": True}) as y:
            got = y.extract_info(f"ytsearch10:{title}", download=False)
    except Exception:  # noqa: BLE001  no answer is an answer
        return None
    same = [e for e in (got or {}).get("entries") or [] if e.get("url") and e.get("duration") and is_same(title, seconds, e.get("title") or "", e["duration"])]
    return min(same, key=lambda e: (not e.get("channel_is_verified"), abs(e["duration"] - seconds)), default=None)
