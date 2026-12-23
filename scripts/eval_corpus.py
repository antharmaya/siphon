#!/usr/bin/env python3
"""Base test set: run siphon against real public links and report what works, per kind of site.

Each link is downloaded for real (short clips only), every saved file is checked by its bytes
and, for media, by ffprobe, and each link ends as `pass` or a named reason. The point is to see
which delivery pattern fails, not which single site: one fix per pattern (see vision §9).

    python scripts/eval_corpus.py                       # the public list in eval/
    python scripts/eval_corpus.py --corpus my.toml      # add your own private list (keep it out of git)
    python scripts/eval_corpus.py --kind streaming --keep ./eval-out

The public list holds only free-licence or public-domain files on hosts that allow downloading
them, plus streams published for player testing. Links you can't share go in a private file.

A corpus file is TOML:

    [[link]]
    kind = "documents"           # one of KINDS below
    url = "https://…"
    expect = "pdf"               # video | audio | image | pdf | any
    section = "0-15"             # optional: clip this span (seconds) instead of the whole thing
    live = 15                    # optional: live stream, record this many seconds
    audio = true                 # optional: ask for audio only (-x)
    licence = "CC BY 4.0"
    note = "why this link is here"
"""

from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import threading
import time
import tomllib
from concurrent.futures import ThreadPoolExecutor
from dataclasses import asdict, dataclass, field
from pathlib import Path

from siphon.validate import MEDIA_EXTS, validate_output_against_intent

ROOT = Path(__file__).resolve().parent.parent
PUBLIC_CORPUS = ROOT / "eval" / "public-corpus.toml"

# The ten delivery patterns from the vision doc, in its order.
KINDS = {
    "video-platforms": "Big video platforms",
    "streaming": "Pro hosts, embeds and streaming masters",
    "social": "Social and mixed posts",
    "live": "Livestreams",
    "audio": "Audio, podcasts and music",
    "images": "Images and galleries",
    "ad-heavy": "Ad-heavy and tube players",
    "documents": "Documents and open data",
    "file-hosts": "File hosts and transfer links",
    "page-assets": "Media inside ordinary pages",
}
EXPECTS = {"video", "audio", "image", "pdf", "any"}
OUTCOMES = ("pass", "invalid_output", "drm_protected", "auth_required", "geofenced", "isp_blocked",
            "not_found", "too_big", "timeout", "extractor_broken")

# Files worth asking ffprobe about: siphon's media types plus a few older containers.
PROBE_EXTS = MEDIA_EXTS | {"ogv", "oga", "ts", "flv", "avi", "mpg"}


@dataclass
class Link:
    kind: str
    url: str
    expect: str = "any"
    section: str | None = None
    live: float | None = None
    audio: bool = False
    licence: str = ""
    note: str = ""
    source: str = ""


@dataclass
class Result:
    kind: str
    url: str
    outcome: str
    detail: str = ""
    seconds: float = 0.0
    files: list[dict] = field(default_factory=list)
    resolver: str = ""


def load_corpus(path: Path) -> list[Link]:
    data = tomllib.loads(path.read_text(encoding="utf-8"))
    links = []
    for i, raw in enumerate(data.get("link", []), 1):
        where = f"{path.name} link {i}"
        unknown = set(raw) - {f for f in Link.__dataclass_fields__ if f != "source"}
        if unknown:
            raise ValueError(f"{where}: unknown field(s) {sorted(unknown)}")
        link = Link(**raw, source=path.name)
        if link.kind not in KINDS:
            raise ValueError(f"{where}: kind {link.kind!r} is not one of {sorted(KINDS)}")
        if link.expect not in EXPECTS:
            raise ValueError(f"{where}: expect {link.expect!r} is not one of {sorted(EXPECTS)}")
        if not link.url.startswith(("https://", "http://")):
            raise ValueError(f"{where}: url must start with https:// or http://")
        links.append(link)
    return links


def siphon_argv(link: Link, outdir: Path) -> list[str]:
    argv = [sys.executable, "-m", "siphon", link.url, "-o", str(outdir), "--progress-json", "--no-log",
            "--no-playlist", "-q"]
    if link.section:
        argv += ["--section", link.section]
    if link.live:
        argv += ["--live-duration", str(link.live)]
    if link.audio:
        argv.append("-x")
    return argv


_PATTERNS = [
    ("drm_protected", re.compile(r"\bDRM\b|widevine|playready|fairplay", re.I)),
    ("geofenced", re.compile(r"not available in your (country|region)|geo.?(restrict|block)", re.I)),
    ("auth_required", re.compile(r"sign in|log ?in|login required|private video|members.only|"
                                 r"cookies|authenticat|\b401\b|age.?(restrict|gate|verif)", re.I)),
    ("not_found", re.compile(r"\b404\b|\b410\b|not found|does not exist|has been removed|"
                             r"no longer available|video unavailable", re.I)),
]


