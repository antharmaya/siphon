"""Siphon relay inside a Cloudflare Container.

Pulls jobs from the hub exactly like `siphon serve --hub` did on the laptop (heartbeat,
claim, download with siphon, upload each file to the R2 vault, report complete or fail),
using siphon's own HubRelay. A tiny HTTP server on SIPHON_RELAY_PORT answers the hub's
Durable Object:

  GET  /health  -> 200 {"ok": true, ...}   readiness and keep-alive pings
  POST /wake    -> 200 {"ok": true}        claim now instead of waiting for the next poll
                                           (needs X-Siphon-Relay: <relay secret>)

The port is reachable only from the Durable Object, never from the Internet.
"""

from __future__ import annotations

import hmac
import json
import os
import signal
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from siphon import __version__
from siphon.hub_relay import HubRelay

STARTED = time.time()


def make_handler(relay: HubRelay, secret: str):
    class Handler(BaseHTTPRequestHandler):
        server_version = "siphon-relay"

        def _json(self, code: int, body: dict) -> None:
            data = json.dumps(body).encode()
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def do_GET(self) -> None:  # noqa: N802
            if self.path == "/health":
                return self._json(200, {"ok": True, "version": __version__, "uptime": int(time.time() - STARTED)})
            self._json(404, {"error": "not found"})

        def do_POST(self) -> None:  # noqa: N802
            if self.path == "/wake":
                given = self.headers.get("X-Siphon-Relay", "")
                if not given or not hmac.compare_digest(given, secret):
                    return self._json(401, {"error": "invalid relay secret"})
                relay.wake.set()
                return self._json(200, {"ok": True})
            self._json(404, {"error": "not found"})

        def log_message(self, fmt: str, *args) -> None:  # keep logs to job output
            pass

    return Handler


def main() -> int:
    hub = os.environ.get("SIPHON_HUB_URL", "").strip().rstrip("/")
    secret = os.environ.get("SIPHON_RELAY_SECRET", "").strip()
    port = int(os.environ.get("SIPHON_RELAY_PORT", "8080"))
    if not hub or not secret:
        print("SIPHON_HUB_URL and SIPHON_RELAY_SECRET are required", file=sys.stderr)
        return 2

    relay = HubRelay(hub, secret)
    relay.start()
    server = ThreadingHTTPServer(("0.0.0.0", port), make_handler(relay, secret))

    def stop(*_args) -> None:
        relay.stop()
        threading.Thread(target=server.shutdown, daemon=True).start()

    signal.signal(signal.SIGTERM, stop)
    signal.signal(signal.SIGINT, stop)
    print(f"siphon relay {__version__} listening on :{port}, hub {hub}", flush=True)
    server.serve_forever()
    return 0


if __name__ == "__main__":
    sys.exit(main())
