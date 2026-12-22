"""Smart defaults for a link: start at once, or show what's there and ask first.

One obvious file or video starts; a playlist, a gallery or anything unclear asks. Each kind can be
changed, and "always ask" overrides them all. The phone's `model/Intake.kt` follows the same rule, and
both are tested against tests/shared/link_rules.json.

Only a person can be asked, so this applies in two places: the command on a terminal, and a job sent
with `"hold": "auto"` (docs/api-v1.md). Scripts, the queue and plain API jobs run as they always did.

    siphon intake                       show the rules
    siphon intake playlist start        always take whole playlists (or: ask)
    siphon intake always-ask on         ask about every link (or: off)
"""

from __future__ import annotations

from dataclasses import asdict, dataclass
from typing import Any, Literal

from .models import Candidate

Action = Literal["start", "ask"]
DEFAULTS: dict[str, Action] = {"file": "start", "video": "start", "playlist": "ask", "gallery": "ask", "other": "ask"}
KINDS = tuple(DEFAULTS)


@dataclass(frozen=True)
class Link:
    kind: str
    live: bool = False       # records until it ends: never something to start unasked
    truncated: bool = False  # the site has more than was counted, so "all of it" has no known size

    def to_json(self) -> dict[str, Any]:
        return asdict(self)


def decide(link: Link, rules: dict[str, Any] | None = None) -> Action:
    rules = rules or {}
    if link.live or link.truncated or rules.get("always_ask"):
        return "ask"
    return (rules.get("kinds") or {}).get(link.kind) or DEFAULTS.get(link.kind, "ask")


def of(candidates: list[Candidate]) -> Link:
    """What the resolvers' answer amounts to."""
    usable = [c for c in candidates if not c.drm]
    if not usable:
        return Link("other")
    best = max(usable, key=lambda c: c.score)
    info = best.info or {}
    if best.kind == "gallery":
        count, videos = info.get("count", 0), info.get("videos", 0)
        if count > 1 or info.get("unbounded"):
            return Link("gallery", truncated=bool(info.get("unbounded")))
        return Link("video" if videos else "file")
    if best.kind == "site":
        if info.get("_type") in ("playlist", "multi_video"):
            return Link("playlist")
        return Link("video", live=bool(info.get("is_live")) or info.get("live_status") == "is_live")
    if best.source in ("sniff", "dom"):
        # Renditions of one stream are one video; separate files on a page are a choice.
        has_master = any(c.is_master for c in usable)
        streams = [c for c in usable if c.score >= 20 and not (c.kind == "hls" and has_master and not c.is_master)]
        return Link("video" if len(streams) <= 1 else "other")
    return Link("file" if best.kind == "file" else "video")


def merged(stored: dict[str, Any] | None, changes: dict[str, Any] | None = None) -> dict[str, Any]:
    """The full rules: the defaults, then what is stored, then a change."""
    out: dict[str, Any] = {"always_ask": False, "kinds": dict(DEFAULTS)}
    for part in (stored or {}, changes or {}):
        out["always_ask"] = part.get("always_ask", out["always_ask"])
        out["kinds"].update({k: v for k, v in (part.get("kinds") or {}).items() if k in DEFAULTS})
    return out


def check(changes: Any) -> dict[str, Any]:
    """Validate a change from a client. Raises ValueError with what to send instead."""
    if not isinstance(changes, dict) or set(changes) - {"always_ask", "kinds"}:
        raise ValueError("intake takes always_ask and kinds")
    if "always_ask" in changes and not isinstance(changes["always_ask"], bool):
        raise ValueError("intake.always_ask must be true or false")
    kinds = changes.get("kinds", {})
    if not isinstance(kinds, dict) or set(kinds) - set(KINDS) or not all(v in ("start", "ask") for v in kinds.values()):
        raise ValueError(f"intake.kinds maps {', '.join(KINDS)} to start or ask")
    return changes


def load() -> dict[str, Any]:
    from . import queue

    return merged(queue.db().settings().get("intake"))


def save(changes: dict[str, Any]) -> dict[str, Any]:
    from . import queue

    rules = merged(queue.db().settings().get("intake"), check(changes))
    queue.db().set_settings(intake=rules)
    return rules


def main(argv: list[str]) -> int:
    from rich.console import Console

    err = Console(stderr=True, highlight=False)
    if argv:
        what, value = argv[0], argv[1] if len(argv) == 2 else ""
        if what == "always-ask" and value in ("on", "off"):
            save({"always_ask": value == "on"})
        elif what in KINDS and value in ("start", "ask"):
            save({"kinds": {what: value}})
        else:
            err.print(f"usage: siphon intake {'|'.join(KINDS)} start|ask, or: siphon intake always-ask on|off", markup=False)
            return 2
    rules = load()
    for kind in KINDS:
        print(f"{kind:<9} {'ask' if rules['always_ask'] else rules['kinds'][kind]}")
    print(f"always-ask {'on' if rules['always_ask'] else 'off'}")
    return 0