def classify_error(message: str, blocked: str | None = None) -> str:
    """Name why a link failed, from siphon's own error text."""
    if blocked:
        return "isp_blocked"
    for outcome, pattern in _PATTERNS:
        if pattern.search(message):
            return outcome
    return "extractor_broken"


def check_files(files: list[Path], link: Link) -> list[str]:
    """Independent check of what was saved: bytes for every file (inside
    validate_output_against_intent), ffprobe for media, and whether the kind of file matches
    what the link should give."""
    if not files:
        return ["no files saved"]
    reasons = []
    exts = {f.suffix.lower().lstrip(".") for f in files}
    media = [f for f in files if f.suffix.lower().lstrip(".") in PROBE_EXTS]
    probe = _ffprobe(max(media, key=lambda f: f.stat().st_size)) if media else None
    res = validate_output_against_intent(files, audio_only=link.audio, expect_images=link.expect == "image",
                                         min_duration=1.0 if link.expect in ("video", "audio") else None,
                                         probe_streams=probe)
    reasons += res.reasons
    streams = (probe or {}).get("streams") or []
    has_video = any(s.get("codec_type") == "video" and not (s.get("disposition") or {}).get("attached_pic")
                    for s in streams)
    has_audio = any(s.get("codec_type") == "audio" for s in streams)
    if link.expect == "video" and not link.audio and not has_video:
        reasons.append("expected a video, but no video stream was saved")
    if link.expect == "audio" and not has_audio:
        reasons.append("expected audio, but no audio stream was saved")
    if link.expect == "pdf":
        if "pdf" not in exts:
            reasons.append("expected a PDF, none was saved")
        elif not any(f.read_bytes()[:5] == b"%PDF-" for f in files if f.suffix.lower() == ".pdf"):
            reasons.append("saved .pdf doesn't start like a PDF")
    return sorted(set(reasons))


def _ffprobe(path: Path) -> dict | None:
    if not shutil.which("ffprobe"):
        return None
    try:
        out = subprocess.run(["ffprobe", "-v", "error", "-show_entries",
                              "stream=codec_type,codec_name:stream_disposition=attached_pic:format=duration",
                              "-of", "json", str(path)], capture_output=True, text=True, timeout=60, check=False)
        return json.loads(out.stdout) if out.returncode == 0 else {"streams": [], "format": {}}
    except (OSError, subprocess.SubprocessError, ValueError):
        return None


def _dir_bytes(d: Path) -> int:
    total = 0
    for p in d.rglob("*"):
        try:
            if p.is_file():
                total += p.stat().st_size
        except OSError:
            pass
    return total


def run_link(link: Link, workdir: Path, *, timeout: float, max_mb: float) -> Result:
    outdir = Path(tempfile.mkdtemp(prefix="link-", dir=workdir))
    start = time.monotonic()
    proc = subprocess.Popen(siphon_argv(link, outdir), stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                            text=True, encoding="utf-8", errors="replace",
                            start_new_session=os.name == "posix")
    stopped: list[str] = []

    def watchdog():
        while proc.poll() is None:
            if time.monotonic() - start > timeout:
                stopped.append("timeout")
            elif _dir_bytes(outdir) > max_mb * 1024 * 1024:
                stopped.append("too_big")
            if stopped:
                _kill_tree(proc)
                return
            time.sleep(1)

    threading.Thread(target=watchdog, daemon=True).start()
    stdout, stderr = proc.communicate()
    secs = round(time.monotonic() - start, 1)

    events = []
    for line in stdout.splitlines():
        try:
            events.append(json.loads(line))
        except ValueError:
            continue
    return judge(link, events, stderr, outdir, secs, stopped[0] if stopped else None,
                 timeout=timeout, max_mb=max_mb)


def _kill_tree(proc: subprocess.Popen) -> None:
    """Stop siphon and whatever it started (ffmpeg, the browser), not just the Python process."""
    try:
        if os.name == "posix":
            os.killpg(proc.pid, signal.SIGKILL)
        else:
            proc.kill()
    except OSError:
        pass


