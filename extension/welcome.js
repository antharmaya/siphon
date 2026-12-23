// Asks where downloads go. Opened when the button is installed, by the first click when nobody has answered yet
// (?ask=1, in a small window, and the click goes on after the answer), and by "Change" in the popup.

const $ = (id) => document.getElementById(id);
const waiting = new URLSearchParams(location.search).has("ask");
const say = (m) => new Promise((done) => chrome.runtime.sendMessage(m, (r) => { void chrome.runtime.lastError; done(r); }));
const CHECK = '<svg viewBox="0 0 24 24" fill="none" stroke="#000" stroke-width="3.4" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12.5l4.6 4.6L19 7.5"/></svg>';

let host = null, folder = null;
const short = (d) => (host && (d === host.home || d.startsWith(host.home + "/")) ? "~" + d.slice(host.home.length) : d);

function row(value, title, line, on) {
  const l = document.createElement("label"), i = document.createElement("input"), b = document.createElement("b"), s = document.createElement("small"), c = document.createElement("i");
  l.className = "pick"; i.type = "radio"; i.name = "where"; i.value = value; i.checked = on; b.textContent = title; s.textContent = line; c.innerHTML = CHECK;
  l.append(i, b, c, s);
  return l;
}

function draw(where) {
  const f = $("form"), usual = host?.suggested, other = folder && folder !== usual ? folder : null;
  f.replaceChildren();
  if (host) {
    f.append(row("usual", "Downloads", short(usual), where !== "ask" && !other));
    if (host.canPick || other) {
      const r = row("other", other ? short(other) : "Another folder", other ? "Click to pick a different one" : "Anywhere on this computer", where !== "ask" && !!other);
      r.addEventListener("click", (e) => { if (e.target.tagName !== "INPUT") return; pick(); });
      f.append(r);
    }
  } else {
    f.append(row("downloads", "Downloads", "The browser's own folder", where !== "sub" && where !== "ask"));
    f.append(row("sub", "Its own folder", "Siphon, inside Downloads", where === "sub"));
  }
  f.append(row("ask", "Ask me each time", "A window opens for every download", where === "ask"));
  const p = document.createElement("p"), go = document.createElement("button");
  p.id = "problem"; p.setAttribute("role", "alert"); p.textContent = host?.problem || "";
  go.textContent = waiting ? "Save here" : "Keep it"; go.type = "submit";
  f.append(p, go);
  $("note").hidden = !!host;
}

let picking = false;
async function pick() {
  if (picking) return;
  picking = true;
  const r = await say({ type: "pickFolder", start: folder || host.suggested });
  picking = false;
  if (r?.folder) { folder = r.folder; host.problem = null; }
  draw(null);
}

$("form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const v = new FormData($("form")).get("where"), go = $("form").querySelector("button");
  if (v === "other" && !folder) return pick();
  go.disabled = true;
  const where = v === "usual" || v === "other" ? "folder" : v, to = v === "usual" ? host.suggested : folder;
  const r = await say({ type: "keepWhere", where, folder: to });
  if (!r?.ok) { $("problem").textContent = r?.problem || "That didn't work. Try again"; go.disabled = false; return; }
  if (waiting) return window.close();
  done({ folder: "Downloads go to " + short(to || ""), downloads: "Downloads go to Downloads", sub: "Downloads go to Downloads/Siphon", ask: "You're asked each time" }[where]);
});

function done(title) {
  $("ask").hidden = true; $("done").hidden = false; $("where").textContent = title;
  $("close").onclick = () => window.close();
}

(async () => {
  const p = await say({ type: "place" });
  host = p?.host || null;
  folder = host?.downloads || null;
  draw(p?.where);
})();
