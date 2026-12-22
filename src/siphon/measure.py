"""Knows the versions of a video a site offers without saying what they are.

Some sites (Instagram, Threads, Facebook and many small players) hand over whole files beside a squeezed
streaming copy, but only describe the copy. yt-dlp ranks what it knows, so the better file is passed over.
Here the first bytes of each unknown file are read, which tell its size, length and codecs.

One file for the desktop and the phone: `install()` is called wherever yt-dlp is started (ytdlp.py here,
Runner.kt in the app, which ships this very file). Standard library and yt-dlp only.
"""

from __future__ import annotations

import struct
from concurrent.futures import ThreadPoolExecutor

HEAD = 256 * 1024
MOST = 6
# How much picture a bit buys, H.264 being 1.
WORTH = {"avc": 1.0, "hvc": 1.4, "hev": 1.4, "vp0": 1.3, "vp9": 1.3, "av0": 1.6}
CODEC = {"avc1": "avc1", "avc3": "avc1", "hvc1": "hvc1", "hev1": "hev1", "vp09": "vp09", "av01": "av01", "mp4a": "mp4a", "Opus": "opus", "ac-3": "ac-3", "ec-3": "ec-3"}


def _boxes(b: bytes, at: int, end: int):
    while at + 8 <= end:
        size, kind = struct.unpack_from(">I4s", b, at)
        head = 8
        if size == 1 and at + 16 <= end:
            size, head = struct.unpack_from(">Q", b, at + 8)[0], 16
        elif size == 0:
            size = end - at
        if size < head:
            return
        yield kind, at + head, at + size
        at += size


def _find(b: bytes, at: int, end: int, *path: bytes):
    for kind, s, e in _boxes(b, at, end):
        if kind == path[0]:
            if len(path) == 1:
                yield s, min(e, end)
            else:
                yield from _find(b, s, min(e, end), *path[1:])


def read_mp4(moov: bytes) -> dict:
    """What an MP4's index says: width, height, seconds, frames a second, codecs."""
    out: dict = {}
    for s, e in _find(moov, 0, len(moov), b"trak"):
        kind = next((moov[a + 8:a + 12] for a, _ in _find(moov, s, e, b"mdia", b"hdlr")), b"")
        for a, _ in _find(moov, s, e, b"mdia", b"mdhd"):
            scale, length = struct.unpack_from(">IQ", moov, a + 20) if moov[a] == 1 else struct.unpack_from(">II", moov, a + 12)
        four = next((moov[a + 12:a + 16].decode("latin1") for a, _ in _find(moov, s, e, b"mdia", b"minf", b"stbl", b"stsd")), "")
        seconds = length / scale if scale else 0
        if kind == b"vide":
            for a, z in _find(moov, s, e, b"tkhd"):
                w, h = struct.unpack_from(">II", moov, z - 8)
                turned = struct.unpack_from(">i", moov, z - 44)[0] == 0  # a phone's film, stored on its side
                out["width"], out["height"] = (h >> 16, w >> 16) if turned else (w >> 16, h >> 16)
            frames = sum(struct.unpack_from(">I", moov, a + 8 + 8 * i)[0] for a, _ in _find(moov, s, e, b"mdia", b"minf", b"stbl", b"stts") for i in range(min(struct.unpack_from(">I", moov, a + 4)[0], 20_000)))
            out["vcodec"], out["seconds"] = CODEC.get(four, four), seconds
            if frames > 1 and seconds:
                out["fps"] = round(frames / seconds, 3)
        elif kind == b"soun":
            out["acodec"] = CODEC.get(four, four)
            out.setdefault("seconds", seconds)
    return out


def _ask(ydl, f: dict, first: int, last: int) -> tuple[bytes, int | None]:
    from yt_dlp.networking import Request

    r = ydl.urlopen(Request(f["url"], headers={**(f.get("http_headers") or {}), "Range": f"bytes={first}-{last}"}))
    try:
        total = (r.headers.get("Content-Range") or "").rpartition("/")[2] or (r.headers.get("Content-Length") if r.status == 200 else None)
        return r.read(last - first + 1), int(total) if total and str(total).isdigit() else None
    finally:
        r.close()


