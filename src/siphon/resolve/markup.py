"""Reads the few HTML tags siphon cares about from a page nobody vouches for.

Not a parser: a scanner that walks the text once, so no page, however broken or hostile, can make it slow.
Unlike a pattern per tag it gets quoted `>`, single quotes, unquoted values and comments right.
"""

from __future__ import annotations

import html
import re
from collections.abc import Iterator
from dataclasses import dataclass, field

MAX_TAGS = 50_000
_NAME = re.compile(r"[a-zA-Z][\w:-]*")
# What's inside these is text, not tags.
_RAW = {n: re.compile(f"</{n}", re.I) for n in ("script", "style", "title", "textarea")}


@dataclass
class Tag:
    name: str
    attrs: dict[str, str] = field(default_factory=dict)
    text: str = ""  # only for script and title


def tags(page: str, *wanted: str) -> Iterator[Tag]:
    """The opening tags named in `wanted`, in page order, attribute names in lower case, values unescaped."""
    at = seen = 0
    while seen < MAX_TAGS:
        at = page.find("<", at)
        if at < 0:
            return
        if page.startswith("<!--", at):
            end = page.find("-->", at + 4)
            if end < 0:
                return
            at = end + 3
            continue
        m = _NAME.match(page, at + 1)
        if not m:
            at += 1
            continue
        seen += 1
        name = m.group().lower()
        attrs, at = _attrs(page, m.end())
        text = ""
        if name in _RAW:
            close = _RAW[name].search(page, at)
            end = close.start() if close else len(page)
            text, at = page[at:end], end
        if name in wanted:
            yield Tag(name, attrs, text)


def _attrs(page: str, at: int) -> tuple[dict[str, str], int]:
    out: dict[str, str] = {}
    n = len(page)
    while at < n:
        c = page[at]
        if c == ">":
            return out, at + 1
        if c.isspace() or c in "/=\"'":
            at += 1
            continue
        start = at
        while at < n and not page[at].isspace() and page[at] not in "=>/":
            at += 1
        key = page[start:at].lower()
        while at < n and page[at].isspace():
            at += 1
        value = ""
        if at < n and page[at] == "=":
            at += 1
            while at < n and page[at].isspace():
                at += 1
            if at < n and page[at] in "\"'":
                end = page.find(page[at], at + 1)
                end = n if end < 0 else end
                value, at = page[at + 1:end], end + 1
            else:
                start = at
                while at < n and not page[at].isspace() and page[at] != ">":
                    at += 1
                value = page[start:at]
        if key and key not in out:
            out[key] = html.unescape(value).strip()
    return out, n


_BREAK = re.compile(r"<(?:br|/p|/div|/li|/h[1-6])\b[^<>]*>", re.I)
_TAG = re.compile(r"<[^<>]*>")


def words(fragment: str | None, most: int = 90) -> str | None:
    """The first line of a post's text that says something, without markup or links, cut to fit a title."""
    text = html.unescape(_TAG.sub("", _BREAK.sub("\n", (fragment or "")[:20_000])))
    for line in text.splitlines():
        line = " ".join(w for w in line.split() if not w.startswith(("http://", "https://")))
        if len(line) > 1:
            return line if len(line) <= most else line[: most - 2].rstrip() + "…"
    return None
