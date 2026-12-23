"""Run download jobs in the background and report live progress: the engine behind `siphon serve`.

Jobs live in the same database as `siphon queue`, so both see the same list. Each job runs as
its own `siphon --progress-json` subprocess (a stuck job can't touch the others) with a log file
under $SIPHON_STATE/logs/. Remote callers describe *intent* — URL, preset, destination — and
`build_args` turns that into flags from a fixed allowlist; they never pass raw CLI arguments,
which could point `-o` anywhere or read local files with `--cookies`/`-a`.
"""

from __future__ import annotations

import ipaddress
import json
import re
import socket
import subprocess
import threading
import time
from pathlib import Path
from typing import Callable
from urllib.parse import urlsplit

from . import paths, queue

PRESETS = ("best", "compat", "small", "archive")
SPONSOR_CATS = {"sponsor", "intro", "outro", "selfpromo", "preview", "filler", "interaction", "music_offtopic"}
FORMAT_RE = re.compile(r"[A-Za-z0-9_\[\]<>=!*+/,.:?|^$~-]{1,200}")
SECTION_RE = re.compile(r"[0-9:.]*-[0-9:.]*")
LOGS = paths.STATE / "logs"


class BadRequest(ValueError):
    pass


class Conflict(ValueError):
    """The request is fine but the job's state doesn't allow it (e.g. pausing a finished job)."""


def validate_url(url: str, allow_loopback: bool = False) -> str:
    """http(s) only, and not this machine or its link-local neighbours (cloud metadata lives at
    169.254.169.254). A LAN NAS is fine. `allow_loopback` exists for tests and local dev."""
    url = (url or "").strip()
    parts = urlsplit(url)
    if parts.scheme not in ("http", "https") or not parts.hostname:
        raise BadRequest("only http(s) links can be downloaded")
    if allow_loopback:
        return url
    try:
        infos = socket.getaddrinfo(parts.hostname, parts.port or (443 if parts.scheme == "https" else 80))
    except (socket.gaierror, UnicodeError):
        return url  # can't resolve here; siphon's own block diagnosis will explain it
    for info in infos:
        ip = ipaddress.ip_address(info[4][0].split("%")[0])
        if ip.is_loopback or ip.is_link_local or ip.is_multicast or ip.is_unspecified:
            raise BadRequest(f"{parts.hostname} points at this machine or its local link ({ip}); refused")
    return url


def build_args(intent: dict) -> list[str]:
    """Intent → CLI flags, from a fixed allowlist. Anything unrecognised is an error, not ignored."""
    known = {"url", "preset", "audio", "format", "section", "sponsorblock", "playlist", "dest", "video", "hold"}
    if extra := set(intent) - known:
        raise BadRequest(f"unknown option(s): {', '.join(sorted(extra))}")
    args: list[str] = []
    preset = intent.get("preset") or "best"
    if preset not in PRESETS:
        raise BadRequest(f"preset must be one of {', '.join(PRESETS)}")
    if preset != "best":
        args += ["-P", preset]
    if intent.get("audio"):
        args.append("-x")
    if intent.get("video") is True:
        args.append("--no-gallery")  # the user picked a video: skip the image-post check
    fmt = intent.get("format")
    if isinstance(fmt, str) and fmt.startswith("from:"):  # a place the person picked for a song
        where = fmt.removeprefix("from:")
        args += ["--from", where if where == "best" else validate_url(where)]
    elif fmt:
        if not isinstance(fmt, str) or fmt.startswith("-") or not FORMAT_RE.fullmatch(fmt):
            raise BadRequest("format must be a yt-dlp format selector, e.g. bv*[height<=1080]+ba/b")
        args += ["-f", fmt]
    if sec := intent.get("section"):
        if not isinstance(sec, str) or not SECTION_RE.fullmatch(sec):
            raise BadRequest("section must look like 1:30-2:45")
        args += ["--section", sec]
    if sb := intent.get("sponsorblock"):
        cats = ["sponsor"] if sb is True else sb
        if not isinstance(cats, list) or not cats or not set(cats) <= SPONSOR_CATS:
            raise BadRequest(f"sponsorblock categories: {', '.join(sorted(SPONSOR_CATS))}")
        args += ["--sponsorblock", ",".join(cats)]
    if intent.get("playlist") is False:
        args.append("--no-playlist")
    return args


