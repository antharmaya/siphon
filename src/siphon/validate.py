"""Deterministic validation of downloaded artifacts and errors against user intent.

Catches silent failures before a job is ever marked done:
- zero-byte or truncated files
- HTML login/error pages, JSON errors, XML/DASH manifests or HLS playlists saved as media
- CMAF/DASH init-only MP4 files (ftyp + moov with no mdat payload, e.g. 786 B X init segments)
- mismatches between saved streams and user intent (audio-only, compat H.264/AAC, image posts)
- leaked obfuscated or empty error messages (e.g. "pa0")
"""

from __future__ import annotations

import json
import re
import shutil
import struct
import subprocess
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

MEDIA_EXTS = {"mp4", "m4v", "mov", "webm", "mkv", "mp3", "m4a", "aac", "opus", "ogg", "flac", "wav"}
MP4_FAMILY = {"mp4", "m4v", "m4a", "mov"}
VIDEO_EXTS = {"mp4", "m4v", "mov", "webm", "mkv"}
IMAGE_EXTS = {"jpg", "jpeg", "png", "webp", "gif", "avif"}

_OBFUSCATED_ERR = re.compile(r"^[a-zA-Z]{1,3}\d{0,2}$")
_HTML_HEAD = re.compile(rb"^\s*(?:<!doctype\s+html|<html\b|<head\b|<body\b|<script\b)", re.I)
_XML_MANIFEST = re.compile(rb"^\s*(?:<\?xml\b|<MPD\b)", re.I)
_JSON_ERROR = re.compile(rb'^\s*\{\s*"(?:error|errors|message|detail)"\s*:', re.I)


@dataclass
class ValidationResult:
    ok: bool
    reasons: list[str] = field(default_factory=list)
    detected_kind: str = "unknown"
    mp4_boxes: list[str] = field(default_factory=list)
    # Intent misses on a file that is still good media (e.g. compat asked, the site had no H.264):
    # reported, never a reason to throw the file away.
    warnings: list[str] = field(default_factory=list)


def _iter_mp4_boxes(path: Path, max_boxes: int = 64) -> list[str]:
    """Read top-level ISO-BMFF box types without loading the file into memory."""
    boxes: list[str] = []
    size = path.stat().st_size
    pos = 0
    with path.open("rb") as fh:
        while pos + 8 <= size and len(boxes) < max_boxes:
            fh.seek(pos)
            header = fh.read(8)
            if len(header) < 8:
                break
            box_size, box_type_raw = struct.unpack(">I4s", header)
            box_type = box_type_raw.decode("latin1", errors="replace")
            if box_size == 1:
                ext = fh.read(8)
                if len(ext) < 8:
                    break
                box_size = struct.unpack(">Q", ext)[0]
                if box_size < 16:
                    break
            elif box_size == 0:
                boxes.append(box_type)
                break
            elif box_size < 8:
                break
            boxes.append(box_type)
            pos += box_size
    return boxes


