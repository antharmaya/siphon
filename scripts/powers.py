"""A small site for trying what a whole browser can do: a film that fills the screen, a window for signing in, a file the
page makes itself, a page behind a name and password, a file handed to a page, and two songs to save. Used by phone-walk.sh.

    python3 scripts/powers.py 8099
"""

import base64
import http.server
import sys
from pathlib import Path

SONGS = {n: Path(__file__).with_name(f"walk-{n}.m4a").read_bytes() for n in ("evening", "morning")}
FILM = Path(__file__).with_name("walk-film.mp4").read_bytes()
STYLE = "<meta name=viewport content='width=device-width'><style>body{font:20px sans-serif;margin:20px}button,a,input{display:block;margin:18px 0;padding:14px;font-size:20px}video{width:100%}</style>"
# The pages' code stands in scripts of its own: inside an onclick, close, open and URL mean the document's, not the window's.
HOME = STYLE + """<title>Powers</title><video id=v src=/film muted playsinline loop></video>
<button id=full>Fill the screen</button><button id=sign>Sign in here</button><button id=table>Make a table</button>
<a href=/private>Behind a password</a><input type=file id=file><p id=says>nothing yet</p><script>
const at = (id) => document.getElementById(id), say = (t) => { at('says').textContent = t };
at('full').onclick = () => { at('v').play(); at('v').requestFullscreen() };
document.addEventListener('fullscreenchange', () => { if (!document.fullscreenElement) at('v').pause() }); // a film that goes on keeps the screen from being read
at('sign').onclick = () => { window.open('/window', 'w', 'width=400,height=500') };
at('table').onclick = () => {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob(['a,b\\n1,2\\n'], { type: 'text/csv' })); a.download = 'walk-numbers.csv'; a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 0);
};
at('file').onchange = () => say('handed over ' + at('file').files.length);
addEventListener('message', (e) => say('heard ' + e.data));
</script>"""
WINDOW = STYLE + """<title>Window</title><p>A window of its own</p><button id=yes>Say yes</button><script>
document.getElementById('yes').onclick = () => { window.opener.postMessage('yes', '*'); window.close() };
</script>"""

SONG_PAGE = STYLE + """<title>Songs</title><style>html,body{margin:0;height:100%}#tall{height:60vh;display:flex;align-items:flex-end}#tall b{display:block;padding:20px}</style><div id=tall><b>As tall as the screen</b></div><button id=evening>Bring Evening</button><button id=morning>Bring Morning</button><script>
for (const b of document.querySelectorAll('button')) b.onclick = async () => {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(await (await fetch('/' + b.id)).blob()); a.download = 'Asha Rao - ' + b.id + '.m4a'; a.click();
};
</script>"""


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

    def do_GET(self):
        at = self.path.split("?")[0]
        if at == "/film":
            self.say(FILM, "video/mp4")
        elif at[1:] in SONGS:
            self.say(SONGS[at[1:]], "audio/mp4")
        elif at == "/songs":
            self.say(SONG_PAGE)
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
