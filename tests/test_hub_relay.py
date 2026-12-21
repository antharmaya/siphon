"""Tests for Path A Box Relay (`hub_relay.py`) and `/api/relay/wake`."""

from __future__ import annotations

import json
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import httpx

from siphon import hub_relay, serve


def test_relay_wake_enforces_secret(tmp_path: Path):
    app = serve.App(tmp_path, allow_hosts={"box-relay.antharmaya.com"})
    relay = hub_relay.HubRelay("https://siphon.antharmaya.com", "super-secret-token")
    app.relay = relay
    srv = serve.make_server(app, "127.0.0.1", 0)
    t = threading.Thread(target=srv.serve_forever, daemon=True)
    t.start()
    try:
        base = f"http://127.0.0.1:{srv.server_address[1]}"
        r_bad_host = httpx.post(f"{base}/api/relay/wake", headers={"Host": "evil.example"})
        assert r_bad_host.status_code == 403

        r_no_auth = httpx.post(f"{base}/api/relay/wake", headers={"Host": "box-relay.antharmaya.com"})
        assert r_no_auth.status_code == 401

        r_wrong = httpx.post(
            f"{base}/api/relay/wake",
            headers={"Host": "box-relay.antharmaya.com", "X-Siphon-Relay": "wrong"},
        )
        assert r_wrong.status_code == 401
        assert not relay.wake.is_set()

        r_ok = httpx.post(
            f"{base}/api/relay/wake",
            headers={"Host": "box-relay.antharmaya.com", "X-Siphon-Relay": "super-secret-token"},
        )
        assert r_ok.status_code == 200
        assert relay.wake.is_set()
    finally:
        srv.shutdown()
        srv.server_close()


def test_upload_file_to_vault_multipart(tmp_path: Path):
    sample = tmp_path / "demo.mp4"
    sample.write_bytes(b"abcdefghij" * 2)  # 20 bytes split across two 10-byte parts
    received_parts: dict[int, bytes] = {}
    completed_body: dict = {}

    class MockHub(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_POST(self):
            n = int(self.headers.get("Content-Length") or 0)
            body = json.loads(self.rfile.read(n)) if n else {}
            if self.path == "/api/vault/uploads":
                base = f"http://127.0.0.1:{self.server.server_address[1]}"
                resp = {
                    "id": "v_demo",
                    "key": "u/relay/2026/12/v_demo/demo.mp4",
                    "partSize": 10,
                    "uploadId": "mpu_1",
                    "parts": [
                        {"n": 1, "url": f"{base}/r2/part/1"},
                        {"n": 2, "url": f"{base}/r2/part/2"},
                    ],
                }
                self._json(resp)
            elif self.path == "/api/vault/uploads/v_demo/complete":
                completed_body.update(body)
                self._json({"id": "v_demo", "key": "u/relay/2026/12/v_demo/demo.mp4", "size": 20})
            else:
                self.send_error(404)

        def do_PUT(self):
            n = int(self.headers.get("Content-Length") or 0)
            part_no = int(self.path.rsplit("/", 1)[-1])
            received_parts[part_no] = self.rfile.read(n)
            self.send_response(200)
            self.send_header("ETag", f'"etag-{part_no}"')
            self.end_headers()

        def _json(self, payload: dict):
            raw = json.dumps(payload).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

    srv = ThreadingHTTPServer(("127.0.0.1", 0), MockHub)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    try:
        base = f"http://127.0.0.1:{srv.server_address[1]}"
        with httpx.Client() as client:
            res = hub_relay.upload_file_to_vault(
                client,
                base,
                {"X-Siphon-Relay": "sec", "Content-Type": "application/json"},
                sample,
                "j1",
                "https://example.com/v",
                "Demo",
            )
        assert res["id"] == "v_demo"
        assert received_parts == {1: b"abcdefghij", 2: b"abcdefghij"}
        assert completed_body == {"parts": [{"n": 1, "etag": "etag-1"}, {"n": 2, "etag": "etag-2"}]}
    finally:
        srv.shutdown()
        srv.server_close()