def parse_dest(dest: str | None) -> str:
    dest = dest or "box"
    if dest in ("box", "device", "cloud") or (dest.startswith("cloud:") and re.fullmatch(r"cloud:[\w.-]+(:[\w./ -]*)?", dest)):
        if dest.startswith("cloud"):
            from .cloud import CloudError, split_target
            try:
                split_target(dest)
            except CloudError as e:
                raise BadRequest(str(e)) from e
        return dest
    raise BadRequest("dest must be box, device, cloud or cloud:REMOTE[:folder]")


def organise(priority=None, category=None, tags=None) -> dict:
    """The user's own labels on a job: validated, never passed to siphon."""
    out: dict = {}
    if priority is not None:
        if isinstance(priority, bool) or not isinstance(priority, int) or not -100 <= priority <= 100:
            raise BadRequest("priority must be a whole number from -100 to 100")
        out["priority"] = priority
    if category is not None:
        if not isinstance(category, str) or not 0 < len(category.strip()) <= 64:
            raise BadRequest("category must be text, 1-64 characters")
        out["category"] = category.strip()
    if tags is not None:
        if not isinstance(tags, list) or len(tags) > 32 or not all(isinstance(t, str) and 0 < len(t.strip()) <= 64 for t in tags):
            raise BadRequest("tags must be a list of up to 32 short texts")
        out["tags"] = sorted({t.strip() for t in tags})
    return out


MAX_JOBS = 8  # worker threads; the concurrency setting decides how many run at once (1..MAX_JOBS)
MIN_RATE = 10 * 1024  # bytes/s; below this a "limit" is a stall


def check_settings(changes: dict) -> dict:
    """Validate a settings change from a client."""
    if extra := set(changes) - {"concurrency", "rate_limit"}:
        raise BadRequest(f"unknown setting(s): {', '.join(sorted(extra))}")
    out = {}
    if "concurrency" in changes:
        n = changes["concurrency"]
        if isinstance(n, bool) or not isinstance(n, int) or not 1 <= n <= MAX_JOBS:
            raise BadRequest(f"concurrency must be 1 to {MAX_JOBS}")
        out["concurrency"] = n
    if "rate_limit" in changes:
        r = changes["rate_limit"]
        if r is not None and (isinstance(r, bool) or not isinstance(r, int) or r < MIN_RATE):
            raise BadRequest(f"rate_limit must be null (no limit) or bytes per second, at least {MIN_RATE}")
        out["rate_limit"] = r
    return out


