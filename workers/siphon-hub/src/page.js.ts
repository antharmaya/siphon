/** What the page does. Plain JavaScript, sent as it is: no framework, nothing fetched from anywhere else. */
export const JS = String.raw`
"use strict";
const $ = (s, at) => (at || document).querySelector(s);
const I = /*ICONS*/;
const icon = (n) => '<svg class="i" viewBox="0 0 256 256" aria-hidden="true"><path d="' + I[n] + '"/></svg>';
const esc = (s) => String(s == null ? "" : s).replace(/[&<>"']/g, (c) => "&#" + c.charCodeAt(0) + ";");
const size = (b) => !b ? "" : b < 1048576 ? Math.max(1, Math.round(b / 1024)) + " KB" : b < 1073741824 ? (b / 1048576).toFixed(b < 1e7 ? 1 : 0) + " MB" : (b / 1073741824).toFixed(1) + " GB";
const host = (u) => { try { return new URL(u).hostname.replace(/^(www|m)\./, ""); } catch { return ""; } };
const time = (s) => new Date(/Z|[+]\d\d:/.test(s) ? s : s + "Z");
// The label a file came with isn't always right, so its name counts too: a song that was only called "a file" is still a song.
const kindOf = (it) => { const m = it.mime || "", n = it.name || ""; return m.startsWith("image/") && !m.includes("svg") ? "picture" : m.startsWith("audio/") || /\.(mp3|m4a|m4b|aac|opus|ogg|oga|flac|wav|weba|mka)$/i.test(n) ? "sound" : m.startsWith("video/") || /\.(mp4|m4v|mov|webm|mkv)$/i.test(n) ? "video" : "file"; };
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
  if (/not a (ro)?bot|unusual traffic|captcha/i.test(e)) return "The site isn't sure our server is a person and holds this back. Siphon on your phone usually gets it, with no sign-in.";
  if (/sign.?in|log.?in|cookies|private (video|post|account)|members.only|\\bage\\b/i.test(e)) return "This one is only shown to people who are signed in. Siphon on your phone can use your own sign-in.";
  if (/DRM|widevine|protected/i.test(e)) return "This one only plays in the site's own player.";
  if (/unsupported url|no video|no media|nothing/i.test(e)) return "Nothing to save showed up there. The link to the post itself often works better than the page around it.";
  if (/404|410|removed|deleted|unavailable|not available/i.test(e)) return "It isn't there any more, or not shown in this part of the world.";
  if (/403|429|bot|captcha|cloudflare/i.test(e)) return "The site turned our server away. Siphon on your phone usually gets through.";
  if (/timed? ?out|network|connect/i.test(e)) return "The site took too long. It often works the second time.";
  return "That didn't work this time.";
}
const RINGS = '<svg class="rings" viewBox="0 0 92 92" aria-hidden="true"><defs><linearGradient id="ga" x2="1"><stop stop-color="#dcf763"/><stop offset=".5" stop-color="#1a9fe8"/><stop offset="1" stop-color="#4338e8"/></linearGradient><linearGradient id="gb" x2="1"><stop stop-color="#35dba6"/><stop offset="1" stop-color="#262d3b"/></linearGradient></defs><g><circle cx="46" cy="46" r="42" stroke="url(#ga)"/></g><g style="animation-direction:reverse;animation-duration:3.3s"><circle cx="46" cy="46" r="33" stroke="url(#gb)"/></g></svg>';

/** The link can't give the file itself: why, in a line, and where the same thing is. Nothing comes until one is tapped.
    What our server isn't given there, a tap opens instead; a phone at home can get it. */
function points(j, title) {
  const here = j.found.some((f) => f.here), rows = j.found.map((f, i) => {
    const said = "<b>" + esc(f.title || title) + "</b><small>" + esc([f.by, whereTo(f.url), f.seconds ? clocked(f.seconds) : "", f.official ? "the artist's own" : ""].filter(Boolean).join(", ")) + "</small>";
    return f.here ? '<button data-do="from" data-n="' + i + '">' + said + icon("save") + "</button>" : '<button data-do="phone" data-n="' + i + '">' + said + icon("phone") + "</button>";
  }).join(""), many = j.found[0].url === "best", they = many ? "They are" : "It is";
  return '<article class="tile failed points" data-job="' + esc(j.id) + '"><h3>' + esc(title) + "</h3><p>" + esc(j.error) + " " + (here ? they + " open here too:" : they + " open elsewhere too, but not to our server. Your phone can get " + (many ? "them:" : "it. Tap the one you want:")) + "</p>" + (rows ? "<section>" + rows + "</section>" : "") + '<button class="round" data-do="drop" aria-label="Clear">' + icon("x") + "</button></article>";
}
/** The address a row leads to, as it is written: the person should see where they go. */
const whereTo = (u) => { try { return new URL(u).hostname.replace(/^www\./, ""); } catch { return ""; } };
const clocked = (s) => Math.floor(s / 60) + ":" + String(Math.round(s % 60)).padStart(2, "0");

/* The person's own phone does the fetching. On the phone itself its Siphon opens at once; from anywhere else the link waits for it. */
const ANDROID = /Android/i.test(navigator.userAgent);
const inApp = (link) => "intent://get?u=" + encodeURIComponent(link) + "#Intent;scheme=siphon;package=com.antharmaya.siphon;S.browser_fallback_url=" + encodeURIComponent(location.origin + "/#no-app") + ";end";
async function toPhone(link, more) {
  if (ANDROID) { location.href = inApp(link); return null; }
  const paired = (await api("/api/devices")).some((d) => !d.revoked_at);
  if (!paired) { $("#devs").click(); $("#hint").textContent = "Add your phone first. Then links can go straight to it."; return null; }
  return api("/api/v1/jobs", { method: "POST", body: JSON.stringify(Object.assign({ url: link, dest: "phone" }, more)) });
}
/** Waiting for the phone, arriving on it, or there. */
function onPhone(j, title) {
  const p = j.progress && j.progress.percent != null ? Math.round(j.progress.percent) : null, said = j.status === "done" ? "On your phone" + (j.size ? ", " + size(j.size) : "") : j.status === "held" ? "Waiting for your phone. It looks when Siphon is open, and now and then when it isn't" : p == null ? "Your phone is getting the details" : "Downloading on your phone, " + p + "%";
  return '<article class="tile failed phoned" data-job="' + esc(j.id) + '"><h3>' + esc(title) + '</h3><p class="now">' + esc(said) + "</p><span>" + icon("phone") + '</span><button class="round" data-do="drop" aria-label="Clear">' + icon("x") + "</button></article>";
}

function coming(j) {
  const title = j.title || host(j.url) || "Your link";
  if (j.dest === "phone" && j.status !== "error") return onPhone(j, title);
  if (j.status === "error" && (j.found || []).some((f) => f.url)) return points(j, title);
  if (j.status === "error") return '<article class="tile failed" data-job="' + esc(j.id) + '"><h3>' + esc(title) + "</h3><p>" + esc(why(j.error)) + '</p><div><button class="soft" data-do="again">Try again</button>' + (j.dest === "phone" ? "" : '<button class="soft" data-do="phone">Download on my phone</button>') + '<a class="soft" style="line-height:48px;text-decoration:none" href="' + esc(/^https?:/.test(j.url) ? j.url : "#") + '" target="_blank" rel="noopener noreferrer">Open the page</a></div><button class="round" data-do="drop" aria-label="Clear">' + icon("x") + "</button></article>";
  const p = j.progress && j.progress.percent != null ? Math.max(0, Math.min(100, Number(j.progress.percent) || 0)) : null;
  const now = j.status === "paused" ? "Paused" : p == null ? (j.status === "pending" ? "Waiting its turn" : "Getting the details") : "Downloading, " + Math.round(p) + "%";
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
  const live = query ? [] : jobs.filter((j) => j.status !== "done" || (j.dest === "phone" && Date.now() - time(j.finished) < 864e5));
  document.body.classList.toggle("busy", live.some((j) => j.status === "active" || j.status === "pending"));
  // Progress alone moves the colour in the tile that is there: nothing is drawn again.
  const shape = live.map((j) => j.id + j.status + (j.title || "") + (j.progress && j.progress.percent != null)).join() + "|" + items.map((i) => i.id).join() + "|" + query + ready;
  if (shape === drawn) {
    live.forEach((j) => { const t = wall.querySelector('[data-job="' + CSS.escape(j.id) + '"]'); if (t && j.progress && j.progress.percent != null) { const p = Math.round(j.progress.percent); t.style.setProperty("--p", p); t.setAttribute("aria-valuenow", p); $(".now", t).textContent = (j.dest === "phone" ? "Downloading on your phone, " : "Downloading, ") + p + "%"; } });
    return;
  }
  drawn = shape;
  $("#none").hidden = !ready || live.length + items.length > 0 || !!query;
  let html = live.length ? '<h2 class="day">' + (live.some((j) => j.status === "active" || j.status === "pending" || j.status === "held") ? "Downloading" : live.some((j) => j.status === "error") ? "Over to you" : "On your phone") + "</h2>" + '<div class="row">' + live.map(coming).join("") + "</div>" : "";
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
  const busy = jobs.some((j) => j.status === "active" || j.status === "pending" || (j.status === "held" && j.dest === "phone"));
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
  const how = $('input[name="how"]:checked').value, kept = { preset: how === "sound" ? "best" : how, audio: how === "sound" };
  if (mine.getAttribute("aria-pressed") === "true") {
    try { const j = await toPhone(link, kept); if (j) { url.value = ""; go.disabled = true; say(""); jobs.unshift(j); draw(); pace(); } } catch (err) { say(err.message); }
    return;
  }
  const stand = { id: "new" + Date.now(), url: link, status: "active" };
  url.value = ""; go.disabled = true; say("");
  jobs.unshift(stand); draw(); scrollTo({ top: 0, behavior: "smooth" });
  try { const j = await api("/api/v1/jobs", { method: "POST", body: JSON.stringify(Object.assign({ url: link, dest: "r2" }, kept)) }); jobs = jobs.map((x) => x === stand ? j : x); if (j.status === "done") await loadItems(); draw(); pace(); }
  catch (err) { jobs = jobs.filter((x) => x !== stand); draw(); url.value = link; go.disabled = false; say(err.message); }
});
/** Where it goes: here, or straight to the phone. Kept for next time. */
const mine = $("#mine");
const press = (on) => { mine.setAttribute("aria-pressed", on); go.textContent = on ? (ANDROID ? "Open in Siphon" : "Send it") : "Download"; };
press(localStorage.mine === "1"); mine.onclick = () => { const on = mine.getAttribute("aria-pressed") !== "true"; localStorage.mine = on ? "1" : ""; press(on); };
if (location.hash === "#no-app") { say("Siphon isn't on this phone yet"); history.replaceState(null, "", "/"); }
/* What is chosen here is chosen on the phone too, and the other way round: the one chosen last stays. The page is also what an iPhone has. */
const ACCENTS = { lime: "#dcf763", mint: "#4fe3b4", sky: "#6cc5ff", peach: "#ffb38a", violet: "#c0a9ff" };
function follow(shared) {
  const q = shared.quality && shared.quality.v, sound = shared.sound && shared.sound.v === true;
  const pick = $('input[name="how"][value="' + (sound ? "sound" : q === "small" || q === "compat" ? q : "best") + '"]');
  if (pick) {
    pick.checked = true;
    const row = $(".how"), at = pick.closest("label"); // on a phone the row is wider than the screen: what is chosen is in sight
    if (at) row.scrollLeft += at.getBoundingClientRect().left - row.getBoundingClientRect().left - (row.clientWidth - at.offsetWidth) / 2;
  }
  const c = shared.accent && ACCENTS[shared.accent.v]; if (c) document.documentElement.style.setProperty("--accent", c);
}
$(".how").addEventListener("change", (e) => {
  if (e.target.name !== "how") return;
  const at = Date.now(), v = e.target.value, shared = { sound: { v: v === "sound", at } };
  if (v !== "sound") shared.quality = { v, at };
  api("/api/v1/settings", { method: "PATCH", body: JSON.stringify({ shared }) }).catch(() => {});
});
const inStep = () => api("/api/v1/settings").then((s) => follow(s.shared || {})).catch(() => {});
document.addEventListener("visibilitychange", () => { if (!document.hidden) inStep(); });
inStep();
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
    try { if (b.dataset.do === "phone") {
        const j = jobs.find((x) => x.id === id), f = b.dataset.n == null ? null : j.found[+b.dataset.n]; b.disabled = true;
        const sent = await toPhone(f && f.whole ? f.url : j.url, f && !f.whole ? { audio: true, format: "from:" + f.url } : { preset: j.preset, audio: j.audio });
        b.disabled = false; if (sent) await api("/api/v1/jobs/" + id, { method: "DELETE" });
      } else if (b.dataset.do === "from") { const j = jobs.find((x) => x.id === id), f = j.found[+b.dataset.n]; b.disabled = true; await api("/api/v1/jobs", { method: "POST", body: JSON.stringify(f.whole ? { url: f.url, dest: "r2" } : { url: j.url, audio: true, format: "from:" + f.url, dest: "r2" }) }); await api("/api/v1/jobs/" + id, { method: "DELETE" }); }
      else if (b.dataset.do === "again") await api("/api/v1/jobs/" + id + "/retry", { method: "POST" }); else await api("/api/v1/jobs/" + id, { method: "DELETE" }); await loadJobs(); } catch (x) { say(x.message); }
  } else if (t && t.dataset.id) show(t.dataset.id, t);
});

/* The viewer. Its behaviour and its numbers are the app's: ui/app/ViewerScreen.kt, Speed.kt and Zoom.kt. */
const view = $("#view"), stage = $("#stage"), still = matchMedia("(prefers-reduced-motion:reduce)");
const LEAVE = 3200, EDGE = 84, SPEEDS = [2, 30], NORMAL = 10, HELD = 20;
let seen = -1, med = null, idle = 0, loud = 1, speed = NORMAL, held = 0;
const move = (f) => document.startViewTransition && !still.matches ? document.startViewTransition(f) : (f(), { finished: Promise.resolve() });
const stamp = (t) => { t = Math.max(0, Math.floor(t || 0)); const h = Math.floor(t / 3600), m = Math.floor(t / 60) % 60, s = String(t % 60).padStart(2, "0"); return h ? h + ":" + String(m).padStart(2, "0") + ":" + s : m + ":" + s; };
const words = (t) => (t % 10 ? (t / 10).toFixed(1) : t / 10) + "×";
const pacing = () => !$("#pace").hidden;

/** While a video plays the controls leave by themselves; not while someone is choosing something. */
function bars(on) {
  view.classList.toggle("bare", !on); clearTimeout(idle);
  if (on && med && !med.paused && view.classList.contains("video") && !pacing() && !$("#del").classList.contains("ask") && $("#facts").hidden) idle = setTimeout(() => bars(false), LEAVE);
}
const DISC = '<div class="disc"><i></i><i></i><i></i><i></i></div>';
function fill(i) {
  seen = i; const it = items[i], k = kindOf(it), u = file(it);
  if (med) { med.pause(); med.removeAttribute("src"); med.load(); med = null; }
  view.className = k; tempo(false); $("#facts").hidden = true; keep();
  const from = [host(it.sourceUrl) && "From " + host(it.sourceUrl), size(it.size)].filter(Boolean).join(", ");
  view.querySelectorAll(".name").forEach((e) => { e.textContent = name(it); }); view.querySelectorAll(".whence").forEach((e) => { e.textContent = from; });
  stage.innerHTML = k === "picture" ? '<img alt="' + esc(name(it)) + '" src="' + u + '" draggable="false">' : k === "video" ? '<video playsinline src="' + u + '"></video>' : k === "sound" ? DISC + '<audio src="' + u + '"></audio>' : it.mime === "application/pdf" ? '<iframe class="sheet" title="' + esc(name(it)) + '" src="' + u + '"></iframe>' : '<div class="big">' + icon("file") + esc(ext(it.name)) + "</div>";
  $("#save").href = u + "?download=1"; $("#facts").innerHTML = "<p>" + esc(it.name) + "</p><p>Here since " + esc(day(time(it.createdAt)).replace(/^(Today|Yesterday)/, (w) => w.toLowerCase())) + "</p>" + (/^https?:/.test(it.sourceUrl || "") ? '<a href="' + esc(it.sourceUrl) + '" target="_blank" rel="noopener noreferrer">Open where it came from</a>' : "");
  $("#prev").hidden = i === 0; $("#next").hidden = i === items.length - 1;
  const plays = k === "video" || k === "sound"; $("#plays").hidden = !plays; $("#rate").hidden = !plays; $("#full").hidden = k !== "video";
  zoom = { s: 1, x: 0, y: 0 }; placed(); film.of = null;
  if (plays) {
    med = $("video,audio", stage); med.volume = loud; med.preservesPitch = true; med.defaultPlaybackRate = med.playbackRate = speed / 10;
    for (const e of ["play", "pause", "timeupdate", "durationchange", "volumechange", "ended"]) med.addEventListener(e, () => { paint(); if (e === "play") bars(true); if (e === "ended" || e === "pause") bars(true); });
    // A "video" without a picture is a song.
    med.addEventListener("loadedmetadata", () => { if (med && k === "video" && !med.videoWidth) { view.classList.replace("video", "sound"); $("#full").hidden = true; stage.insertAdjacentHTML("afterbegin", DISC); bars(true); } });
    med.addEventListener("error", () => { if (!med || !view.open) return; $("#plays").hidden = $("#rate").hidden = $("#full").hidden = true; tempo(false); view.classList.add("broken"); view.querySelectorAll(".whence").forEach((e) => { e.textContent = "This browser can't play this one. Save it, and it opens with your own player."; }); });
    med.play().catch(() => {}); paint();
  }
  bars(true);
}
function show(id, t) {
  const i = items.findIndex((x) => x.id === id), face = $("img,video", t);
  if (face) face.style.viewTransitionName = "face";
  move(() => { if (face) face.style.viewTransitionName = ""; fill(i); view.showModal(); });
}
function shut() {
  if (document.fullscreenElement) document.exitFullscreen();
  const it = items[seen], t = it && wall.querySelector('[data-id="' + CSS.escape(it.id) + '"]'), face = t && $("img,video", t);
  if (t) t.scrollIntoView({ block: "nearest" });
  const m = move(() => { if (med) med.pause(); med = null; tempo(false); stage.innerHTML = ""; view.close(); if (face) face.style.viewTransitionName = "face"; });
  m.finished.finally(() => { if (face) face.style.viewTransitionName = ""; if (t) t.focus({ preventScroll: true }); });
}
/** To the one before (-1) or after (1); false when there is none. */
const turn = (n) => { if (!items[seen + n] || document.fullscreenElement) return false; fill(seen + n); if (seen > items.length - 6) loadItems(true); return true; };

/* Play, ten seconds either way, a line to draw along. */
const line = $("#line");
let drawing = false;
function paint() {
  if (!med) return;
  const d = med.duration || 0, p = d ? med.currentTime / d : 0;
  $("#play").innerHTML = icon(med.paused ? "play" : "pause"); $("#play").setAttribute("aria-label", med.paused ? "Play" : "Pause");
  if (!drawing) { line.style.setProperty("--p", p); line.setAttribute("aria-valuenow", Math.round(p * 100)); line.setAttribute("aria-valuetext", stamp(med.currentTime) + " of " + stamp(d)); $("#now").textContent = stamp(med.currentTime); }
  $("#all").textContent = stamp(d);
  $("#hush").innerHTML = icon(med.muted || !med.volume ? "mute" : "loud"); $("#hush").setAttribute("aria-label", med.muted ? "Sound on" : "Sound off"); $("#loud").style.setProperty("--v", med.muted ? 0 : med.volume);
  view.classList.toggle("still", med.paused);
}
const toggle = () => { if (!med) return; if (med.ended) med.currentTime = 0; if (med.paused) med.play(); else med.pause(); };
let jumped = null, told = 0;
function jump(way) {
  if (!med) return;
  med.currentTime = Math.max(0, Math.min(med.duration || 0, med.currentTime + way * 10));
  jumped = { way, times: (jumped && jumped.way === way ? jumped.times : 0) + 1 };
  const j = $("#jumped"); j.className = "pill side" + (way > 0 ? " r" : ""); j.innerHTML = icon(way > 0 ? "ahead" : "ago") + jumped.times * 10 + " s"; j.hidden = false;
  clearTimeout(told); told = setTimeout(() => { jumped = null; j.hidden = true; }, 700); paint();
}
const along = (e) => { const r = line.getBoundingClientRect(); return Math.max(0, Math.min(1, (e.clientX - r.left) / r.width)); };
const drag = (e) => { const p = along(e); line.style.setProperty("--p", p); $("#now").textContent = stamp(p * (med.duration || 0)); med.currentTime = p * (med.duration || 0); };
line.addEventListener("pointerdown", (e) => { if (!med) return; drawing = true; line.setPointerCapture(e.pointerId); drag(e); clearTimeout(idle); });
line.addEventListener("pointermove", (e) => { if (drawing) drag(e); });
line.addEventListener("pointerup", () => { drawing = false; bars(true); });
line.addEventListener("keydown", (e) => { if (e.key === "ArrowLeft" || e.key === "ArrowRight") { e.stopPropagation(); e.preventDefault(); med.currentTime += e.key === "ArrowLeft" ? -5 : 5; } });
$("#play").onclick = toggle; $("#ago").onclick = () => jump(-1); $("#ahead").onclick = () => jump(1);
const lo = $("#loud"); let louder = false;
const setLoud = (e) => { const r = lo.getBoundingClientRect(); loud = Math.max(0, Math.min(1, (e.clientX - r.left) / r.width)); med.muted = false; med.volume = loud; };
lo.addEventListener("pointerdown", (e) => { louder = true; lo.setPointerCapture(e.pointerId); setLoud(e); }); lo.addEventListener("pointermove", (e) => { if (louder) setLoud(e); }); lo.addEventListener("pointerup", () => { louder = false; });
$("#hush").onclick = () => { med.muted = !med.muted; };
const full = () => { if (document.fullscreenElement) document.exitFullscreen(); else view.requestFullscreen().catch(() => {}); };
document.addEventListener("fullscreenchange", () => { const on = !!document.fullscreenElement; view.classList.toggle("full", on); $("#full").innerHTML = icon(on ? "small" : "big"); $("#full").setAttribute("aria-label", on ? "Leave full screen" : "Fill the screen"); });
$("#full").onclick = () => { if (zoom.s > 1) closer(1); else full(); };

/* Speed: a wheel, or the film itself. Every tenth from 0.2 to 3; it always comes to rest on one. */
const dial = $("#dial"), strip = $("#strip");
const mix = (a, b, k) => "rgb(" + [16, 8, 0].map((s) => Math.round(((a >> s) & 255) * (1 - k) + ((b >> s) & 255) * k)).join() + ")";
const LAGOON = [0xdcf763, 0x35dba6, 0x1a9fe8, 0x4338e8];
const tint = (t) => { const k = Math.max(0, Math.min(1, (t - SPEEDS[0]) / (SPEEDS[1] - SPEEDS[0]))) * 3, i = Math.min(2, Math.floor(k)); return mix(LAGOON[3 - i], LAGOON[2 - i], k - i); };
let at = NORMAL, going = 0;
function setSpeed(t) { t = Math.max(SPEEDS[0], Math.min(SPEEDS[1], Math.round(t))); if (t !== speed) { speed = t; if (navigator.vibrate) navigator.vibrate(t % 10 ? 4 : 10); } if (med) med.playbackRate = (held || speed) / 10; $("#says").textContent = words(speed); $("#rate").textContent = words(speed); $("#rate").classList.toggle("on", speed !== NORMAL || pacing()); $("#usual").disabled = speed === NORMAL; dial.setAttribute("aria-valuetext", words(speed)); dial.setAttribute("aria-valuenow", speed / 10); }
function canvas(c) { const w = c.clientWidth, h = c.clientHeight, q = devicePixelRatio || 1; if (c.width !== Math.round(w * q)) { c.width = Math.round(w * q); c.height = Math.round(h * q); } const g = c.getContext("2d"); g.setTransform(q, 0, 0, q, 0, 0); g.clearRect(0, 0, w, h); return [g, w, h]; }
function wheel() {
  const [g, w] = canvas(dial), ROLL = 24, DEG = 3.1 * Math.PI / 180, round = ROLL / DEG, cx = w / 2, cy = round + 6; g.lineCap = "round"; g.textAlign = "center"; g.textBaseline = "middle"; g.font = "600 15px system-ui,sans-serif";
  for (let t = SPEEDS[0]; t <= SPEEDS[1]; t++) {
    const a = (t - at) * DEG, close = 1 - Math.abs(a) / (46 * Math.PI / 180); if (close <= 0) continue;
    const x = Math.sin(a), y = -Math.cos(a), long = t % 10 === 0 ? 34 : t % 5 === 0 ? 25 : 17;
    g.globalAlpha = 0.16 + 0.84 * close; g.strokeStyle = tint(t); g.lineWidth = t % 10 ? 2.5 : 4; g.beginPath(); g.moveTo(cx + x * round, cy + y * round); g.lineTo(cx + x * (round - long), cy + y * (round - long)); g.stroke();
    if (t % 10 === 0) { g.globalAlpha = close; g.fillStyle = "#f1f3f5"; g.fillText(words(t), cx + x * (round - 54), cy + y * (round - 54)); }
  }
  g.globalAlpha = 1; g.strokeStyle = "#f1f3f5"; g.lineWidth = 5; g.beginPath(); g.moveTo(cx, 3); g.lineTo(cx, 46); g.stroke();
}
/** Rolls to a tenth with the app's spring: damping .78, stiffness 260. */
function rest(to, v) {
  to = Math.max(SPEEDS[0], Math.min(SPEEDS[1], Math.round(to))); cancelAnimationFrame(going); let last = 0; v = v || 0;
  if (still.matches) { at = to; setSpeed(at); wheel(); return; }
  going = requestAnimationFrame(function f(now) { const dt = Math.min(0.032, last ? (now - last) / 1000 : 0.016); last = now; for (let i = 0; i < 4; i++) { v += (-260 * (at - to) - 2 * 0.78 * Math.sqrt(260) * v) * dt / 4; at += v * dt / 4; } setSpeed(at); if (!wheelHidden()) wheel(); if (Math.abs(at - to) > 0.004 || Math.abs(v) > 0.02) going = requestAnimationFrame(f); else { at = to; if (!wheelHidden()) wheel(); } });
}
const wheelHidden = () => dial.hidden;
/** [each]: how many pixels a tenth is, and which way is faster. */
function rolls(el, each) {
  let from = null, trail = [];
  el.addEventListener("pointerdown", (e) => { cancelAnimationFrame(going); from = { x: e.clientX, at, moved: false }; trail = [[e.timeStamp, e.clientX]]; el.setPointerCapture(e.pointerId); });
  el.addEventListener("pointermove", (e) => {
    if (!from) return; const dx = e.clientX - from.x; if (Math.abs(dx) > 4) from.moved = true; if (!from.moved) return;
    trail.push([e.timeStamp, e.clientX]); trail = trail.slice(-5); const to = from.at + dx / each, [lowest, most] = SPEEDS;
    // Past either end it gives a little, so the end can be felt.
    at = to < lowest ? lowest - Math.min(0.8, (lowest - to) * 0.2) : to > most ? most + Math.min(0.8, (to - most) * 0.2) : to; setSpeed(at); if (!dial.hidden) wheel();
  });
  el.addEventListener("pointerup", (e) => {
    if (!from) return; const f = from; from = null;
    if (!f.moved) { const r = el.getBoundingClientRect(); if (el === dial) rest(at + (e.clientX - r.left - r.width / 2) / 24); return; }
    // A flick carries it on; held still before letting go, it stays where it is.
    const [t0, a0] = trail[0], [t1, a1] = trail[trail.length - 1], fast = e.timeStamp - t1 < 90 && t1 > t0 ? (a1 - a0) / (t1 - t0) * 1000 : 0; rest(at + fast / each * 0.16);
  });
  el.addEventListener("wheel", (e) => { e.preventDefault(); rest(Math.round(speed) + (e.deltaY > 0 || e.deltaX > 0 ? 1 : -1)); }, { passive: false });
}
rolls(dial, -24); rolls(strip, 22);
dial.addEventListener("keydown", (e) => { const n = { ArrowLeft: -1, ArrowDown: -1, ArrowRight: 1, ArrowUp: 1 }[e.key]; if (n) { e.preventDefault(); e.stopPropagation(); rest(speed + n); } });

/* The film: the video's own frames run past at the pace they are played; closer together is faster. */
const film = { of: null, shots: [], gone: 0, run: 0 };
async function shots() {
  if (film.of === seen || !med || med.tagName !== "VIDEO") return; film.of = seen; film.shots = [];
  const me = seen, v = document.createElement("video"); v.muted = true; v.preload = "auto"; v.src = med.src;
  try {
    await new Promise((ok, no) => { v.onloadeddata = ok; v.onerror = no; });
    for (let n = 0; n < 6 && film.of === me; n++) { v.currentTime = v.duration * (2 * n + 1) / 12; await new Promise((ok) => { v.onseeked = ok; }); const c = document.createElement("canvas"); c.height = 208; c.width = Math.round(208 * v.videoWidth / v.videoHeight); c.getContext("2d").drawImage(v, 0, 0, c.width, c.height); film.shots.push(c); }
  } catch {} finally { v.removeAttribute("src"); v.load(); }
}
function reel(now) {
  if (strip.hidden || !pacing()) { film.run = 0; return; }
  if (film.run && !still.matches) film.gone += Math.min(0.05, (now - film.run) / 1000) * at / 10 * 0.9; film.run = now;
  const [g, w, h] = canvas(strip), wide = Math.max(30, Math.min(230, 118 * NORMAL / at)), step = wide + 5, run = film.gone % 6;
  for (let n = 0; n < 30; n++) {
    const x = w / 2 + (n - 15 - run + 3) * step - wide / 2; if (x >= w || x <= -wide) continue;
    g.save(); g.beginPath(); g.roundRect(x, 0, wide, h, 12); g.clip(); const c = film.shots[n % 6];
    if (c) { const k = Math.max(wide / c.width, h / c.height); g.drawImage(c, x + (wide - c.width * k) / 2, (h - c.height * k) / 2, c.width * k, c.height * k); } else { g.fillStyle = mix(0x0a0d14, LAGOON[n % 4], 0.5); g.fillRect(x, 0, wide, h); }
    g.restore();
  }
  requestAnimationFrame(reel);
}
/** The wheel takes the place of what was there, and gives it back. */
function tempo(on) {
  $("#pace").hidden = !on; $("#deck").classList.toggle("pacing", on); setSpeed(speed); $("#rate").setAttribute("aria-label", "Speed, " + words(speed) + (on ? ". Close" : ". Change it"));
  if (on) { at = speed; swap(localStorage.pace === "film"); bars(true); } else if (view.open) bars(true);
}
function swap(toFilm) { dial.hidden = toFilm; strip.hidden = !toFilm; $("#swap").innerHTML = icon(toFilm ? "gauge" : "film"); $("#swap").setAttribute("aria-label", toFilm ? "Use the wheel instead" : "Use the film instead"); if (toFilm) { shots(); film.run = 0; requestAnimationFrame(reel); } else wheel(); }
$("#swap").onclick = () => { localStorage.pace = dial.hidden ? "wheel" : "film"; swap(!dial.hidden); };
$("#rate").onclick = () => tempo(!pacing()); $("#usual").onclick = () => rest(NORMAL);

/* Closer: pictures and videos both. Pinch, the mouse's wheel, or two taps in the middle. */
let zoom = { s: 1, x: 0, y: 0 }, pan = null;
const placed = () => { const m = $("img,video", stage); if (m) { m.style.transform = zoom.s === 1 ? "" : "translate(" + zoom.x + "px," + zoom.y + "px) scale(" + zoom.s + ")"; } view.classList.toggle("near", zoom.s > 1); if ($("video", stage)) $("#full").innerHTML = icon(zoom.s > 1 || document.fullscreenElement ? "small" : "big"); $("#full").hidden = !(zoom.s > 1 || $("video", stage)); };
function within() {
  const m = $("img,video", stage); if (!m) return; const w = stage.clientWidth, h = stage.clientHeight, r = (m.naturalWidth || m.videoWidth || w) / (m.naturalHeight || m.videoHeight || h), fw = Math.min(w, h * r), fh = Math.min(h, w / r), rx = Math.max(0, (fw * zoom.s - w) / 2), ry = Math.max(0, (fh * zoom.s - h) / 2);
  zoom.x = Math.max(-rx, Math.min(rx, zoom.x)); zoom.y = Math.max(-ry, Math.min(ry, zoom.y));
}
function closer(s, e, soft) {
  s = Math.max(1, Math.min(6, s)); const r = stage.getBoundingClientRect(), px = e ? e.clientX - r.left - r.width / 2 : 0, py = e ? e.clientY - r.top - r.height / 2 : 0, k = s / zoom.s, m = $("img,video", stage);
  zoom = s === 1 ? { s: 1, x: 0, y: 0 } : { s, x: px - (px - zoom.x) * k, y: py - (py - zoom.y) * k }; within();
  if (m) m.style.transition = soft === false ? "" : "transform .3s cubic-bezier(.2,.8,.2,1)"; placed();
}
stage.addEventListener("wheel", (e) => { if (!$("img,video", stage)) return; e.preventDefault(); closer(zoom.s * Math.exp(-e.deltaY * (e.ctrlKey ? 0.012 : 0.0022)), e, false); }, { passive: false });

/* Touching the picture. A tap never stops it: it shows or hides what is around it. */
const fingers = new Map(); let tap = 0, down = null, holding = 0, apart = 0;
stage.addEventListener("pointerdown", (e) => {
  if (e.button || e.target.closest("iframe")) return;
  fingers.set(e.pointerId, e); down = { x: e.clientX, y: e.clientY, moved: false, zx: zoom.x, zy: zoom.y }; stage.setPointerCapture(e.pointerId); clearTimeout(holding);
  if (fingers.size === 2) { const [a, b] = [...fingers.values()]; apart = Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY); down.moved = true; }
  else if (view.classList.contains("video") && med && !med.paused) holding = setTimeout(() => { if (down && !down.moved) { held = HELD; setSpeed(speed); hold(); } }, 400);
});
function hold() { const h = $("#held"); h.hidden = !held; h.innerHTML = "<b>" + words(held || NORMAL) + "</b> while you hold"; view.classList.toggle("holding", !!held); }
stage.addEventListener("pointermove", (e) => {
  if (!fingers.has(e.pointerId) || !down) return; fingers.set(e.pointerId, e); const dx = e.clientX - down.x, dy = e.clientY - down.y;
  if (held) { const v = Math.max(SPEEDS[0], Math.min(SPEEDS[1], HELD + Math.trunc(dx / 22))); if (v !== held) { held = v; setSpeed(speed); hold(); } return; }
  if (fingers.size === 2) { const [a, b] = [...fingers.values()], now = Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY); closer(zoom.s * now / apart, { clientX: (a.clientX + b.clientX) / 2, clientY: (a.clientY + b.clientY) / 2 }, false); apart = now; return; }
  if (Math.hypot(dx, dy) > 8) { down.moved = true; clearTimeout(holding); }
  if (down.moved && zoom.s > 1) { zoom.x = down.zx + dx; zoom.y = down.zy + dy; within(); const m = $("img,video", stage); m.style.transition = ""; placed(); }
  else if (down.moved && e.pointerType !== "mouse" && dy > 0 && dy > Math.abs(dx)) { const k = Math.min(1, dy / 900); stage.style.transform = "translateY(" + dy + "px) scale(" + (1 - k * 0.34) + ")"; view.style.background = "rgba(0,0,0," + (1 - k * 0.9) + ")"; view.classList.add("bare"); }
});
function lift(e) {
  if (!fingers.delete(e.pointerId) || !down) return; clearTimeout(holding); const d = down, dx = e.clientX - d.x, dy = e.clientY - d.y; if (fingers.size) return; down = null; stage.style.transform = view.style.background = "";
  if (held) { held = 0; setSpeed(speed); hold(); return; }
  if (d.moved) { if (zoom.s === 1 && e.pointerType !== "mouse") { if (dy > 130 && dy > Math.abs(dx)) shut(); else if (Math.abs(dx) > 60 && Math.abs(dx) > 2 * Math.abs(dy)) turn(dx < 0 ? 1 : -1); else bars(true); } return; }
  const w = stage.clientWidth, rim = Math.min(w * 0.17, EDGE), x = e.clientX;
  if (tap) { clearTimeout(tap); tap = 0; if (med && zoom.s === 1 && (x < w / 3 || x > w * 2 / 3)) jump(x < w / 3 ? -1 : 1); else closer(zoom.s > 1 ? 1 : 2.4, e); return; }
  tap = setTimeout(() => { tap = 0; const way = x < rim ? -1 : x > w - rim ? 1 : 0; if (pacing()) tempo(false); else if (!way || zoom.s > 1 || !turn(way)) bars(view.classList.contains("bare")); }, 260);
}
stage.addEventListener("pointerup", lift); stage.addEventListener("pointercancel", lift);
let mouse = [0, 0];
view.addEventListener("pointermove", (e) => { if (e.pointerType !== "mouse" || held || Math.hypot(e.clientX - mouse[0], e.clientY - mouse[1]) < 3) return; mouse = [e.clientX, e.clientY]; bars(true); });
view.addEventListener("cancel", (e) => { e.preventDefault(); if (pacing()) tempo(false); else if (zoom.s > 1) closer(1); else shut(); });
$("#shut").onclick = () => { if (document.fullscreenElement) document.exitFullscreen(); else shut(); }; $("#prev").onclick = () => turn(-1); $("#next").onclick = () => turn(1);
$("#info").onclick = () => { $("#facts").hidden = !$("#facts").hidden; bars(true); };
view.addEventListener("keydown", (e) => {
  if (e.ctrlKey || e.metaKey || e.altKey) return; const k = e.key;
  if (k === " " && !e.target.closest("button,a")) { e.preventDefault(); toggle(); }
  else if (k === "ArrowLeft" || k === "ArrowRight") { const n = k === "ArrowLeft" ? -1 : 1; if (med && !e.shiftKey) jump(n); else turn(n); }
  else if (k === "PageUp" || k === "PageDown") turn(k === "PageUp" ? -1 : 1);
  else if (k === "f" && med) full(); else if (k === "m" && med) med.muted = !med.muted; else if ((k === ">" || k === "<") && med) rest(speed + (k === ">" ? 1 : -1)); else return;
  bars(true);
});
const del = $("#del");
const keep = () => { del.classList.remove("ask"); $("span", del).textContent = "Delete"; };
del.addEventListener("blur", keep);
del.onclick = async () => {
  if (!del.classList.contains("ask")) { del.classList.add("ask"); $("span", del).textContent = "Really?"; bars(true); return; }
  const it = items[seen];
  try { await api("/api/vault/items/" + it.id, { method: "DELETE" }); items.splice(seen, 1); drawn = ""; draw(); if (items.length) fill(Math.min(seen, items.length - 1)); else shut(); } catch (e) { keep(); view.querySelectorAll(".whence").forEach((x) => { x.textContent = e.message; }); }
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
