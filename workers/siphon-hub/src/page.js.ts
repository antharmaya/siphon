/** What the page does. Plain JavaScript, sent as it is: no framework, nothing fetched from anywhere else. */
export const JS = String.raw`
"use strict";
const $ = (s, at) => (at || document).querySelector(s);
const I = {
  play: "M240 128a15.7 15.7 0 0 1-7.6 13.5L88.3 229.7A16 16 0 0 1 64 216.2V39.8a16 16 0 0 1 24.3-13.5l144.1 88.2A15.7 15.7 0 0 1 240 128Z",
  sound: "M212.9 25.7a8 8 0 0 0-6.8-1.5l-128 32A8 8 0 0 0 72 64v110a36 36 0 1 0 16 30V118.3l112-28V142a36 36 0 1 0 16 30V32a8 8 0 0 0-3.1-6.3Z",
  file: "m213.7 82.3-56-56A8 8 0 0 0 152 24H56a16 16 0 0 0-16 16v176a16 16 0 0 0 16 16h144a16 16 0 0 0 16-16V88a8 8 0 0 0-2.3-5.7ZM160 51.3 188.7 80H160ZM200 216H56V40h88v48a8 8 0 0 0 8 8h48Z",
  x: "M205.7 194.3a8 8 0 0 1-11.4 11.4L128 139.3l-66.3 66.4a8 8 0 0 1-11.4-11.4L116.7 128 50.3 61.7a8 8 0 0 1 11.4-11.4L128 116.7l66.3-66.4a8 8 0 0 1 11.4 11.4L139.3 128Z",
  left: "M165.7 202.3a8 8 0 0 1-11.4 11.4l-80-80a8 8 0 0 1 0-11.4l80-80a8 8 0 0 1 11.4 11.4L91.3 128Z",
  right: "m181.7 133.7-80 80a8 8 0 0 1-11.4-11.4L164.7 128 90.3 53.7a8 8 0 0 1 11.4-11.4l80 80a8 8 0 0 1 0 11.4Z",
  save: "M224 144v64a8 8 0 0 1-8 8H40a8 8 0 0 1-8-8v-64a8 8 0 0 1 16 0v56h160v-56a8 8 0 0 1 16 0Zm-101.7 5.7a8 8 0 0 0 11.4 0l40-40a8 8 0 0 0-11.4-11.4L136 124.7V32a8 8 0 0 0-16 0v92.7L93.7 98.3a8 8 0 0 0-11.4 11.4Z",
};
const icon = (n) => '<svg class="i" viewBox="0 0 256 256" aria-hidden="true"><path d="' + I[n] + '"/></svg>';
const esc = (s) => String(s == null ? "" : s).replace(/[&<>"']/g, (c) => "&#" + c.charCodeAt(0) + ";");
const size = (b) => !b ? "" : b < 1048576 ? Math.max(1, Math.round(b / 1024)) + " KB" : b < 1073741824 ? (b / 1048576).toFixed(b < 1e7 ? 1 : 0) + " MB" : (b / 1073741824).toFixed(1) + " GB";
const host = (u) => { try { return new URL(u).hostname.replace(/^(www|m)\./, ""); } catch { return ""; } };
const time = (s) => new Date(/Z|[+]\d\d:/.test(s) ? s : s + "Z");
const kindOf = (it) => { const m = it.mime || ""; return m.startsWith("image/") && !m.includes("svg") ? "picture" : m.startsWith("video/") ? "video" : m.startsWith("audio/") ? "sound" : "file"; };
const ext = (n) => { const m = /\.([a-z0-9]{1,5})$/i.exec(n || ""); return m ? m[1] : "file"; };
const name = (it) => (it.title || it.name || "").replace(/\s*\[[\w-]{6,}\](?=\.\w+$|$)/, "").replace(/\.(mp4|mkv|webm|mov|m4v|m4a|mp3|opus|ogg|flac|jpe?g|png|webp|gif)$/i, "");
const file = (it) => "/api/vault/items/" + encodeURIComponent(it.id) + "/file";
const day = (d) => {
  const a = new Date(); a.setHours(0, 0, 0, 0);
  const n = Math.round((a - new Date(d.getFullYear(), d.getMonth(), d.getDate())) / 864e5);
  return n <= 0 ? "Today" : n === 1 ? "Yesterday" : d.toLocaleDateString("en", n < 7 ? { weekday: "long" } : { day: "numeric", month: "long", year: d.getFullYear() === a.getFullYear() ? undefined : "numeric" });
};
async function api(path, o) {
  const r = await fetch(path, Object.assign({}, o, { headers: Object.assign({ "x-siphon": "1" }, o && o.body ? { "content-type": "application/json" } : {}) }));
  const d = await r.json().catch(() => ({}));
  if (!r.ok) throw new Error(d.error || "Siphon didn't answer. Try again in a moment.");
  return d;
}

let items = [], jobs = [], next = null, loading = false, query = "", ready = false;

/** What went wrong, as one plain sentence and what helps. */
function why(e) {
  e = String(e || "");
  if (/sign.?in|log.?in|cookies|private|members.only|age/i.test(e)) return "This one is only shown to people who are signed in. Siphon on your phone can use your own sign-in.";
  if (/DRM|widevine|protected/i.test(e)) return "This one only plays in the site's own player.";
  if (/unsupported url|no video|no media|nothing/i.test(e)) return "Nothing to save showed up there. The link to the post itself often works better than the page around it.";
  if (/404|410|removed|deleted|unavailable|not available/i.test(e)) return "It isn't there any more, or not shown in this part of the world.";
  if (/403|429|bot|captcha|cloudflare/i.test(e)) return "The site turned our server away. Siphon on your phone usually gets through.";
  if (/timed? ?out|network|connect/i.test(e)) return "The site took too long. It often works the second time.";
  return "That didn't work this time.";
}
const RINGS = '<svg class="rings" viewBox="0 0 92 92" aria-hidden="true"><defs><linearGradient id="ga" x2="1"><stop stop-color="#dcf763"/><stop offset=".5" stop-color="#1a9fe8"/><stop offset="1" stop-color="#4338e8"/></linearGradient><linearGradient id="gb" x2="1"><stop stop-color="#35dba6"/><stop offset="1" stop-color="#262d3b"/></linearGradient></defs><g><circle cx="46" cy="46" r="42" stroke="url(#ga)"/></g><g style="animation-direction:reverse;animation-duration:3.3s"><circle cx="46" cy="46" r="33" stroke="url(#gb)"/></g></svg>';

function coming(j) {
  const title = j.title || host(j.url) || "Your link";
  if (j.status === "error") return '<article class="tile failed" data-job="' + esc(j.id) + '"><h3>' + esc(title) + "</h3><p>" + esc(why(j.error)) + '</p><div><button class="soft" data-do="again">Try again</button><a class="soft" style="line-height:48px;text-decoration:none" href="' + esc(/^https?:/.test(j.url) ? j.url : "#") + '" target="_blank" rel="noopener noreferrer">Open the page</a></div><button class="round" data-do="drop" aria-label="Clear">' + icon("x") + "</button></article>";
  const p = j.progress && j.progress.percent != null ? Math.max(0, Math.min(100, Number(j.progress.percent) || 0)) : null;
  const now = j.status === "paused" ? "Paused" : p == null ? (j.status === "pending" ? "Getting ready" : "Looking at it") : "Arriving, " + Math.round(p) + "%";
  return '<article class="tile coming' + (p == null ? " look" : "") + '" style="--r:1.6;--p:' + (p || 0) + '" data-job="' + esc(j.id) + '"' + (p == null ? "" : ' role="progressbar" aria-valuenow="' + Math.round(p) + '" aria-label="' + esc(title) + '"') + '><div class="rise"></div>' + (p == null ? RINGS : "") + '<div class="where">' + esc(title) + '</div><div class="now">' + now + "</div></article>";
}
function tile(it) {
  const k = kindOf(it), n = esc(name(it));
  const cap = '<span class="cap"><b>' + n + "</b><small>" + size(it.size) + "</small></span>";
  const open = '<button class="tile' + (k === "sound" || k === "file" ? " named" : "") + '" data-id="' + esc(it.id) + '" aria-label="Open ' + n + '" style="--r:' + (it.r || (k === "video" ? 1.78 : 1.3)) + '">';
  if (k === "picture") return open + '<img loading="lazy" decoding="async" alt="" src="' + file(it) + '">' + cap + "</button>";
  if (k === "video") return open + '<video muted playsinline loop preload="none" data-src="' + file(it) + '#t=0.5"></video><span class="play">' + icon("play") + "</span>" + cap + "</button>";
  return open + '<span class="kind">' + icon(k) + esc(ext(it.name)) + "</span>" + cap + "</button>";
}

const wall = $("#wall");
const near = new IntersectionObserver((es) => es.forEach((e) => { if (e.isIntersecting) { const v = e.target; near.unobserve(v); v.preload = "metadata"; v.src = v.dataset.src; } }), { rootMargin: "300px" });
let drawn = "";
function draw() {
  const live = query ? [] : jobs.filter((j) => j.status !== "done");
  document.body.classList.toggle("busy", live.some((j) => j.status === "active" || j.status === "pending"));
  // Progress alone moves the colour in the tile that is there: nothing is drawn again.
  const shape = live.map((j) => j.id + j.status + (j.title || "") + (j.progress && j.progress.percent != null)).join() + "|" + items.map((i) => i.id).join() + "|" + query + ready;
  if (shape === drawn) {
    live.forEach((j) => { const t = wall.querySelector('[data-job="' + CSS.escape(j.id) + '"]'); if (t && j.progress && j.progress.percent != null) { const p = Math.round(j.progress.percent); t.style.setProperty("--p", p); t.setAttribute("aria-valuenow", p); $(".now", t).textContent = "Arriving, " + p + "%"; } });
    return;
  }
  drawn = shape;
  $("#none").hidden = !ready || live.length + items.length > 0 || !!query;
  let html = live.length ? '<h2 class="day">On its way</h2><div class="row">' + live.map(coming).join("") + "</div>" : "";
  let at = "";
  items.forEach((it) => { const d = day(time(it.createdAt)); if (d !== at) { html += (at ? "</div>" : "") + '<h2 class="day">' + esc(d) + '</h2><div class="row">'; at = d; } html += tile(it); });
  if (at) html += "</div>";
  if (query && !items.length) html = '<h2 class="day">Nothing called that here</h2>';
  wall.innerHTML = html;
  wall.querySelectorAll("img").forEach((m) => { const on = () => fit(m, m.naturalWidth / m.naturalHeight); m.complete && m.naturalWidth ? on() : m.addEventListener("load", on, { once: true }); m.addEventListener("error", () => m.closest(".tile").classList.add("named"), { once: true }); });
  wall.querySelectorAll("video").forEach((v) => { v.addEventListener("loadeddata", () => fit(v, v.videoWidth ? v.videoWidth / v.videoHeight : 1.78), { once: true }); v.addEventListener("error", () => v.closest(".tile").classList.add("named"), { once: true }); near.observe(v); });
}
function fit(m, r) { const t = m.closest(".tile"); r = Math.max(0.55, Math.min(2.6, r || 1.4)); const it = items.find((i) => i.id === t.dataset.id); if (it) it.r = r; t.style.setProperty("--r", r); m.classList.add("in"); }
wall.addEventListener("pointerover", (e) => { const v = e.pointerType === "mouse" && e.target.closest(".tile") && $("video", e.target.closest(".tile")); if (v && v.src) v.play().catch(() => {}); });
wall.addEventListener("pointerout", (e) => { const t = e.target.closest(".tile"), v = t && !t.contains(e.relatedTarget) && $("video", t); if (v) v.pause(); });

async function loadItems(more) {
  if (loading || (more && !next)) return;
  loading = true;
  try {
    const d = await api("/api/vault/items?limit=60" + (query ? "&q=" + encodeURIComponent(query) : "") + (more ? "&cursor=" + encodeURIComponent(next) : ""));
    const known = new Map(items.map((i) => [i.id, i.r]));
    const got = d.items.map((i) => Object.assign(i, { r: known.get(i.id) }));
    items = more ? items.concat(got) : got; next = d.nextCursor;
    say("");
  } catch (e) { say(e.message); } finally { loading = false; ready = true; draw(); }
}
async function loadJobs() {
  const before = jobs.filter((j) => j.status !== "done").map((j) => j.id);
  jobs = await api("/api/v1/jobs");
  const landed = before.some((id) => { const j = jobs.find((x) => x.id === id); return j && j.status === "done"; });
  if (landed) await loadItems(); else draw();
  pace();
}
/** Asks often only while something is arriving and someone is looking. */
let clock = 0;
function pace() {
  clearTimeout(clock);
  if (document.hidden) return;
  const busy = jobs.some((j) => j.status === "active" || j.status === "pending");
  clock = setTimeout(() => (busy ? loadJobs() : Promise.all([loadJobs(), loadItems()])).catch(pace), busy ? 1500 : 30000);
}
document.addEventListener("visibilitychange", () => { if (!document.hidden) loadJobs().then(() => loadItems()).catch(pace); });
new IntersectionObserver((e) => { if (e[0].isIntersecting && ready) loadItems(true); }, { rootMargin: "900px" }).observe($("#more"));

const say = (t) => { $("#say").textContent = t; };
const url = $("#url"), go = $("#go");
const asLink = (s) => { s = (/https?:\/\/[^\s<>"']+/i.exec(s) || [s.trim()])[0]; if (!/^https?:/i.test(s) && /^[\w-]+(\.[\w-]+)+(\/|$)/.test(s)) s = "https://" + s; try { return /^https?:$/.test(new URL(s).protocol) ? s : null; } catch { return null; } };
url.addEventListener("input", () => { go.disabled = !asLink(url.value); });
$("#paste").addEventListener("submit", async (e) => {
  e.preventDefault();
  const link = asLink(url.value); if (!link) return;
  const how = $('input[name="how"]:checked').value;
  const stand = { id: "new" + Date.now(), url: link, status: "active" };
  url.value = ""; go.disabled = true; say("");
  jobs.unshift(stand); draw(); scrollTo({ top: 0, behavior: "smooth" });
  try { const j = await api("/api/v1/jobs", { method: "POST", body: JSON.stringify({ url: link, preset: how === "sound" ? "best" : how, audio: how === "sound", dest: "r2" }) }); jobs = jobs.map((x) => x === stand ? j : x); if (j.status === "done") await loadItems(); draw(); pace(); }
  catch (err) { jobs = jobs.filter((x) => x !== stand); draw(); url.value = link; go.disabled = false; say(err.message); }
});
// A link pasted anywhere on the page is a link for Siphon.
document.addEventListener("paste", (e) => { if (e.target.closest && e.target.closest("input")) return; const l = asLink(e.clipboardData.getData("text")); if (l) { url.value = l; go.disabled = false; $("#paste").requestSubmit(); } });
document.addEventListener("dragover", (e) => { if ([].includes.call(e.dataTransfer.types, "text/uri-list")) e.preventDefault(); });
document.addEventListener("drop", (e) => { const l = asLink(e.dataTransfer.getData("text/uri-list") || ""); if (l) { e.preventDefault(); url.value = l; $("#paste").requestSubmit(); } });

const find = $("#find");
let wait = 0;
$("#seek").addEventListener("click", () => { const on = find.hidden; find.hidden = !on; url.hidden = go.hidden = on; $("#seek").setAttribute("aria-pressed", on); if (on) find.focus(); else if (query) { query = find.value = ""; loadItems(); } });
find.addEventListener("input", () => { clearTimeout(wait); wait = setTimeout(() => { query = find.value.trim(); loadItems(); }, 220); });
find.addEventListener("keydown", (e) => { if (e.key === "Enter") e.preventDefault(); if (e.key === "Escape") $("#seek").click(); });

wall.addEventListener("click", async (e) => {
  const b = e.target.closest("[data-do]"), t = e.target.closest(".tile");
  if (b) {
    const id = t.dataset.job;
    try { if (b.dataset.do === "again") await api("/api/v1/jobs/" + id + "/retry", { method: "POST" }); else await api("/api/v1/jobs/" + id, { method: "DELETE" }); await loadJobs(); } catch (x) { say(x.message); }
  } else if (t && t.dataset.id) show(t.dataset.id, t);
});

const view = $("#view"), stage = $("#stage");
let seen = -1;
const move = (f) => document.startViewTransition && !matchMedia("(prefers-reduced-motion:reduce)").matches ? document.startViewTransition(f) : (f(), { finished: Promise.resolve() });
function fill(i) {
  seen = i; const it = items[i], k = kindOf(it), u = file(it);
  view.className = k; $("#name").textContent = name(it);
  stage.innerHTML = k === "picture" ? '<img alt="' + esc(name(it)) + '" src="' + u + '">' : k === "video" ? '<video controls autoplay playsinline src="' + u + '"></video>' : k === "sound" ? '<div class="big">' + icon("sound") + '<audio controls autoplay src="' + u + '"></audio></div>' : it.mime === "application/pdf" ? '<iframe class="sheet" title="' + esc(name(it)) + '" src="' + u + '"></iframe>' : '<div class="big">' + icon("file") + esc(ext(it.name)) + "</div>";
  $("#save").href = u + "?download=1"; $("#from").hidden = !/^https?:/.test(it.sourceUrl || ""); $("#from").href = it.sourceUrl || "#";
  $("#from").textContent = "From " + host(it.sourceUrl); $("#size").textContent = size(it.size); keep();
  $("#prev").hidden = i === 0; $("#next").hidden = i === items.length - 1;
}
function show(id, t) {
  const i = items.findIndex((x) => x.id === id), face = $("img,video", t);
  if (face) face.style.viewTransitionName = "face";
  move(() => { if (face) face.style.viewTransitionName = ""; fill(i); view.showModal(); });
}
function shut() {
  const it = items[seen], t = it && wall.querySelector('[data-id="' + CSS.escape(it.id) + '"]'), face = t && $("img,video", t);
  if (t) t.scrollIntoView({ block: "nearest" });
  const m = move(() => { stage.innerHTML = ""; view.close(); if (face) face.style.viewTransitionName = "face"; });
  m.finished.finally(() => { if (face) face.style.viewTransitionName = ""; if (t) t.focus({ preventScroll: true }); });
}
const step = (n) => { if (items[seen + n]) fill(seen + n); if (seen > items.length - 6) loadItems(true); };
view.addEventListener("cancel", (e) => { e.preventDefault(); shut(); });
$("#shut").onclick = shut; $("#prev").onclick = () => step(-1); $("#next").onclick = () => step(1);
view.addEventListener("keydown", (e) => { if (e.target.closest("video,audio")) return; if (e.key === "ArrowLeft") step(-1); if (e.key === "ArrowRight") step(1); });
stage.addEventListener("click", (e) => { if (!e.target.closest("video,audio,iframe")) view.classList.toggle("bare"); });
let x0 = null;
stage.addEventListener("touchstart", (e) => { x0 = e.touches.length === 1 && !(window.visualViewport && visualViewport.scale > 1) ? [e.touches[0].clientX, e.touches[0].clientY] : null; }, { passive: true });
stage.addEventListener("touchend", (e) => { if (!x0) return; const dx = e.changedTouches[0].clientX - x0[0], dy = e.changedTouches[0].clientY - x0[1]; if (Math.abs(dx) > 60 && Math.abs(dx) > 2 * Math.abs(dy)) step(dx < 0 ? 1 : -1); else if (dy > 110 && dy > 2 * Math.abs(dx)) shut(); }, { passive: true });
const del = $("#del");
const keep = () => { del.textContent = "Delete"; del.classList.remove("ask"); };
del.addEventListener("blur", keep);
del.onclick = async () => {
  if (!del.classList.contains("ask")) { del.classList.add("ask"); del.textContent = "Delete for good?"; return; }
  const it = items[seen];
  try { await api("/api/vault/items/" + it.id, { method: "DELETE" }); items.splice(seen, 1); drawn = ""; draw(); if (items.length) fill(Math.min(seen, items.length - 1)); else shut(); } catch (e) { keep(); $("#name").textContent = e.message; }
};

const phones = $("#phones");
const since = (s) => { const d = day(time(s)); return /^(Today|Yesterday)$/.test(d) ? d.toLowerCase() : "on " + d; };
async function devices() {
  const l = (await api("/api/devices")).filter((d) => !d.revoked_at);
  $("#list").innerHTML = l.map((d) => '<div class="dev"><div><strong>' + esc(d.name) + "</strong><small>" + (d.last_seen ? "Here " + since(d.last_seen) : "Added " + since(d.created_at)) + '</small></div><button class="soft" data-dev="' + esc(d.id) + '">Remove</button></div>').join("");
}
$("#devs").onclick = $("#join").onclick = () => { $("#code").hidden = true; $("#add").hidden = false; phones.showModal(); devices().catch(() => {}); };
$("#done").onclick = () => phones.close();
phones.addEventListener("click", (e) => { if (e.target === phones) phones.close(); });
$("#add").onclick = async () => { try { const r = await api("/api/pair/code", { method: "POST" }); $("#code").innerHTML = r.code.replace("-", "").split("").map((c) => "<b>" + esc(c) + "</b>").join(""); $("#code").setAttribute("aria-label", "Code " + r.code.split("").join(" ")); $("#code").hidden = false; $("#add").hidden = true; $("#hint").textContent = "Type this in Siphon on the phone: Connections, then your hub. It works for ten minutes."; } catch (e) { $("#hint").textContent = e.message; } };
$("#list").addEventListener("click", async (e) => { const b = e.target.closest("[data-dev]"); if (!b) return; if (!b.classList.contains("ask")) { b.classList.add("ask"); b.textContent = "Remove it?"; return; } await api("/api/devices/" + b.dataset.dev, { method: "DELETE" }).catch(() => {}); devices(); });

Promise.all([loadJobs().catch(() => {}), loadItems()]);
`;
