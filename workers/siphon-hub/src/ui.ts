export function renderHubHtml(userEmail: string): string {
	return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>siphon — vault & funnel</title>
<style>
  :root {
    --bg: #0c1422; --surface: #111c2e; --border: #22314a;
    --ink: #eeece9; --muted: #9aa7bc; --accent: #6da5f8;
    --ok: #81c995; --bad: #f08a7e; --warn: #f6c667;
  }
  * { box-sizing: border-box; }
  body { margin: 0; font-family: system-ui, -apple-system, sans-serif; background: var(--bg); color: var(--ink); line-height: 1.45; }
  .wrap { max-width: 940px; margin: 0 auto; padding: 20px 16px 64px; }
  header { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; margin-bottom: 18px; }
  .brand { display: flex; align-items: center; gap: 10px; font-weight: 700; font-size: 20px; letter-spacing: -0.02em; }
  .pill { display: inline-flex; align-items: center; gap: 6px; padding: 5px 11px; border-radius: 999px; font-size: 12px; border: 1px solid var(--border); background: var(--surface); color: var(--muted); }
  .dot { width: 8px; height: 8px; border-radius: 50%; background: var(--muted); }
  .dot.on { background: var(--ok); }
  .bar { display: flex; gap: 8px; flex-wrap: wrap; background: var(--surface); border: 1px solid var(--border); border-radius: 14px; padding: 12px; margin-bottom: 16px; }
  input[type=url], input[type=text], select {
    background: #09101c; color: var(--ink); border: 1px solid var(--border); border-radius: 10px;
    padding: 10px 12px; font-size: 14px; outline: none;
  }
  input[type=url] { flex: 1; min-width: 220px; }
  button {
    border: 0; border-radius: 10px; padding: 10px 14px; font-size: 13px; font-weight: 600; cursor: pointer;
    background: var(--accent); color: #081426;
  }
  button.ghost { background: transparent; color: var(--ink); border: 1px solid var(--border); }
  button.danger { background: transparent; color: var(--bad); border: 1px solid rgba(240,138,126,.35); }
  button:disabled { opacity: 0.5; cursor: default; }
  .tabs { display: flex; gap: 8px; margin-bottom: 14px; }
  .tab { background: var(--surface); color: var(--muted); border: 1px solid var(--border); }
  .tab.active { color: #081426; background: var(--accent); border-color: var(--accent); }
  .list { display: grid; gap: 10px; }
  .card { background: var(--surface); border: 1px solid var(--border); border-radius: 14px; padding: 14px; display: flex; flex-direction: column; gap: 8px; }
  .row { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; }
  .title { font-weight: 600; font-size: 15px; word-break: break-word; }
  .meta { font-size: 12px; color: var(--muted); display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
  .tag { font-size: 11px; font-weight: 600; padding: 2px 8px; border-radius: 999px; background: rgba(109,165,248,.14); color: var(--accent); }
  .tag.ok { background: rgba(129,201,149,.14); color: var(--ok); }
  .tag.bad { background: rgba(240,138,126,.14); color: var(--bad); }
  .tag.warn { background: rgba(246,198,103,.14); color: var(--warn); }
  .codebox { font-family: ui-monospace, monospace; font-size: 22px; font-weight: 700; letter-spacing: 0.08em; padding: 12px 16px; border-radius: 10px; background: #09101c; border: 1px dashed var(--accent); display: inline-block; }
  .err { color: var(--bad); font-size: 13px; }
  .hide { display: none; }
</style>
</head>
<body>
<div class="wrap">
  <header>
    <div class="brand">
      <svg width="28" height="28" viewBox="0 0 64 64" fill="none" aria-hidden="true">
        <path d="M 39.81 15.46 A 19.2 19.2 0 1 0 51.2 33 A 9.6 9.6 0 0 0 32 33 V 41.5" stroke="#6da5f8" stroke-width="5.6" stroke-linecap="round" stroke-linejoin="round"/>
        <path d="M 24.5 34.5 L 32 42 L 39.5 34.5" stroke="#eeece9" stroke-width="5.6" stroke-linecap="round" stroke-linejoin="round"/>
      </svg>
      <span>siphon</span>
      <span class="pill">R2 vault</span>
    </div>
    <div class="meta">
      <span class="pill"><span id="relayDot" class="dot"></span><span id="relayText">Relay checking…</span></span>
      <span class="pill">${userEmail.replace(/</g, "&lt;")}</span>
    </div>
  </header>

  <form id="grabForm" class="bar">
    <input id="urlInput" type="url" required placeholder="Paste URL — tries Edge R2 funnel first, escalates to Box relay if needed…">
    <select id="presetSel">
      <option value="best">Best</option>
      <option value="compat">Compat MP4</option>
      <option value="small">Small 720p</option>
      <option value="archive">Archive</option>
    </select>
    <label class="pill" style="cursor:pointer"><input id="audioChk" type="checkbox"> Audio</label>
    <button type="submit">Grab to Vault</button>
  </form>
  <div id="formErr" class="err"></div>

  <div class="tabs">
    <button class="tab active" data-tab="vault">Vault</button>
    <button class="tab" data-tab="queue">Queue</button>
    <button class="tab" data-tab="devices">Devices &amp; Relay</button>
  </div>

  <section id="tab-vault">
    <div class="row" style="margin-bottom:10px">
      <input id="vaultSearch" type="text" placeholder="Filter vault items…" style="flex:1;min-width:200px">
      <button id="refreshVault" class="ghost">Refresh</button>
    </div>
    <div id="vaultList" class="list"></div>
  </section>

  <section id="tab-queue" class="hide">
    <div id="queueList" class="list"></div>
  </section>

  <section id="tab-devices" class="hide">
    <div class="card" style="margin-bottom:12px">
      <div class="row">
        <div>
          <div class="title">Pair Android or CLI</div>
          <div class="meta">One-time 10-character code (expires in 10 minutes). Paste in Siphon Android → Box URL <b>https://siphon.antharmaya.com</b>.</div>
        </div>
        <button id="mintCodeBtn">Generate pairing code</button>
      </div>
      <div id="codeOut" class="hide">
        <div id="codeText" class="codebox"></div>
        <div id="codeExp" class="meta" style="margin-top:6px"></div>
      </div>
    </div>
    <div class="card" style="margin-bottom:12px">
      <div class="title">Path A Box Relay (Named Cloudflare Tunnel)</div>
      <div class="meta">Run on your laptop or home box so hard jobs (yt-dlp, gallery-dl, blob:) land in this R2 vault:</div>
      <code style="font-size:12px;color:#9bc2fb;word-break:break-all">siphon serve --hub https://siphon.antharmaya.com</code>
    </div>
    <div id="deviceList" class="list"></div>
  </section>
</div>

<script>
const $ = (s) => document.querySelector(s);
const fmtBytes = (b) => {
  if (!b && b !== 0) return "";
  if (b < 1024) return b + " B";
  if (b < 1048576) return (b / 1024).toFixed(0) + " KB";
  if (b < 1073741824) return (b / 1048576).toFixed(1) + " MB";
  return (b / 1073741824).toFixed(2) + " GB";
};
const esc = (s) => String(s || "").replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));

document.querySelectorAll(".tab").forEach((btn) => {
  btn.onclick = () => {
    document.querySelectorAll(".tab").forEach((b) => b.classList.remove("active"));
    btn.classList.add("active");
    const t = btn.dataset.tab;
    ["vault", "queue", "devices"].forEach((k) => $("#tab-" + k).classList.toggle("hide", k !== t));
    if (t === "devices") loadDevices();
  };
});

async function api(path, opts = {}) {
  const res = await fetch(path, { headers: { "x-siphon": "1", ...(opts.headers || {}) }, ...opts });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(data.error || "HTTP " + res.status);
  return data;
}

async function loadStatus() {
  try {
    const st = await api("/api/v1/status");
    const r = st.relay || {};
    $("#relayDot").classList.toggle("on", !!r.online);
    $("#relayText").textContent = r.online ? "Relay: " + (r.host || "online") : "Edge active · Relay standby";
  } catch {}
}

async function loadVault() {
  const q = $("#vaultSearch").value.trim();
  const data = await api("/api/vault/items" + (q ? "?q=" + encodeURIComponent(q) : ""));
  const el = $("#vaultList");
  if (!data.items.length) {
    el.innerHTML = '<div class="card"><div class="meta">No saved objects in siphon-vault yet. Paste a link above or back up from Android.</div></div>';
    return;
  }
  el.innerHTML = data.items.map((it) => \`
    <div class="card">
      <div class="row">
        <div>
          <div class="title">\${esc(it.title || it.name)}</div>
          <div class="meta">
            <span class="tag ok">\${esc(it.sourceKind || "vault")}</span>
            <span>\${fmtBytes(it.size)}</span>
            <span>\${esc(it.mime)}</span>
            <span>\${esc(it.createdAt)}</span>
          </div>
        </div>
        <div class="row">
          <a href="/api/vault/items/\${it.id}/file" target="_blank"><button class="ghost">Open</button></a>
          <a href="/api/vault/items/\${it.id}/file?download=1"><button class="ghost">Save</button></a>
          <button class="danger" onclick="delVault('\${it.id}')">Delete</button>
        </div>
      </div>
    </div>\`).join("");
}

async function loadQueue() {
  const jobs = await api("/api/v1/jobs");
  const el = $("#queueList");
  if (!jobs.length) {
    el.innerHTML = '<div class="card"><div class="meta">Queue is empty.</div></div>';
    return;
  }
  el.innerHTML = jobs.map((j) => {
    const cls = j.status === "done" ? "ok" : j.status === "error" ? "bad" : j.status === "active" ? "" : "warn";
    const tried = (j.tried || []).map(([k, v]) => esc(k + ": " + v)).join(" · ");
    return \`<div class="card">
      <div class="row">
        <div>
          <div class="title">\${esc(j.title || j.url)}</div>
          <div class="meta">
            <span class="tag \${cls}">\${esc(j.status)}\${j.stage ? " · " + esc(j.stage) : ""}</span>
            \${j.size ? "<span>" + fmtBytes(j.size) + "</span>" : ""}
            \${tried ? "<span>" + tried + "</span>" : ""}
          </div>
          \${j.error ? '<div class="err">' + esc(j.error) + "</div>" : ""}
        </div>
        <div class="row">
          \${j.status === "error" ? '<button class="ghost" onclick="retryJob(\\'' + j.id + '\\')">Retry</button>' : ""}
          <button class="danger" onclick="delJob('\${j.id}')">Remove</button>
        </div>
      </div>
    </div>\`;
  }).join("");
}

async function loadDevices() {
  const list = await api("/api/devices");
  $("#deviceList").innerHTML = list.map((d) => \`
    <div class="card">
      <div class="row">
        <div>
          <div class="title">\${esc(d.name)}</div>
          <div class="meta">\${esc(d.id)} · paired \${esc(d.created_at.slice(0,16))}\${d.revoked_at ? " · REVOKED" : ""}</div>
        </div>
        \${d.revoked_at ? "" : '<button class="danger" onclick="revokeDev(\\'' + d.id + '\\')">Revoke</button>'}
      </div>
    </div>\`).join("");
}

window.delVault = async (id) => { await api("/api/vault/items/" + id, { method: "DELETE" }); loadVault(); };
window.retryJob = async (id) => { await api("/api/v1/jobs/" + id + "/retry", { method: "POST" }); loadQueue(); };
window.delJob = async (id) => { await api("/api/v1/jobs/" + id, { method: "DELETE" }); loadQueue(); };
window.revokeDev = async (id) => { await api("/api/devices/" + id, { method: "DELETE" }); loadDevices(); };

$("#grabForm").onsubmit = async (e) => {
  e.preventDefault();
  $("#formErr").textContent = "";
  try {
    await api("/api/v1/jobs", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ url: $("#urlInput").value.trim(), preset: $("#presetSel").value, audio: $("#audioChk").checked, dest: "r2" }),
    });
    $("#urlInput").value = "";
    loadVault();
    loadQueue();
  } catch (err) { $("#formErr").textContent = err.message; }
};

$("#mintCodeBtn").onclick = async () => {
  const r = await api("/api/pair/code", { method: "POST" });
  $("#codeOut").classList.remove("hide");
  $("#codeText").textContent = r.code;
  $("#codeExp").textContent = "Expires at " + r.expires_at;
};

$("#refreshVault").onclick = loadVault;
$("#vaultSearch").oninput = () => { clearTimeout(window._st); window._st = setTimeout(loadVault, 250); };

loadStatus();
loadVault();
loadQueue();
setInterval(() => { loadStatus(); loadQueue(); }, 6000);
</script>
</body>
</html>`;
}