def inspect_media_bytes(path: Path) -> ValidationResult:
    """Inspect a saved file's header/structure to verify it is real content, not a disguised error."""
    if not path.is_file():
        return ValidationResult(ok=False, reasons=[f"missing file: {path.name}"], detected_kind="missing")
    size = path.stat().st_size
    if size == 0:
        return ValidationResult(ok=False, reasons=[f"empty file (0 bytes): {path.name}"], detected_kind="empty")

    ext = path.suffix.lower().lstrip(".")
    with path.open("rb") as fh:
        head = fh.read(512)

    if head.lstrip().startswith(b"#EXTM3U"):
        if ext in MEDIA_EXTS:
            return ValidationResult(ok=False, reasons=["HLS playlist saved with media extension"], detected_kind="hls")
        return ValidationResult(ok=True, detected_kind="hls")

    if _HTML_HEAD.match(head):
        if ext in MEDIA_EXTS or ext in IMAGE_EXTS or ext == "pdf":
            return ValidationResult(ok=False, reasons=["HTML page (login or error) saved as media"], detected_kind="html")
        return ValidationResult(ok=True, detected_kind="html")

    if _JSON_ERROR.match(head):
        if ext in MEDIA_EXTS or ext in IMAGE_EXTS or ext == "pdf":
            return ValidationResult(ok=False, reasons=["JSON error payload saved as media"], detected_kind="json")
        return ValidationResult(ok=True, detected_kind="json")

    if _XML_MANIFEST.match(head) and (b"<MPD" in head or ext in MEDIA_EXTS):
        if ext in MEDIA_EXTS:
            return ValidationResult(ok=False, reasons=["XML/DASH manifest saved with media extension"], detected_kind="dash")
        return ValidationResult(ok=True, detected_kind="dash")

    if ext in MP4_FAMILY:
        if len(head) < 12 or head[4:8] != b"ftyp":
            return ValidationResult(ok=False, reasons=[f"not a valid MP4/ISO-BMFF container: {path.name}"], detected_kind="corrupt")
        boxes = _iter_mp4_boxes(path)
        has_mdat = "mdat" in boxes
        has_moov = "moov" in boxes
        if has_moov and not has_mdat:
            return ValidationResult(
                ok=False,
                reasons=[f"CMAF/DASH init-only segment ({size} bytes, no mdat media data)"],
                detected_kind="mp4-init",
                mp4_boxes=boxes,
            )
        if not has_mdat:
            return ValidationResult(
                ok=False,
                reasons=[f"MP4 has no mdat payload ({', '.join(boxes) or 'no boxes'})"],
                detected_kind="mp4-incomplete",
                mp4_boxes=boxes,
            )
        return ValidationResult(ok=True, detected_kind="mp4", mp4_boxes=boxes)

    if ext in ("webm", "mkv"):
        if not head.startswith(b"\x1a\x45\xdf\xa3"):
            return ValidationResult(ok=False, reasons=[f"not a valid EBML/Matroska file: {path.name}"], detected_kind="corrupt")
        return ValidationResult(ok=True, detected_kind=ext)

    if ext == "png":
        if not head.startswith(b"\x89PNG\r\n\x1a\n"):
            return ValidationResult(ok=False, reasons=["invalid PNG header"], detected_kind="corrupt")
        return ValidationResult(ok=True, detected_kind="png")

    if ext in ("jpg", "jpeg"):
        if not head.startswith(b"\xff\xd8\xff"):
            return ValidationResult(ok=False, reasons=["invalid JPEG header"], detected_kind="corrupt")
        return ValidationResult(ok=True, detected_kind="jpeg")

    if ext == "gif":
        if not (head.startswith(b"GIF87a") or head.startswith(b"GIF89a")):
            return ValidationResult(ok=False, reasons=["invalid GIF header"], detected_kind="corrupt")
        return ValidationResult(ok=True, detected_kind="gif")

    if ext == "webp":
        if not (head.startswith(b"RIFF") and head[8:12] == b"WEBP"):
            return ValidationResult(ok=False, reasons=["invalid WebP header"], detected_kind="corrupt")
        return ValidationResult(ok=True, detected_kind="webp")

    if ext == "pdf":
        if b"%PDF-" not in head:  # the spec allows junk before the header; readers look in the first 1 KB
            return ValidationResult(ok=False, reasons=["invalid PDF header"], detected_kind="corrupt")
        return ValidationResult(ok=True, detected_kind="pdf")

    if ext == "mp3":
        is_id3 = head.startswith(b"ID3")
        is_sync = len(head) >= 2 and head[0] == 0xFF and (head[1] & 0xE0) == 0xE0
        if not (is_id3 or is_sync):
            return ValidationResult(ok=False, reasons=["invalid MP3 header"], detected_kind="corrupt")
        return ValidationResult(ok=True, detected_kind="mp3")

    return ValidationResult(ok=True, detected_kind=ext or "binary")


