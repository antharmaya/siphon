"""A small site for trying what a whole browser can do: a film that fills the screen, a window for signing in, a file the
page makes itself, a page behind a name and password, and a file handed to a page. Used by phone-walk.sh.

    python3 scripts/powers.py 8099
"""

import base64
import http.server
import sys
from pathlib import Path

FILM = Path(__file__).with_name("walk-film.mp4").read_bytes()
STYLE = "<meta name=viewport content='width=device-width'><style>body{font:20px sans-serif;margin:20px}button,a,input{display:block;margin:18px 0;padding:14px;font-size:20px}video{width:100%}</style>"
HOME = STYLE + """<title>Powers</title><video id=v src=/film muted playsinline loop></video>
<button onclick="v.play();v.requestFullscreen()">Fill the screen</button>
<button onclick="open('/window','w','width=400,height=500')">Sign in here</button>
<button onclick="const a=document.createElement('a');a.href=URL.createObjectURL(new Blob(['a,b\\n1,2\\n'],{type:'text/csv'}));a.download='walk-numbers.csv';a.click();URL.revokeObjectURL(a.href)">Make a table</button>
<a href=/private>Behind a password</a><input type=file id=f onchange="says.textContent='handed over '+f.files.length">
<p id=says>nothing yet</p><script>addEventListener('message',e=>{says.textContent='heard '+e.data})</script>"""
WINDOW = STYLE + "<title>Window</title><p>A window of its own</p><button onclick=\"opener.postMessage('yes','*');close()\">Say yes</button>"


class Site(http.server.BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def say(self, body, kind="text/html; charset=utf-8", code=200, **more):
        body = body if isinstance(body, bytes) else body.encode()
        self.send_response(code)
        for k, v in {"Content-Type": kind, "Content-Length": len(body), **more}.items():
            self.send_header(k.replace("_", "-"), str(v))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):  # noqa: N802
        at = self.path.split("?")[0]
        if at == "/film":
            self.say(FILM, "video/mp4")
        elif at == "/window":
            self.say(WINDOW)
        elif at == "/private":
            want = "Basic " + base64.b64encode(b"walk:secret").decode()
            if self.headers.get("Authorization") == want:
                self.say(STYLE + "<p>Inside now</p>")
            else:
                self.say("no", code=401, WWW_Authenticate='Basic realm="walk"')
        else:
            self.say(HOME)


if __name__ == "__main__":
    http.server.ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1])), Site).serve_forever()
