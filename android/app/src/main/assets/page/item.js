((want) => {
  // On the page of one thing: where the thing itself is ("media"), or press what brings it ("press").
  // The desktop and the phone run this same file.
  const web = (u) => (/^https?:/.test(u || "") ? u : ""), seen = (e) => { const r = e.getBoundingClientRect(); return r.width > 1 && r.height > 1 && getComputedStyle(e).visibility !== "hidden"; };
  const FILE = /\.(mp4|m4v|mov|webm|mkv|avi|mp3|m4a|flac|wav|ogg|opus|aac|zip|rar|7z|pdf|epub|apk|iso|m3u8)($|\?)/i;
  if (want === "media") {
    const all = [...document.querySelectorAll("video,audio")].map((m) => [web(m.currentSrc) || web(m.src) || web((m.querySelector("source[src]") || {}).src), (m.duration || 0) * 1e3 + m.clientWidth * m.clientHeight / 1e3]).filter((m) => m[0]);
    if (all.length) return all.sort((a, b) => b[1] - a[1])[0][0];
    // A link that says it is the file; or the only file the page links to at all.
    const files = [...document.querySelectorAll("a[href]")].filter((a) => /^https?:$/.test(a.protocol) && FILE.test(a.pathname));
    const link = files.find((a) => a.hasAttribute("download") || /download|original/i.test(a.innerText)) || (new Set(files.map((a) => a.href)).size === 1 ? files[0] : null);
    return link ? link.href : "";
  }
  if (want === "quiet") { document.querySelectorAll("video,audio").forEach((m) => { m.muted = true; }); return "quiet"; }
  // A player that is still empty: its file is on the way.
  if (want === "waits") return [...document.querySelectorAll("video,audio")].some((m) => !m.currentSrc && !m.src && !m.querySelector("source[src]")) ? "yes" : "no";
  const done = (window.__siphonPressed ||= new Set()), able = [...document.querySelectorAll("a,button,[role=button],input[type=button],input[type=submit]")].filter(seen);
  // Windows a click would open are mostly ads: none opens. One on this same site may be the way to the file, so it is kept for when nothing else came.
  if (!window.__siphonAsked) { window.__siphonAsked = []; try { window.open = (u) => { try { window.__siphonAsked.push(new URL(u, location.href).href); } catch { } return null; }; } catch { } }
  const press = (key, e) => { done.add(key); if (e.target) e.target = "_self"; e.click(); return "pressed " + (web(e.href) || ""); };
  if (!done.has("play")) {
    const player = document.querySelector("video,audio,[class*=player i],[id*=player i],.plyr");
    const play = player && (player.querySelector("[class*=play i]") || able.find((e) => /(^|[^a-z])play([^a-z]|$)/i.test(e.className + " " + e.getAttribute("aria-label"))));
    done.add("play");
    if (play && seen(play)) return press("play", play);
  }
  const SAYS = /^\W*((free|direct|slow|normal|start|click to|get|your)\s+)*download(\s+(now|file|video|image|original|here|link|free))*\W*([\d.,]+\s*[kmgt]?i?b)?\W*$/i;
  const own = window.__siphonAsked.find((u) => !done.has(u) && new URL(u).hostname === location.hostname && /download|file|get/i.test(u));
  if (own) { done.add(own); location.href = own; return "pressed " + own; }
  const get = able.find((e) => !done.has(e) && (SAYS.test((e.innerText || e.value || e.getAttribute("aria-label") || "").trim()) || e.hasAttribute("download")));
  return get ? press(get, get) : "";
})