def sniff_container(path: Path) -> str | None:
    """The container a media file really is, from its first bytes; None when it can't tell.

    Returns "mp4", "m4a" (ISO-BMFF audio brands), "mkv", "webm" or "ts".
    """
    try:
        with path.open("rb") as fh:
            head = fh.read(4096)
    except OSError:
        return None
    if len(head) >= 12 and head[4:8] == b"ftyp":
        brand = head[8:12]
        return "m4a" if brand in (b"M4A ", b"M4B ") else "mp4"
    if head.startswith(b"\x1a\x45\xdf\xa3"):
        # EBML header: DocType says which Matroska flavour this is.
        return "webm" if b"webm" in head[:64] else "mkv"
    if len(head) >= 377 and head[0] == 0x47 and head[188] == 0x47 and head[376] == 0x47:
        return "ts"
    return None


# Extensions that already describe each container correctly.
_FITS = {
    # Any ISO-BMFF file may be named .m4a/.m4b (podcasts and DASH audio carry isom/dash brands).
    "mp4": {"mp4", "m4v", "mov", "m4a", "m4b"},
    "m4a": {"m4a", "m4b", "mp4"},
    "mkv": {"mkv"},
    "webm": {"webm", "mkv"},
    "ts": {"ts", "m2ts", "mts"},
}


def name_follows_bytes(path: Path) -> Path:
    """Rename a media file whose extension doesn't match its container, and return the new path.

    One rule for a class of bugs, not a per-site patch: e.g. yt-dlp writes a section clip of an HLS
    source as MP4 bytes but names it .mkv when the merged format resolved to mkv. Players and
    MediaStore go by the extension, so the name is fixed to follow the bytes. Files that aren't
    media, or whose container can't be told, are left alone.
    """
    ext = path.suffix.lower().lstrip(".")
    if ext not in MEDIA_EXTS | {"ts", "m2ts", "mts", "m4b"}:
        return path
    real = sniff_container(path)
    if real is None or ext in _FITS[real]:
        return path
    target = path.with_suffix(f".{real}")
    n = 1
    while target.exists():
        target = path.with_name(f"{path.stem} ({n}).{real}")
        n += 1
    try:
        path.rename(target)
    except OSError:
        return path
    return target


def validate_output_against_intent(
    files: list[Path],
    *,
    audio_only: bool = False,
    preset: str = "best",
    expect_images: bool = False,
    min_duration: float | None = None,
    probe_streams: dict[str, Any] | None = None,
) -> ValidationResult:
    """Validate saved output files against what the user actually requested."""
    if not files:
        return ValidationResult(ok=False, reasons=["no output files produced"])

    reasons: list[str] = []
    warnings: list[str] = []
    exts: set[str] = set()
    for path in files:
        res = inspect_media_bytes(path)
        if not res.ok:
            reasons.extend(res.reasons)
        exts.add(path.suffix.lower().lstrip("."))

    if expect_images and not (exts & IMAGE_EXTS):
        if exts & VIDEO_EXTS:
            reasons.append("expected image post, but only video file(s) were saved")
        else:
            reasons.append("expected image post, but no image files were saved")

    if probe_streams is not None:
        # Cover art embedded in audio files shows up as a still "video" stream: not video.
        streams = [s for s in probe_streams.get("streams") or [] if not _is_cover_art(s)]
        has_video = any(s.get("codec_type") == "video" for s in streams)
        has_audio = any(s.get("codec_type") == "audio" for s in streams)
        vcodecs = {str(s.get("codec_name") or "").lower() for s in streams if s.get("codec_type") == "video"}
        acodecs = {str(s.get("codec_name") or "").lower() for s in streams if s.get("codec_type") == "audio"}
        dur = float((probe_streams.get("format") or {}).get("duration") or 0.0)

        if audio_only:
            if not has_audio:
                reasons.append("audio-only requested, but output has no audio stream")
            if has_video:
                reasons.append("audio-only requested, but output still contains a video stream")

        if preset == "compat" and not audio_only:
            if "mp4" not in exts:
                warnings.append("compat preset requested, but output container is not mp4")
            if vcodecs and not (vcodecs & {"h264", "avc1"}):
                warnings.append(f"compat preset requested H.264, the site gave {sorted(vcodecs)}")
            if acodecs and not (acodecs & {"aac", "mp4a"}):
                warnings.append(f"compat preset requested AAC, the site gave {sorted(acodecs)}")

        if min_duration is not None and dur < min_duration:
            reasons.append(f"duration {dur:.2f}s is shorter than expected {min_duration:.2f}s")

    return ValidationResult(ok=not reasons, reasons=reasons, warnings=warnings)