class Runner:
    """A small pool of workers that pulls pending jobs from the queue and runs them."""

    def __init__(self, outdir: Path | Callable[[], Path], concurrency: int = 2, on_update: Callable[[dict], None] = lambda j: None,
                 siphon_cmd: list[str] | None = None, extra_args: list[str] | None = None):
        self._outdir = outdir
        self.n = max(1, concurrency)
        self.on_update = on_update
        self.cmd = siphon_cmd or queue._siphon_cmd()
        self.extra = extra_args or []
        self.live: dict[str, dict] = {}  # job id → {"proc", "stage", "progress"}
        self.wake = threading.Event()
        self.stopping = threading.Event()
        self.threads: list[threading.Thread] = []
        self.running = 0
        self.claim_lock = threading.Lock()

    @property
    def outdir(self) -> Path:
        return self._outdir() if callable(self._outdir) else self._outdir

    # -------------------------------------------------------------- lifecycle
    def start(self) -> None:
        # Requeue only jobs whose runner process died; a `siphon queue run` still working keeps its jobs.
        queue.db().recover()
        stored = queue.db().settings()
        self.n = stored.get("concurrency", self.n)
        for j in queue.db().all():  # held jobs whose inspection the last engine didn't finish
            if j["status"] == "held" and j.get("stage") == "inspecting":
                threading.Thread(target=self._inspect, args=(j["id"],), daemon=True).start()
        for _ in range(MAX_JOBS):  # idle workers cost nothing; the cap is checked at claim time
            t = threading.Thread(target=self._loop, daemon=True)
            t.start()
            self.threads.append(t)

    def stop(self) -> None:
        self.stopping.set()
        self.wake.set()
        for live in list(self.live.values()):
            if p := live.get("proc"):
                p.terminate()
        cur = threading.current_thread()
        for t in self.threads:
            if t is not cur:
                t.join(timeout=2)

    def submit(self, intent: dict, allow_loopback: bool = False) -> dict:
        intent = dict(intent)
        meta = organise(intent.pop("priority", None), intent.pop("category", None), intent.pop("tags", None))
        url = validate_url(intent.get("url", ""), allow_loopback)
        args = build_args(intent)
        dest = parse_dest(intent.get("dest"))
        hold = intent.get("hold") is True
        job = queue.db().add([url], args, dest=dest, source="serve", files=[], stage="inspecting" if hold else "queued",
                             **({"status": "held"} if hold else {}), **meta)[0]
        out = self.view(job)
        self.on_update(out)
        if hold:
            threading.Thread(target=self._inspect, args=(job["id"],), daemon=True).start()
        else:
            self.wake.set()
        return out

    # -------------------------------------------------------------- review before download
    def _inspect(self, job_id: str) -> None:
        """Find what a held job's link offers (title, formats, sizes) without downloading anything."""
        job = queue.db().get(job_id)
        if not job or job.get("status") != "held":
            return
        cmd = [*self.cmd, "-j", job["url"], *job["args"], *self.extra]
        try:
            r = subprocess.run(cmd, capture_output=True, text=True, timeout=180)
            found = json.loads(r.stdout or "[]")
        except (subprocess.TimeoutExpired, ValueError, OSError) as e:
            self.update(job_id, stage="failed", error=f"couldn't inspect the link: {type(e).__name__}")
            return
        if not found:
            tail = (r.stderr or "").strip().splitlines()
            self.update(job_id, stage="failed", error=(tail[-1][:200] if tail else "no media found on the page"))
            return
        keep = [{k: c.get(k) for k in ("kind", "source", "title", "note", "size", "details")} for c in found[:20]]
        title = next((c["title"] for c in keep if c.get("title")), None)
        self.update(job_id, stage="ready", found=keep, title=title, error=None)

    def start_held(self, job_id: str, choice: dict) -> dict:
        """Queue a reviewed job with what the user picked (preset, audio, format)."""
        j = queue.db().get(job_id)
        if not j:
            return {}
        if j["status"] != "held":
            raise Conflict(f"only a held job can be started this way (this one is {j['status']})")
        if extra := set(choice) - {"preset", "audio", "format"}:
            raise BadRequest(f"start takes preset, audio and format only (not {', '.join(sorted(extra))})")
        args = [*j["args"], *build_args({"url": j["url"], **choice})]  # later flags win in siphon's parser
        out = self.update(job_id, status="pending", stage="queued", args=args, error=None)
        self.wake.set()
        return out

    def reinspect(self, job_id: str) -> dict:
        j = queue.db().get(job_id)
        if not j or j["status"] != "held":
            raise Conflict("only a held job can be inspected again")
        out = self.update(job_id, stage="inspecting", error=None)
        threading.Thread(target=self._inspect, args=(job_id,), daemon=True).start()
        return out

    # -------------------------------------------------------------- state
    def update(self, job_id: str, **fields) -> dict:
        j = queue.db().update(job_id, **fields)
        if j is None:
            return {}
        out = self.view(j)
        self.on_update(out)
        return out

    def view(self, job: dict) -> dict:
        """A job as clients see it: stored fields plus live progress."""
        v = dict(job)
        if live := self.live.get(job["id"]):
            v["stage"] = live.get("stage", v.get("stage"))
            v["progress"] = live.get("progress")
        return v

    def jobs(self) -> list[dict]:
        return [self.view(j) for j in reversed(queue.load())]

    def get(self, job_id: str) -> dict | None:
        j = queue.db().get(job_id)
        return self.view(j) if j else None

    def cancel(self, job_id: str) -> bool:
        if live := self.live.get(job_id):
            if p := live.get("proc"):
                p.terminate()
        return queue.remove([job_id]) > 0

    def pause(self, job_id: str) -> dict:
        """Stop a queued or running job and keep it out of the queue until resumed. A running download
        is stopped; the segmented downloader continues from its checkpoint on resume (yt-dlp: unverified)."""
        j = queue.db().get(job_id)
        if not j:
            return {}
        if j["status"] not in ("pending", "active"):
            raise Conflict(f"a {j['status']} job can't be paused")  # (a held job is already waiting for you)
        live = self.live.get(job_id)
        if live:
            live["paused"] = True  # tells _run not to record the stopped process as an error
        out = self.update(job_id, status="paused", stage="paused")
        if live and (p := live.get("proc")):
            p.terminate()
        return out

    def resume(self, job_id: str) -> dict:
        j = queue.db().get(job_id)
        if not j:
            return {}
        if j["status"] != "paused":
            raise Conflict(f"only a paused job can be resumed (this one is {j['status']})")
        out = self.update(job_id, status="pending", stage="queued", error=None)
        self.wake.set()
        return out

    def edit(self, job_id: str, changes: dict) -> dict:
        """Change a job's own labels; nothing that alters what gets downloaded."""
        if extra := set(changes) - {"priority", "category", "tags"}:
            raise BadRequest(f"only priority, category and tags can be changed (not {', '.join(sorted(extra))})")
        fields = organise(**changes)
        if "category" in changes and changes["category"] is None:
            fields["category"] = None  # clearing a category is allowed
        return self.update(job_id, **fields) if fields else (self.get(job_id) or {})

    def log_tail(self, job_id: str, lines: int = 200) -> list[str] | None:
        """The last lines of a job's log (siphon's own output), or None if it has none yet."""
        path = LOGS / f"{job_id}.log"
        try:
            with open(path, "rb") as f:
                f.seek(0, 2)
                f.seek(max(0, f.tell() - 256 * 1024))  # enough for any sane tail, without reading a huge log
                text = f.read().decode("utf-8", "replace")
        except OSError:
            return None
        return text.splitlines()[-max(1, min(lines, 2000)):]

    def retry(self, job_id: str) -> dict:
        out = self.update(job_id, status="pending", error=None, stage="queued", files=[], file=None)
        self.wake.set()
        return out

    # -------------------------------------------------------------- work
    def settings(self) -> dict:
        stored = queue.db().settings()
        return {"concurrency": stored.get("concurrency", self.n), "rate_limit": stored.get("rate_limit")}

    def set_settings(self, changes: dict) -> dict:
        queue.db().set_settings(**check_settings(changes))
        out = self.settings()
        self.n = out["concurrency"]
        self.wake.set()  # a raised cap starts waiting jobs now
        return out

    def _claim(self) -> dict | None:
        with self.claim_lock:
            if self.running >= self.n:
                return None
            job = queue.db().claim()
            if job:
                self.running += 1
            return job

    def _loop(self) -> None:
        while not self.stopping.is_set():
            job = self._claim()
            if not job:
                self.wake.wait(2)
                self.wake.clear()
                continue
            try:
                self._run(job)
            except Exception as e:  # never let one job kill a worker
                self.update(job["id"], status="error", error=f"{type(e).__name__}: {e}"[:300])
            finally:
                self.live.pop(job["id"], None)
                with self.claim_lock:
                    self.running -= 1
                self.wake.set()  # a slot freed: let a waiting worker take the next job

    def _notify(self, job_id: str) -> None:
        if j := self.get(job_id):
            self.on_update(j)

    def _run(self, job: dict) -> None:
        LOGS.mkdir(parents=True, exist_ok=True)
        log_path = LOGS / f"{job['id']}.log"
        outdir = self.outdir
        if str(outdir) == paths.chosen_downloads():
            try:
                paths.usable(outdir)
            except paths.FolderProblem as e:  # unplugged, renamed: said, and never put somewhere else instead
                self.update(job["id"], status="error", stage="error", error=f"{e}. Plug it in, or choose another folder: siphon setup folder")
                return
        to = []
        if (job.get("dest") or "").startswith("cloud"):
            to = ["--to", job["dest"][len("cloud:"):] if job["dest"].startswith("cloud:") else "cloud"]
        # The speed limit is shared evenly by the downloads allowed at once; it applies from each job's start.
        rate = self.settings().get("rate_limit")
        limit = ["-r", str(max(MIN_RATE, rate // self.n))] if rate else []
        cmd = [*self.cmd, "--progress-json", job["url"], *job["args"], *to, *self.extra, *limit, "-o", str(outdir)]
        live = self.live[job["id"]] = {"stage": "resolving", "progress": None}
        self._notify(job["id"])
        files: list[str] = []
        remote: list[str] = []
        last_error = None
        resolved: dict = {}
        with open(log_path, "w") as logf:
            logf.write("$ " + " ".join(cmd) + "\n")
            logf.flush()
            proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=logf, text=True, bufsize=1)
            live["proc"] = proc
            for line in proc.stdout:
                try:
                    ev = json.loads(line)
                except ValueError:
                    continue
                kind = ev.get("event")
                if kind == "progress":
                    live["stage"] = "uploading" if live.get("stage") == "uploading" else "downloading"
                    live["progress"] = {k: ev.get(k) for k in ("percent", "speed", "done", "total")}
                elif kind == "saved":
                    files.append(ev["file"])
                    live["stage"] = "saved"
                elif kind == "uploading":
                    live["stage"] = "uploading"
                    live["progress"] = None
                elif kind == "uploaded":
                    remote.append(ev["remote"])
                    if not ev.get("kept") and ev.get("file") in files:
                        files.remove(ev["file"])  # it lives in the cloud now
                elif kind == "elsewhere":
                    self.update(job["id"], found=ev.get("places") or [], title=ev.get("title"))
                elif kind == "error":
                    last_error = ev.get("message")
                elif kind == "resolving":
                    live["stage"] = "resolving"
                elif kind == "resolved":
                    resolved = {"tried": ev.get("tried") or [], "chosen": ev.get("chosen")}
                self._notify(job["id"])
            rc = proc.wait()
        if self.stopping.is_set() or live.get("paused"):
            return  # stopped on purpose: the stored status (paused, or active for recovery) stands
        self.live.pop(job["id"], None)  # the stored record is the truth from here on
        if rc == 0 and (files or remote):
            first = (files or remote)[0]
            size = sum(Path(f).stat().st_size for f in files if Path(f).is_file()) or None
            self.update(job["id"], status="done", stage="done", files=files, remote=remote, size=size, **resolved,
                        file=first if len(files) + len(remote) == 1 else f"{len(files) + len(remote)} files",
                        finished=time.strftime("%Y-%m-%dT%H:%M:%S"), error=None)
        else:
            self.update(job["id"], status="error", stage="error", files=files, remote=remote, **resolved,
                        error=last_error or f"siphon exited with code {rc}", log=str(log_path),
                        finished=time.strftime("%Y-%m-%dT%H:%M:%S"))
