// Puts a siphon download button over every <video> on the page, and reports DOM-visible
// media URLs to the background worker so the popup can list them too.
//
// The button sends the PAGE url (not the <video> src) to siphon by default: siphon re-opens
// the page itself and finds the real stream, which is far more robust than a blob:/MSE src
// that only lives in this tab. If the video has a plain http(s) src, that's passed as a hint.
//
// Icons: Google Material Symbols Rounded (Apache-2.0) via bolting/assetstore.

(() => {
  if (window.__siphonContentLoaded) return;
  window.__siphonContentLoaded = true;

  const BTN_CLASS = "siphon-dl-btn";
  const HOLDERS = new WeakMap();
  const ANCHOR_OK = typeof CSS !== "undefined" && CSS.supports?.("anchor-name: --x");
  const POPOVER_ANCHOR_OK = ANCHOR_OK && CSS.supports?.("position-area: block-end");
  const SVG_NS = "http://www.w3.org/2000/svg";
  let anchorSeq = 0;

  const ICON_PATHS = {
    idle: "M11.625 15.513q-.175-.063-.325-.213l-3.6-3.6q-.3-.3-.288-.7t.288-.7q.3-.3.713-.312t.712.287L11 12.15V5q0-.425.288-.712T12 4t.713.288T13 5v7.15l1.875-1.875q.3-.3.713-.288t.712.313q.275.3.288.7t-.288.7l-3.6 3.6q-.15.15-.325.213t-.375.062t-.375-.062M6 20q-.825 0-1.412-.587T4 18v-2q0-.425.288-.712T5 15t.713.288T6 16v2h12v-2q0-.425.288-.712T19 15t.713.288T20 16v2q0 .825-.587 1.413T18 20z",
    resolving: "M9.5 16q-2.725 0-4.612-1.888T3 9.5t1.888-4.612T9.5 3t4.613 1.888T16 9.5q0 1.1-.35 2.075T14.7 13.3l5.6 5.6q.275.275.275.7t-.275.7t-.7.275t-.7-.275l-5.6-5.6q-.75.6-1.725.95T9.5 16m0-2q1.875 0 3.188-1.312T14 9.5t-1.312-3.187T9.5 5T6.313 6.313T5 9.5t1.313 3.188T9.5 14",
    downloading: "M11 16.175V5q0-.425.288-.712T12 4t.713.288T13 5v11.175l4.9-4.9q.3-.3.7-.288t.7.313q.275.3.287.7t-.287.7l-6.6 6.6q-.15.15-.325.213t-.375.062t-.375-.062t-.325-.213l-6.6-6.6q-.275-.275-.275-.687T4.7 11.3q.3-.3.713-.3t.712.3z",
    done: "m9.55 15.15l8.475-8.475q.3-.3.7-.3t.7.3t.3.713t-.3.712l-9.175 9.2q-.3.3-.7.3t-.7-.3L4.55 13q-.3-.3-.288-.712t.313-.713t.713-.3t.712.3z",
    copy: "M9 18q-.825 0-1.412-.587T7 16V4q0-.825.588-1.412T9 2h9q.825 0 1.413.588T20 4v12q0 .825-.587 1.413T18 18zm-4 4q-.825 0-1.412-.587T3 20V7q0-.425.288-.712T4 6t.713.288T5 7v13h10q.425 0 .713.288T16 21t-.288.713T15 22z",
    error: "M12.713 16.713Q13 16.425 13 16t-.288-.712T12 15t-.712.288T11 16t.288.713T12 17t.713-.288m0-4Q13 12.425 13 12V8q0-.425-.288-.712T12 7t-.712.288T11 8v4q0 .425.288.713T12 13t.713-.288M12 22q-2.075 0-3.9-.788t-3.175-2.137T2.788 15.9T2 12t.788-3.9t2.137-3.175T8.1 2.788T12 2t3.9.788t3.175 2.137T21.213 8.1T22 12t-.788 3.9t-2.137 3.175t-3.175 2.138T12 22m0-2q3.35 0 5.675-2.325T20 12t-2.325-5.675T12 4T6.325 6.325T4 12t2.325 5.675T12 20m0-8",
  };

  function makeSvg(d, extraClass) {
    const svg = document.createElementNS(SVG_NS, "svg");
    svg.setAttribute("viewBox", "0 0 24 24");
    svg.setAttribute("class", "siphon-svg " + extraClass);
    const path = document.createElementNS(SVG_NS, "path");
    path.setAttribute("fill", "currentColor");
    path.setAttribute("d", d);
    svg.appendChild(path);
    return svg;
  }

  function usableSrc(v) {
    const s = v.currentSrc || v.src || "";
    if (s && /^https?:/i.test(s)) return s;
    const source = v.querySelector("source[src]");
    const ss = source?.src || "";
    return /^https?:/i.test(ss) ? ss : null;
  }

  function report(v) {
    if (!extAlive()) return;
    const url = usableSrc(v);
    if (url) {
      try { chrome.runtime.sendMessage({ type: "domVideo", url, title: document.title }); } catch {}
    }
  }

  // Tight wrapper around a single media element (never body/html, never a multi-card feed).
  function isTightPlayerBox(p, el, er) {
    if (!p || p === document.body || p === document.documentElement) return false;
    const pr = p.getBoundingClientRect();
    if (pr.width <= 0 || pr.height <= 0) return false;
    if (pr.width < er.width * 0.7 || pr.height < er.height * 0.7) return false;
    if (pr.width > Math.max(er.width * 1.5, er.width + 64)) return false;
    if (pr.height > Math.max(er.height * 1.5, er.height + 64)) return false;
    if (p.querySelectorAll("video").length > 1) return false;
    if (el.tagName === "IMG" && p.querySelectorAll('img[src*="pbs.twimg.com/media/"]').length > 1) return false;
    return true;
  }

  function findPlayerRoot(el) {
    const er = el.getBoundingClientRect();
    let best = el;
    let p = el.parentElement;
    for (let i = 0; i < 5 && p && p !== document.body && p !== document.documentElement; i++, p = p.parentElement) {
      if (isTightPlayerBox(p, el, er)) best = p;
    }
    return best;
  }

  function findMount(el) {
    const er = el.getBoundingClientRect();
    let p = el.parentElement;
    for (let i = 0; i < 5 && p && p !== document.body && p !== document.documentElement; i++, p = p.parentElement) {
      if (p.closest("a")) continue; // never mount interactive <button> inside an <a> link
      if (getComputedStyle(p).position === "static") continue;
      if (isTightPlayerBox(p, el, er)) return p;
    }
    return null;
  }

  function getOpenDialogs() {
    const out = [];
    for (const d of document.querySelectorAll('dialog[open], [role="dialog"], [role="alertdialog"], [aria-modal="true"]')) {
      const cs = getComputedStyle(d);
      if (cs.display === "none" || cs.visibility === "hidden" || parseFloat(cs.opacity) === 0) continue;
      const dr = d.getBoundingClientRect();
      if (dr.width > 16 && dr.height > 16) out.push(d);
    }
    return out;
  }

  function isInPlayer(hit, el, playerRoot) {
    if (!hit) return false;
    if (hit === el || el.contains(hit)) return true;
    if (playerRoot && playerRoot.contains(hit)) return true;
    if (hit.shadowRoot && (hit.shadowRoot.contains(el) || (playerRoot && hit.shadowRoot.contains(playerRoot)))) return true;
    return false;
  }

  function isHolderVisible(h, openDialogs) {
    const { _el: el, _btn: btn, _minW: minW, _minH: minH, _playerRoot: playerRoot } = h;
    if (!document.contains(el)) return false;
    const r = el.getBoundingClientRect();
    if (r.width < minW || r.height < minH) return false;
    if (r.bottom <= 0 || r.top >= innerHeight || r.right <= 0 || r.left >= innerWidth) return false;

    if (el.closest("[inert]")) return false;
    for (const d of openDialogs) {
      if (!d.contains(el)) return false;
    }

    const br = btn.getBoundingClientRect();
    if (br.width <= 0 || br.height <= 0) return false;
    const bx = br.left + br.width / 2;
    const by = br.top + br.height / 2;
    if (bx < 0 || by < 0 || bx >= innerWidth || by >= innerHeight) return false;

    const vx = (Math.max(0, r.left) + Math.min(innerWidth, r.right)) / 2;
    const vy = (Math.max(0, r.top) + Math.min(innerHeight, r.bottom)) / 2;

    const prevPe = btn.style.pointerEvents;
    btn.style.pointerEvents = "none";
    let hitBtn = null;
    let hitMedia = null;
    try {
      hitBtn = document.elementFromPoint(bx, by);
      hitMedia = document.elementFromPoint(vx, vy);
    } finally {
      btn.style.pointerEvents = prevPe;
    }
    return isInPlayer(hitBtn, el, playerRoot) && isInPlayer(hitMedia, el, playerRoot);
  }

  let checkRaf = 0;
  function scheduleCheck() {
    if (checkRaf) return;
    checkRaf = requestAnimationFrame(() => {
      checkRaf = 0;
      checkAllHolders();
    });
  }

  function checkAllHolders() {
    const openDialogs = getOpenDialogs();
    document.querySelectorAll(".siphon-dl-holder").forEach((h) => {
      if (!document.contains(h._el)) { h._cleanup?.(); h.remove(); return; }
      h.classList.toggle("siphon-hidden", !isHolderVisible(h, openDialogs));
    });
  }

  // minWidth/minHeight: images can be smaller than video players. target() returns the
  // {page, media} to download on click; onClick(btn, el) overrides that to do something else
  // (e.g. open a menu for a multi-image post).
  function attach(el, { minW, minH, target, onClick }) {
    const existing = HOLDERS.get(el);
    if (existing && document.contains(existing)) return;
    if (existing) { existing._cleanup?.(); existing.remove(); HOLDERS.delete(el); }

    const r = el.getBoundingClientRect();
    if (r.width < minW || r.height < minH) return; // re-checked by scan as it grows/loads

    const btn = document.createElement("button");
    btn.className = BTN_CLASS;
    btn.type = "button";

    const ringSvg = document.createElementNS(SVG_NS, "svg");
    ringSvg.setAttribute("viewBox", "0 0 40 40");
    ringSvg.setAttribute("class", "siphon-ring-svg");
    ringSvg.setAttribute("aria-hidden", "true");
    const track = document.createElementNS(SVG_NS, "circle");
    track.setAttribute("class", "siphon-ring-track");
    track.setAttribute("cx", "20");
    track.setAttribute("cy", "20");
    track.setAttribute("r", "17.5");
    const arc = document.createElementNS(SVG_NS, "circle");
    arc.setAttribute("class", "siphon-ring-arc");
    arc.setAttribute("cx", "20");
    arc.setAttribute("cy", "20");
    arc.setAttribute("r", "17.5");
    arc.setAttribute("pathLength", "100");
    ringSvg.append(track, arc);

    const icon = document.createElement("span");
    icon.className = "siphon-icon";
    icon.setAttribute("aria-hidden", "true");

    btn.append(ringSvg, icon);
    btn._ring = ringSvg;
    btn._icon = icon;
    setState(btn, "idle", "Download with siphon");

    const holder = document.createElement("div");
    holder.className = "siphon-dl-holder";
    holder.appendChild(btn);

    const mountEl = findMount(el);
    const playerRoot = mountEl || findPlayerRoot(el);
    let mode = "fixed";
    let anchorName = null;

    if (mountEl) {
      mode = "mounted";
      mountEl.appendChild(holder);
    } else if (ANCHOR_OK) {
      mode = "anchor";
      anchorName = "--siphon-a-" + (++anchorSeq);
      el.style.setProperty("anchor-name", anchorName);
      holder.classList.add("siphon-anchored");
      holder.style.setProperty("position-anchor", anchorName);
      document.body.appendChild(holder);
    } else {
      holder.classList.add("siphon-fixed");
      document.body.appendChild(holder);
    }

    holder._el = el;
    holder._btn = btn;
    holder._minW = minW;
    holder._minH = minH;
    holder._mountEl = mountEl;
    holder._playerRoot = playerRoot;
    holder._mode = mode;
    HOLDERS.set(el, holder);

    btn.addEventListener("click", (e) => {
      e.preventDefault();
      e.stopPropagation();
      if (!isHolderVisible(holder, getOpenDialogs())) {
        holder.classList.add("siphon-hidden");
        return;
      }
      // After a save, the button copies the file path so it is easy to locate.
      if (btn.classList.contains("siphon-done") && btn._savedFile) { copyPath(btn); return; }
      if (onClick) onClick(btn, el);
      else trigger(btn, target());
    });

    place(holder);
    holder.classList.toggle("siphon-hidden", !isHolderVisible(holder, getOpenDialogs()));

    const ro = new ResizeObserver(() => { place(holder); scheduleCheck(); });
    ro.observe(el);
    if (mountEl) ro.observe(mountEl);

    const io = new IntersectionObserver(() => scheduleCheck(), { threshold: [0, 0.1, 0.5, 1] });
    io.observe(el);

    let onFixedReposition = null;
    if (mode === "fixed") {
      onFixedReposition = () => { place(holder); scheduleCheck(); };
      window.addEventListener("scroll", onFixedReposition, { passive: true, capture: true });
      window.addEventListener("resize", onFixedReposition, { passive: true });
    }

    holder._cleanup = () => {
      ro.disconnect();
      io.disconnect();
      if (onFixedReposition) {
        window.removeEventListener("scroll", onFixedReposition, true);
        window.removeEventListener("resize", onFixedReposition);
      }
      if (anchorName && el.style.getPropertyValue("anchor-name") === anchorName) {
        el.style.removeProperty("anchor-name");
      }
      HOLDERS.delete(el);
    };
  }

  function place(holder) {
    const { _el: el, _minW: minW, _minH: minH, _mode: mode, _mountEl: mountEl } = holder;
    if (!document.contains(el)) {
      holder.classList.add("siphon-hidden");
      return;
    }
    const r = el.getBoundingClientRect();
    if (r.width < minW || r.height < minH) {
      holder.classList.add("siphon-hidden");
      return;
    }
    if (mode === "mounted" && mountEl && document.contains(mountEl)) {
      const mr = mountEl.getBoundingClientRect();
      holder.style.top = (Math.max(0, r.top - mr.top) + 10) + "px";
      holder.style.right = (Math.max(0, mr.right - r.right) + 10) + "px";
    } else if (mode === "fixed") {
      holder.style.top = Math.max(8, r.top + 10) + "px";
      holder.style.right = Math.max(8, document.documentElement.clientWidth - r.right + 10) + "px";
    }
  }

  let jobSeq = 0;

  function trigger(btn, req) {
    if (!extAlive()) { fail(btn, "extension was reloaded — refresh this page"); teardown(); return; }
    const jobId = "c" + Date.now() + "-" + jobSeq++;
    btn._jobId = jobId; // only progress events for THIS id touch THIS button
    clearTimeout(btn._resetT);
    btn.classList.remove("siphon-error", "siphon-done", "siphon-copied");
    btn.classList.add("siphon-working");
    setState(btn, "resolving", "Starting…");
    try {
      chrome.runtime.sendMessage(
        { type: "download", jobId, preset: "best", ...req, page: req.page || location.href },
        (res) => {
          if (chrome.runtime.lastError || !res?.started) {
            fail(btn, chrome.runtime.lastError?.message || "couldn't start");
          }
        }
      );
    } catch (e) {
      fail(btn, "extension was reloaded — refresh this page");
      teardown();
    }
  }

  function fail(btn, why) {
    btn.classList.remove("siphon-working", "siphon-done", "siphon-copied");
    btn.classList.add("siphon-error");
    setState(btn, "error", "siphon: " + why);
    clearTimeout(btn._resetT);
    btn._resetT = setTimeout(() => reset(btn), 4000);
  }

  function reset(btn) {
    btn.classList.remove("siphon-working", "siphon-error", "siphon-done", "siphon-copied");
    btn._savedFile = null;
    setState(btn, "idle", "Download with siphon");
  }

  chrome.runtime.onMessage.addListener((msg) => {
    if (msg.type !== "progress" || !msg.jobId) return;
    // Exactly the button that started this job — not every button on the page.
    let btn = null;
    for (const h of document.querySelectorAll(".siphon-dl-holder")) {
      const b = h.querySelector("." + BTN_CLASS);
      if (b && b._jobId === msg.jobId) { btn = b; break; }
    }
    if (!btn) return;
    if (msg.event === "progress" && msg.percent != null) {
      const pct = Math.max(0, Math.min(100, Number(msg.percent) || 0));
      btn.classList.add("siphon-working");
      setState(btn, "downloading", "Downloading " + Math.round(pct) + "%", pct);
    } else if (msg.event === "resolving") {
      btn.classList.add("siphon-working");
      setState(btn, "resolving", msg.message || "Finding stream…");
    } else if (msg.event === "done") {
      btn.classList.remove("siphon-working", "siphon-copied");
      btn.classList.add("siphon-done");
      btn._savedFile = msg.file || "";
      const n = Array.isArray(msg.files) ? msg.files.length : 0;
      const prefix = n > 1 ? `Saved ${n} files` : "Saved";
      setState(btn, "done", `${prefix}: ${btn._savedFile} · click to copy path`);
      clearTimeout(btn._resetT);
      btn._resetT = setTimeout(() => reset(btn), 12000);
    } else if (msg.event === "error") {
      fail(btn, msg.message || "error");
    }
  });

  function copyPath(btn) {
    const path = btn._savedFile || "";
    const done = () => {
      btn.classList.add("siphon-copied");
      btn.title = "Copied path ✓";
      btn.setAttribute("aria-label", "Copied path");
      clearTimeout(btn._resetT);
      btn._resetT = setTimeout(() => reset(btn), 1500);
    };
    try {
      navigator.clipboard.writeText(path).then(done, () => fallbackCopy(path, done));
    } catch { fallbackCopy(path, done); }
  }

  function fallbackCopy(text, cb) {
    // clipboard API can be blocked without a recent gesture; a hidden textarea + execCommand still works.
    try {
      const ta = document.createElement("textarea");
      ta.value = text; ta.style.position = "fixed"; ta.style.opacity = "0";
      document.body.appendChild(ta); ta.select(); document.execCommand("copy"); ta.remove(); cb();
    } catch {}
  }

  const isTwitter = /(^|\.)(twitter|x)\.com$/.test(location.hostname);

  function tweetUrlFor(el) {
    // The permalink lives on the <time>'s parent <a> inside the tweet's <article>.
    const article = el.closest("article");
    const a = article?.querySelector('a[href*="/status/"] time')?.closest("a")
           || article?.querySelector('a[href*="/status/"]');
    // Keep only up to the tweet id — drop /photo/1, /video/1, /analytics, /likes, ?query, #hash.
    if (a?.href) return a.href.replace(/(\/status\/\d+).*$/, "$1");
    const m = location.pathname.match(/\/status\/\d+/); // already on a status page
    return m ? location.origin + m[0] : location.href;
  }

  const PROGRESSIVE = /\.(mp4|m4v|webm|mov|mkv|m4a|mp3|ogg|opus|aac|wav|flac)(\?|#|$)/i;

  function fileNameFrom(url) {
    try {
      const p = new URL(url).pathname.split("/").filter(Boolean).pop();
      return p ? decodeURIComponent(p) : null;
    } catch { return null; }
  }

  // pbs.twimg.com/media/XYZ?format=jpg&name=small  ->  the original, full-resolution image.
  function fullResTwitterImage(img) {
    const u = new URL(img.currentSrc || img.src);
    const fmt = u.searchParams.get("format") || "jpg";
    u.searchParams.set("format", fmt);
    u.searchParams.set("name", "orig");
    const id = u.pathname.split("/").pop();
    return { url: u.toString(), filename: `${id}.${fmt}` };
  }

  function scanVideos() {
    document.querySelectorAll("video").forEach((v) => {
      report(v);
      attach(v, {
        minW: 120, minH: 80,
        target: () => {
          // On X, the tweet permalink lets yt-dlp fetch exactly this tweet's video — no re-sniff.
          // `video: true`: the click was on a video, so siphon skips the image-post check (2.5s on X).
          if (isTwitter) return { mode: "siphon", page: tweetUrlFor(v), video: true };
          const src = usableSrc(v);
          // A plain progressive file the browser can just save itself: instant, no host.
          if (src && PROGRESSIVE.test(src)) return { mode: "browser", url: src, filename: fileNameFrom(src), page: location.href };
          // blob:/MSE or unknown — siphon finds the real stream; pass any http(s) src as a hint.
          return { mode: "siphon", page: location.href, media: src || null, video: true };
        },
      });
    });
  }

  // In a carousel the slides overlap, so the clicked button may belong to an off-screen image.
  // Pick the pbs image with the largest on-screen area in this post — the slide you're looking at.
  function currentImage(img) {
    const scope = img.closest("article") || document;
    let best = img, area = -1;
    scope.querySelectorAll('img[src*="pbs.twimg.com/media/"]').forEach((i) => {
      const r = i.getBoundingClientRect();
      const vw = Math.max(0, Math.min(r.right, innerWidth) - Math.max(r.left, 0));
      const vh = Math.max(0, Math.min(r.bottom, innerHeight) - Math.max(r.top, 0));
      if (vw * vh > area) { area = vw * vh; best = i; }
    });
    return best;
  }

  function imagesInPost(img) {
    const article = img.closest("article");
    if (!article) return 1;
    const n = article.querySelectorAll('[data-testid="tweetPhoto"], img[src*="pbs.twimg.com/media/"]').length;
    // Carousels lazy-load, so also trust X's "Image 2 of 4" aria-label if present.
    const label = article.querySelector('[aria-label*=" of "]')?.getAttribute("aria-label") || "";
    const m = label.match(/of\s+(\d+)/i);
    return Math.max(n, m ? parseInt(m[1], 10) : 1);
  }

  let openMenu = null;
  function closeMenu() {
    if (!openMenu) return;
    const m = openMenu;
    openMenu = null;
    try { if (m.matches(":popover-open")) m.hidePopover(); } catch {}
    m.remove();
  }

  function showImageMenu(btn, img) {
    closeMenu();
    const menu = document.createElement("div");
    menu.className = "siphon-menu";
    const add = (label, fn) => {
      const b = document.createElement("button");
      b.type = "button";
      b.className = "siphon-menu-item";
      b.textContent = label;
      b.addEventListener("click", (e) => { e.preventDefault(); e.stopPropagation(); closeMenu(); fn(); });
      menu.appendChild(b);
    };
    add("Download this image", () => { const cur = currentImage(img); trigger(btn, { mode: "browser", isImage: true, ...fullResTwitterImage(cur), page: tweetUrlFor(cur) }); });
    add("Download all images", () => trigger(btn, { mode: "siphon", page: tweetUrlFor(img) }));
    const cancel = document.createElement("button");
    cancel.type = "button";
    cancel.className = "siphon-menu-item siphon-menu-cancel";
    cancel.textContent = "Cancel";
    cancel.addEventListener("click", (e) => { e.preventDefault(); e.stopPropagation(); closeMenu(); });
    menu.appendChild(cancel);

    const hasPopover = typeof menu.showPopover === "function";
    if (hasPopover) {
      menu.setAttribute("popover", "auto");
      menu.addEventListener("toggle", (e) => {
        if (e.newState === "closed") {
          menu.remove();
          if (openMenu === menu) openMenu = null;
        }
      });
    } else {
      menu.classList.add("siphon-menu-fallback");
    }

    document.body.appendChild(menu);
    if (hasPopover && POPOVER_ANCHOR_OK) {
      const menuAnchor = "--siphon-m-" + (++anchorSeq);
      btn.style.setProperty("anchor-name", menuAnchor);
      menu.style.setProperty("position-anchor", menuAnchor);
      menu.classList.add("siphon-menu-anchored");
      menu.showPopover();
    } else {
      const r = btn.getBoundingClientRect();
      menu.style.position = "fixed";
      menu.style.margin = "0";
      menu.style.top = Math.min(innerHeight - menu.offsetHeight - 8, r.bottom + 6) + "px";
      menu.style.right = Math.max(8, document.documentElement.clientWidth - r.right) + "px";
      if (hasPopover) menu.showPopover();
    }
    openMenu = menu;
  }

  function onDocClick(e) {
    if (openMenu && !openMenu.contains(e.target) && !e.target.closest("." + BTN_CLASS)) closeMenu();
  }
  function onDocKeydown(e) {
    if (e.key === "Escape") closeMenu();
  }
  document.addEventListener("click", onDocClick, true);
  document.addEventListener("keydown", onDocKeydown);
  window.addEventListener("scrollend", scheduleCheck, { passive: true });
  document.addEventListener("pointerover", scheduleCheck, { passive: true });

  function scanTwitterImages() {
    if (!isTwitter) return;
    document.querySelectorAll('img[src*="pbs.twimg.com/media/"]').forEach((img) => {
      if (img.closest('[data-testid="videoComponent"], [data-testid="videoPlayer"]')) return; // video poster
      attach(img, {
        minW: 120, minH: 120,
        // One image: save it directly (instant). Many images: let the user choose which / all.
        target: () => ({ mode: "browser", isImage: true, ...fullResTwitterImage(img), page: tweetUrlFor(img) }),
        onClick: (btn, el) => {
          if (imagesInPost(el) > 1) showImageMenu(btn, el);
          else { const cur = currentImage(el); trigger(btn, { mode: "browser", isImage: true, ...fullResTwitterImage(cur), page: tweetUrlFor(cur) }); }
        },
      });
    });
  }

  function scan() {
    if (!extAlive()) { teardown(); return; } // extension was reloaded; stop the old instance
    scanVideos();
    scanTwitterImages();
    checkAllHolders();
  }

  // When the extension is reloaded/updated, content scripts already running on open tabs lose
  // their connection — any chrome.runtime.* call then throws "Extension context invalidated".
  // Detect that and quietly tear this old instance down instead of throwing on every scan tick.
  let scanTimer = null;
  function extAlive() {
    try { return !!(chrome.runtime && chrome.runtime.id); } catch { return false; }
  }
  function teardown() {
    try { mo.disconnect(); } catch {}
    if (scanTimer) { clearInterval(scanTimer); scanTimer = null; }
    if (checkRaf) { cancelAnimationFrame(checkRaf); checkRaf = 0; }
    document.removeEventListener("click", onDocClick, true);
    document.removeEventListener("keydown", onDocKeydown);
    window.removeEventListener("scrollend", scheduleCheck);
    document.removeEventListener("pointerover", scheduleCheck);
    try { closeMenu(); } catch {}
    document.querySelectorAll(".siphon-dl-holder").forEach((h) => { try { h._cleanup?.(); } catch {} h.remove(); });
  }

  const mo = new MutationObserver((records) => {
    let sawChild = false;
    let sawPageAttr = false;
    for (const m of records) {
      const t = m.target;
      if (t instanceof Element && t.closest(".siphon-dl-holder, .siphon-menu")) continue;
      if (m.type === "childList") sawChild = true;
      else sawPageAttr = true;
    }
    if (sawChild) scan();
    else if (sawPageAttr) scheduleCheck();
  });
  mo.observe(document.documentElement, {
    childList: true,
    subtree: true,
    attributes: true,
    attributeFilter: ["open", "hidden", "aria-modal", "role", "inert", "style", "class"],
  });
  scan();
  scanTimer = setInterval(scan, 2000); // SPAs swap media nodes as you scroll (YouTube, X, ...)

  function setState(btn, name, labelText, pct = null) {
    btn.title = labelText;
    btn.setAttribute("aria-label", labelText);

    if (name === "downloading") {
      const v = String(Math.max(0, Math.min(100, Number(pct) || 0)));
      btn.style.setProperty("--siphon-val", v);
    } else if (name === "done" || name === "error") {
      btn.style.setProperty("--siphon-val", "100");
    } else {
      btn.style.removeProperty("--siphon-val");
    }

    if (btn.dataset.state !== name) {
      btn.dataset.state = name;
      const icon = btn._icon;
      if (icon) {
        if (name === "done") {
          icon.replaceChildren(
            makeSvg(ICON_PATHS.done, "siphon-svg-primary"),
            makeSvg(ICON_PATHS.copy, "siphon-svg-hover")
          );
        } else {
          icon.replaceChildren(makeSvg(ICON_PATHS[name] || ICON_PATHS.idle, "siphon-svg-primary"));
        }
      }
    }
  }
})();