def judge(link: Link, events: list[dict], stderr: str, outdir: Path, secs: float, stopped: str | None,
          *, timeout: float = 0, max_mb: float = 0) -> Result:
    """Turn one run's events and saved files into an outcome."""
    resolved = next((e for e in events if e.get("event") == "resolved"), {})
    chosen = resolved.get("chosen") or {}
    resolver = "/".join(x for x in (chosen.get("source"), chosen.get("kind")) if x)
    base = Result(link.kind, link.url, "", seconds=secs, resolver=resolver)

    if stopped == "timeout":
        base.outcome, base.detail = "timeout", f"still running after {timeout:.0f}s"
        return base
    if stopped == "too_big":
        base.outcome, base.detail = "too_big", f"passed the {max_mb:.0f} MB cap; give it a section"
        return base

    errors = [e for e in events if e.get("event") == "error"]
    done = next((e for e in reversed(events) if e.get("event") == "done"), None)
    saved = [Path(e["file"]) for e in events if e.get("event") == "saved" and e.get("file")]
    saved = [f for f in saved if f.is_file()]
    base.files = [{"name": f.name, "bytes": f.stat().st_size} for f in saved]

    if errors or not (done and done.get("ok")):
        msg = "; ".join(str(e.get("message", "")) for e in errors) or _last_line(stderr) or "siphon failed"
        blocked = next((e.get("blocked") for e in errors if e.get("blocked")), None)
        base.outcome, base.detail = classify_error(msg, blocked), msg[:300]
        return base

    reasons = check_files(saved, link)
    if reasons:
        base.outcome, base.detail = "invalid_output", "; ".join(reasons)[:300]
    else:
        base.outcome = "pass"
    return base


def _last_line(text: str) -> str:
    lines = [ln.strip() for ln in text.splitlines() if ln.strip()]
    return lines[-1][:300] if lines else ""


def summarize(results: list[Result], kinds_only: bool = False) -> str:
    rows = []
    for kind, label in KINDS.items():
        mine = [r for r in results if r.kind == kind]
        if not mine:
            rows.append(f"{label:<42} no links")
            continue
        passed = sum(r.outcome == "pass" for r in mine)
        fails = {}
        for r in mine:
            if r.outcome != "pass":
                fails[r.outcome] = fails.get(r.outcome, 0) + 1
        why = ", ".join(f"{n} {o}" for o, n in sorted(fails.items(), key=lambda x: -x[1]))
        rows.append(f"{label:<42} {passed}/{len(mine)} pass" + (f"  ({why})" if why else ""))
    total = len(results)
    passed = sum(r.outcome == "pass" for r in results)
    lines = rows + ["", f"Total: {passed}/{total} pass"]
    failed = [r for r in results if r.outcome != "pass"]
    if failed and not kinds_only:
        lines += ["", "Failures:"]
        lines += [f"- [{r.kind}] {r.outcome}: {r.url}\n    {r.detail}" for r in failed]
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    p.add_argument("--corpus", action="append", type=Path, default=[],
                   help="extra corpus file (repeatable); SIPHON_CORPUS works too")
    p.add_argument("--no-public", action="store_true", help="skip the public list in eval/")
    p.add_argument("--kind", action="append", choices=sorted(KINDS), help="only these kinds (repeatable)")
    p.add_argument("--kinds-only", action="store_true", help="say what works by kind of link, without any address")
    p.add_argument("--jobs", type=int, default=2, help="links at a time (default 2, be polite)")
    p.add_argument("--timeout", type=float, default=240, help="seconds per link (default 240)")
    p.add_argument("--max-mb", type=float, default=200, help="stop a link that saves more than this (default 200)")
    p.add_argument("--keep", type=Path, help="keep downloads here instead of deleting them")
    p.add_argument("--report", type=Path, help="write the full JSON report here")
    p.add_argument("--list", action="store_true", help="print the links and exit")
    args = p.parse_args(argv)

    files = ([] if args.no_public else [PUBLIC_CORPUS]) + args.corpus
    if os.environ.get("SIPHON_CORPUS"):
        files.append(Path(os.environ["SIPHON_CORPUS"]).expanduser())
    links = [link for f in files for link in load_corpus(f)]
    if args.kind:
        links = [link for link in links if link.kind in args.kind]
    if not links:
        print("No links to run.", file=sys.stderr)
        return 2
    if args.list:
        for link in links:
            print(f"{link.kind:<16} {link.expect:<6} {link.url}")
        return 0

    work = args.keep or Path(tempfile.mkdtemp(prefix="siphon-eval-"))
    work.mkdir(parents=True, exist_ok=True)
    print(f"Running {len(links)} links, {args.jobs} at a time…", file=sys.stderr)

    def one(link: Link) -> Result:
        r = run_link(link, work, timeout=args.timeout, max_mb=args.max_mb)
        print(f"  {r.outcome:<16} {r.seconds:>6.1f}s  {link.url}", file=sys.stderr)
        return r

    try:
        with ThreadPoolExecutor(max_workers=max(1, args.jobs)) as pool:
            results = list(pool.map(one, links))
    finally:
        if not args.keep:
            shutil.rmtree(work, ignore_errors=True)

    print(summarize(results, args.kinds_only))
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(json.dumps({
            "when": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
            "results": [asdict(r) for r in results],
        }, indent=2) + "\n", encoding="utf-8")
    return 0 if all(r.outcome == "pass" for r in results) else 1


if __name__ == "__main__":
    sys.exit(main())
