"""Share links and short links stand for another address. The rest of siphon works on the real one."""

from __future__ import annotations

import re
from urllib.parse import urlsplit

import httpx

from .. import netcheck

SHORT = re.compile(r"^(www\.)?(instagram\.com/share/|threads\.(net|com)/share/|facebook\.com/share/|fb\.watch/|fb\.me/|reddit\.com/r/[^/]+/s/|redd\.it/|"
                   r"v[mt]\.tiktok\.com/|tiktok\.com/t/|t\.co/|bit\.ly/|tinyurl\.com/|goo\.gl/|pin\.it/|lnkd\.in/|is\.gd/|buff\.ly/|spotify\.link/|on\.soundcloud\.com/)", re.I)
_DOOR = re.compile(r"/(accounts/)?(log-?in|sign-?in|checkpoint|captcha)([/?]|$)", re.I)
_TRACK = re.compile(r"(?<=[?&])(utm_\w+|gwpx|bqrl|igsh|igshid|fbclid|mibextid|share_id|rdt|_t|_r)=[^&#]*&?")


def real(url: str, proxy: str | None = None, timeout: float = 10) -> str:
    """Where a share link leads, or [url] itself. Asked under siphon's own name: to a browser some sites only answer with a program."""
    p = urlsplit(url)
    if not SHORT.match(f"{p.hostname or ''}{p.path}"):
        return url
    try:
        with httpx.Client(follow_redirects=True, timeout=timeout, proxy=proxy, event_hooks={"request": [netcheck.hop_guard(url)]}) as c:
            with c.stream("GET", url, headers={"User-Agent": "Siphon (+https://github.com/antharmaya/siphon)"}) as r:
                there = str(r.url)
    except Exception:  # noqa: BLE001  the link is tried as it is
        return url
    if _DOOR.search(urlsplit(there).path):
        return url
    return _TRACK.sub("", there).rstrip("?&")
