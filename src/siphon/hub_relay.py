"""Path A relay: pulls hard jobs from siphon-hub, downloads locally, uploads directly to R2 vault."""

from __future__ import annotations

import json
import mimetypes
import os
import shutil
import socket
import subprocess
import tempfile
import threading
import time
from pathlib import Path

import httpx

from . import __version__, jobs, paths, queue, validate

HUB_CONFIG_PATH = paths.STATE / "hub.json"
TUNNEL_TOKEN_PATH = paths.STATE / "tunnel.token"


def load_hub_config() -> dict | None:
    url = os.environ.get("SIPHON_HUB_URL", "").strip()
    secret = os.environ.get("SIPHON_RELAY_SECRET", "").strip()
    hostname = ""
    if HUB_CONFIG_PATH.is_file():
        try:
            d = json.loads(HUB_CONFIG_PATH.read_text())
            url = url or str(d.get("hub_url") or "").strip()
            secret = secret or str(d.get("relay_secret") or "").strip()
            hostname = str(d.get("relay_hostname") or "").strip()
        except (OSError, ValueError):
            pass
    if not url or not secret:
        return None
    return {
        "hub_url": url.rstrip("/"),
        "relay_secret": secret,
        "relay_hostname": hostname,
    }


def upload_file_to_vault(
    client: httpx.Client,
    hub_url: str,
    headers: dict[str, str],
    file_path: Path,
    job_id: str,
    source_url: str,
    title: str | None = None,
) -> dict:
    """Upload a finished local file straight into R2 via Interface 2 (/api/vault/uploads)."""
    size = file_path.stat().st_size
    if size <= 0:
        raise RuntimeError(f"cannot upload empty file {file_path.name}")
    mime = mimetypes.guess_type(file_path.name)[0] or "application/octet-stream"
    init_resp = client.post(
        f"{hub_url}/api/vault/uploads",
        headers=headers,
        json={
            "name": file_path.name,
            "size": size,
            "mime": mime,
            "jobId": job_id,
            "job": {"url": source_url, "source": "box-relay", "title": title or file_path.stem},
        },
        timeout=30.0,
    )
    init_resp.raise_for_status()
    up = init_resp.json()
    upload_id = up["id"]
    part_size = int(up.get("partSize") or 8_388_608)
    parts_meta = up["parts"]
    completed_parts: list[dict] = []
    try:
        with open(file_path, "rb") as fh:
            for part in parts_meta:
                chunk = fh.read(part_size)
                put_resp = httpx.put(
                    part["url"],
                    content=chunk,
                    headers={"Content-Type": mime},
                    timeout=300.0,
                )
                put_resp.raise_for_status()
                etag = (put_resp.headers.get("etag") or "").strip('"')
                if not etag:
                    raise RuntimeError(f"R2 upload part {part['n']} returned no ETag")
                completed_parts.append({"n": part["n"], "etag": etag})
        comp_resp = client.post(
            f"{hub_url}/api/vault/uploads/{upload_id}/complete",
            headers=headers,
            json={"parts": completed_parts},
            timeout=30.0,
        )
        comp_resp.raise_for_status()
        return comp_resp.json()
    except Exception:
        try:
            client.delete(f"{hub_url}/api/vault/uploads/{upload_id}", headers=headers, timeout=15.0)
        except Exception:
            pass
        raise