def _is_cover_art(stream: dict[str, Any]) -> bool:
    disp = stream.get("disposition") or {}
    return stream.get("codec_type") == "video" and (
        bool(disp.get("attached_pic")) or str(stream.get("codec_name") or "").lower() in {"mjpeg", "png", "bmp", "gif", "webp"})


def validate_error_message(message: str | None) -> ValidationResult:
    """Reject empty, obfuscated (e.g. 'pa0'), or raw stack-trace error strings meant for users."""
    text = (message or "").strip()
    reasons: list[str] = []
    if not text:
        reasons.append("error message is empty")
    elif _OBFUSCATED_ERR.match(text):
        reasons.append(f"error message looks obfuscated or cryptic: {text!r}")
    elif "Traceback (most recent call last):" in text:
        reasons.append("raw Python traceback leaked as user error")
    elif re.match(r"^(?:java|javax|kotlin|android)\.[a-z0-9_.]+(?:Exception|Error)$", text, re.I):
        reasons.append(f"raw JVM exception class leaked as user error: {text!r}")
    elif len(text) < 4:
        reasons.append(f"error message too short to be actionable: {text!r}")
    return ValidationResult(ok=not reasons, reasons=reasons)


REJECTED_DIR = ".siphon-rejected"


def _ffprobe() -> str | None:
    from . import tools

    d = tools.ffmpeg_dir()
    if d and (Path(d) / "ffprobe").is_file():
        return str(Path(d) / "ffprobe")
    return shutil.which("ffprobe")


def probe_streams(path: Path, timeout: float = 30) -> dict[str, Any] | None:
    """ffprobe's streams + format for one file, or None when ffprobe is missing or fails."""
    exe = _ffprobe()
    if not exe:
        return None
    try:
        out = subprocess.run([exe, "-v", "error", "-show_entries",
                              "stream=codec_type,codec_name:stream_disposition=attached_pic:format=duration", "-of", "json", str(path)],
                             capture_output=True, text=True, timeout=timeout, check=True).stdout
        return json.loads(out)
    except (OSError, subprocess.SubprocessError, ValueError):
        return None


def check_outputs(files: list[Path], *, audio_only: bool = False, preset: str = "best",
                  expect_images: bool = False) -> ValidationResult:
    """The gate every runner calls before it calls a job done: bytes first, then intent.

    Stream checks (audio-only, compat codecs) use ffprobe on the largest audio/video file when
    ffprobe is available; without it only the byte checks run.
    """
    present = [f for f in files if f.exists()]
    media = [f for f in present if f.suffix.lower().lstrip(".") in MEDIA_EXTS]
    probe = None
    if media and (audio_only or preset == "compat"):
        probe = probe_streams(max(media, key=lambda f: f.stat().st_size))
    return validate_output_against_intent(present or files, audio_only=audio_only, preset=preset,
                                          expect_images=expect_images, probe_streams=probe)


def quarantine(files: list[Path], outdir: Path) -> list[Path]:
    """Move rejected outputs into <outdir>/.siphon-rejected/ (kept for a look, out of the way)."""
    moved: list[Path] = []
    dest_dir = outdir / REJECTED_DIR
    for f in files:
        if not f.exists():
            continue
        dest_dir.mkdir(parents=True, exist_ok=True)
        dest = dest_dir / f.name
        n = 1
        while dest.exists():
            dest = dest_dir / f"{f.stem} ({n}){f.suffix}"
            n += 1
        try:
            f.replace(dest)
            moved.append(dest)
        except OSError:
            pass
    return moved