def measure(ydl, f: dict) -> dict:
    """What the file behind a format is, or {} when it doesn't say."""
    b, size = _ask(ydl, f, 0, HEAD - 1)
    for kind, s, e in _boxes(b, 0, 1 << 62):
        if kind == b"moov":
            moov = b[s:e] if e <= len(b) else _ask(ydl, f, s, min(e, s + 8_000_000) - 1)[0]
            got = read_mp4(moov)
            break
        if e >= len(b):  # the index stands after the pictures
            if not size or e >= size:
                return {}
            tail, _ = _ask(ydl, f, e, min(size, e + 8_000_000) - 1)
            got = next((read_mp4(tail[a:z]) for a, z in _find(tail, 0, len(tail), b"moov")), {})
            break
    else:
        return {}
    if got.get("height") and size and got.get("seconds"):
        got |= {"filesize": size, "tbr": round(size * 8 / got["seconds"] / 1000, 3)}
    return got


def _unknown(f: dict) -> bool:
    return not f.get("height") and f.get("vcodec") in (None, "unknown") and f.get("acodec") in (None, "unknown") and str(f.get("url", "")).startswith("http") \
        and f.get("protocol") in (None, "http", "https") and f.get("ext") in (None, "mp4", "mov", "m4v", "unknown_video")


def fill_in(ydl, info: dict) -> None:
    """Describes the unknown formats of [info], drops repeats, and marks the one that clearly holds most."""
    formats = info.get("formats") or []
    todo = [f for f in formats if _unknown(f)][:MOST]
    if not todo or info.get("is_live") or len(formats) < 2:
        return

    def one(f: dict) -> dict:
        try:
            return measure(ydl, f)
        except Exception:  # noqa: BLE001  it stays unknown, as it was
            return {}

    with ThreadPoolExecutor(3) as pool:
        found = list(pool.map(one, todo))
    seen: set = set()
    for f, got in zip(todo, found):
        if not got.get("height"):
            continue
        key = (got.get("filesize"), got["height"], got["width"])
        if key in seen and got.get("filesize"):
            formats.remove(f)
            continue
        seen.add(key)
        f |= {k: v for k, v in got.items() if k != "seconds"}
        f.setdefault("vcodec", "none")
        if f.get("acodec") in (None, "unknown"):
            f["acodec"] = "none"
        info["duration"] = info.get("duration") or round(got["seconds"], 3)

    def holds(f: dict) -> float:
        rate = f.get("vbr") or f.get("tbr") or 0
        return rate * WORTH.get(str(f.get("vcodec"))[:3], 1.0)

    films = [f for f in formats if f.get("height") and f.get("vcodec") not in (None, "none")]
    tall = max((min(f["height"], f.get("width") or f["height"]) for f in films), default=0)
    top = [f for f in films if min(f["height"], f.get("width") or f["height"]) == tall]
    whole = [f for f in top if f in todo]
    if whole and (best := max(whole, key=holds)) and holds(best) >= 1.3 * max((holds(f) for f in top if f not in todo), default=0):
        best["quality"] = max((f.get("quality") or 0 for f in formats), default=0) + 1


def install() -> None:
    """Has every yt-dlp in this process look at unknown formats before it chooses. Safe to call twice."""
    from yt_dlp import YoutubeDL

    if getattr(YoutubeDL, "_siphon_measures", False):
        return
    choose = YoutubeDL.process_video_result

    def process_video_result(self, info_dict, download=True):
        try:
            fill_in(self, info_dict)
        except Exception:  # noqa: BLE001  never in the way of a download
            pass
        return choose(self, info_dict, download)

    YoutubeDL.process_video_result = process_video_result

    # VP9 and AV1 with AAC fit an MP4, which every phone lists and which keeps the first frame at zero. yt-dlp turns to MKV.
    import sys

    where = sys.modules["yt_dlp.YoutubeDL"]
    if ext := getattr(where, "get_compatible_ext", None):
        def fitting(*, vcodecs, acodecs, vexts, aexts, preferences=None):
            film = all(str(v or "").startswith(("vp09", "vp9", "av01", "avc", "hvc", "hev")) for v in vcodecs)
            if "mp4" in (preferences or ()) and film and all(str(a or "").startswith("mp4a") for a in acodecs):
                return "mp4"
            return ext(vcodecs=vcodecs, acodecs=acodecs, vexts=vexts, aexts=aexts, preferences=preferences)

        where.get_compatible_ext = fitting
    YoutubeDL._siphon_measures = True