class HubRelay:
    """Claims queued jobs from siphon-hub, executes via siphon, uploads results into R2."""

    def __init__(
        self,
        hub_url: str,
        relay_secret: str,
        extra_args: list[str] | None = None,
        keep_dir: Path | None = None,
        siphon_cmd: list[str] | None = None,
    ) -> None:
        self.hub_url = hub_url.rstrip("/")
        self.secret = relay_secret
        self.extra = list(extra_args or [])
        self.keep_dir = keep_dir
        self.cmd = siphon_cmd or queue._siphon_cmd()
        self.wake = threading.Event()
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None

    @property
    def _identity(self) -> dict[str, str]:
        """Who this relay is, for the hub's per-relay status and each job's claimed_by.
        SIPHON_RELAY_KIND: "box" (a computer or server, default) or "container" (the cloud relay)."""
        return {
            "host": os.environ.get("SIPHON_RELAY_HOST") or socket.gethostname(),
            "kind": os.environ.get("SIPHON_RELAY_KIND") or "box",
        }

    @property
    def _headers(self) -> dict[str, str]:
        return {"X-Siphon-Relay": self.secret, "Content-Type": "application/json"}

    def start(self) -> None:
        if self._thread and self._thread.is_alive():
            return
        self._stop.clear()
        self._thread = threading.Thread(target=self._loop, name="siphon-hub-relay", daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop.set()
        self.wake.set()
        if self._thread:
            self._thread.join(timeout=5.0)

    def _loop(self) -> None:
        last_hb = 0.0
        with httpx.Client(timeout=30.0) as client:
            while not self._stop.is_set():
                now = time.monotonic()
                if now - last_hb >= 25.0:
                    try:
                        client.post(
                            f"{self.hub_url}/api/relay/heartbeat",
                            headers=self._headers,
                            json={**self._identity, "version": __version__},
                            timeout=10.0,
                        )
                    except Exception:
                        pass
                    last_hb = now

                claimed = None
                try:
                    resp = client.post(
                        f"{self.hub_url}/api/relay/claim",
                        headers=self._headers,
                        json=self._identity,
                        timeout=15.0,
                    )
                    if resp.status_code == 200:
                        claimed = resp.json().get("job")
                except Exception:
                    claimed = None

                if claimed:
                    self._process_job(client, claimed)
                    continue

                self.wake.wait(4.0)
                self.wake.clear()

    def _process_job(self, client: httpx.Client, job: dict) -> None:
        job_id = job["id"]
        url = job["url"]
        intent = {
            k: job[k]
            for k in ("url", "preset", "audio", "format", "section", "sponsorblock", "playlist")
            if job.get(k) not in (None, False, "")
        }
        try:
            jobs.validate_url(url)
            args = jobs.build_args(intent)
        except jobs.BadRequest as e:
            self._post_fail(client, job_id, str(e), [])
            return

        logs: list[str] = []
        with tempfile.TemporaryDirectory(prefix=f"siphon_relay_{job_id}_") as tmp:
            outdir = Path(tmp)
            cmd = [*self.cmd, *self.extra, "--progress-json", "--no-log", "-o", str(outdir), *args, url]
            proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
            last_push = 0.0
            result_meta: dict = {}
            assert proc.stdout is not None
            for line in proc.stdout:
                line = line.rstrip("\n")
                if line.startswith("{"):
                    try:
                        ev = json.loads(line)
                    except ValueError:
                        ev = None
                    if isinstance(ev, dict):
                        kind = ev.get("event")
                        if kind in ("stage", "progress", "title"):
                            now = time.monotonic()
                            if now - last_push >= 0.8 or kind != "progress":
                                self._post_progress(
                                    client,
                                    job_id,
                                    stage=ev.get("stage"),
                                    title=ev.get("title"),
                                    progress=ev if kind == "progress" else None,
                                    logs=logs[-40:],
                                )
                                last_push = now
                        elif kind == "elsewhere":
                            result_meta["elsewhere"] = ev
                        elif kind in ("done", "error", "result"):
                            result_meta.update(ev)
                        continue
                if line.strip():
                    logs.append(line)
                    logs = logs[-200:]

            rc = proc.wait()
            files = sorted(
                (p for p in outdir.rglob("*")
                 if p.is_file() and not p.name.endswith((".part", ".ytdl"))
                 # rejected outputs and capture scratch live in dot-folders; never upload them
                 and not any(part.startswith(".") for part in p.relative_to(outdir).parts[:-1])),
                key=lambda p: p.stat().st_size, reverse=True)
            # Second look before anything leaves this machine: never upload a disguised error page.
            bad = [r for f in files if not (r := validate.inspect_media_bytes(f)).ok]
            if rc == 0 and files and bad:
                self._post_fail(client, job_id, "; ".join(bad[0].reasons), logs)
                return
            if rc != 0 or not files:
                if there := result_meta.get("elsewhere"):
                    self._post_fail(client, job_id, str(there.get("why")), logs, title=there.get("title"), found=there.get("places"))
                    return
                msg = result_meta.get("error") or result_meta.get("message") or (logs[-1] if logs else f"siphon exited {rc}")
                self._post_fail(client, job_id, str(msg), logs)
                return

            self._post_progress(client, job_id, stage="uploading", logs=logs[-40:])
            vault_ids: list[str] = []
            keys: list[str] = []
            total_size = 0
            try:
                for f in files:
                    uploaded = upload_file_to_vault(client, self.hub_url, self._headers, f, job_id, url, result_meta.get("title") or job.get("title"))
                    vault_ids.append(uploaded["id"])
                    keys.append(uploaded["key"])
                    total_size += int(uploaded.get("size") or f.stat().st_size)
                    if self.keep_dir:
                        self.keep_dir.mkdir(parents=True, exist_ok=True)
                        shutil.copy2(f, self.keep_dir / f.name)
            except Exception as e:
                self._post_fail(client, job_id, f"R2 upload failed: {e}", logs)
                return

            try:
                client.post(
                    f"{self.hub_url}/api/relay/jobs/{job_id}/complete",
                    headers=self._headers,
                    json={
                        "title": result_meta.get("title") or job.get("title") or files[0].stem,
                        "vaultIds": vault_ids,
                        "files": keys,
                        "size": total_size,
                        "tried": result_meta.get("tried") or [["box-relay", "ok"]],
                        "chosen": result_meta.get("chosen") or {"source": "box-relay", "kind": "video", "note": "R2 siphon-vault"},
                        "logs": logs[-200:],
                    },
                    timeout=30.0,
                )
            except Exception:
                pass

    def _post_progress(
        self,
        client: httpx.Client,
        job_id: str,
        stage: str | None = None,
        title: str | None = None,
        progress: dict | None = None,
        logs: list[str] | None = None,
    ) -> None:
        payload = {k: v for k, v in {"stage": stage, "title": title, "progress": progress, "logs": logs}.items() if v is not None}
        if not payload:
            return
        try:
            client.post(f"{self.hub_url}/api/relay/jobs/{job_id}/progress", headers=self._headers, json=payload, timeout=10.0)
        except Exception:
            pass

    def _post_fail(self, client: httpx.Client, job_id: str, error: str, logs: list[str], title: str | None = None, found: list | None = None) -> None:
        try:
            client.post(
                f"{self.hub_url}/api/relay/jobs/{job_id}/fail",
                headers=self._headers,
                json={"error": error[:400], "tried": [["box-relay", error[:110]]], "logs": logs[-200:],
                      **({"title": title, "found": found} if found else {})},
                timeout=15.0,
            )
        except Exception:
            pass
