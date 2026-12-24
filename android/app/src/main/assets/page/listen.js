// Runs inside a page in Siphon's browser. Hears what a player is given to play from memory and, only while the
// person has asked to save it, passes those bytes to the app. Changes nothing the page can notice otherwise.
(() => {
  'use strict';
  const app = window.SiphonBridge;
  if (!app || window.__siphonListens) return;
  Object.defineProperty(window, '__siphonListens', { value: true });
  const tell = (what, ...a) => { try { return app[what](...a); } catch (e) { return undefined; } };
  // Which save this page belongs to. The page a save starts from isn't heard, only the one loaded for it: its
  // player had already been given the beginning.
  const turn = tell('turn') || 0;
  const saving = () => tell('rate', turn) || 0;
  const name = () => Math.random().toString(36).slice(2, 12);
  const STEP = 256 * 1024;

  const media = new WeakMap(); // MediaSource -> its name
  const tracks = new WeakMap(); // SourceBuffer -> { id, media, mime, told }
  const urls = new Map(); // blob: address -> the name of what it plays
  const nameOf = (m) => { if (!media.has(m)) media.set(m, name()); return media.get(m); };

  const base64 = (u8) => {
    let s = '';
    for (let i = 0; i < u8.length; i += 0x8000) s += String.fromCharCode.apply(null, u8.subarray(i, i + 0x8000));
    return btoa(s);
  };
  const pass = (id, shift, u8) => {
    for (let i = 0; i < u8.length; i += STEP) tell('bytes', id, shift, i === 0, base64(u8.subarray(i, i + STEP)));
  };

  const wrap = (proto, key, make) => {
    const was = proto && proto[key];
    if (typeof was === 'function') proto[key] = make(was);
  };

  if (window.MediaSource && window.SourceBuffer) {
    wrap(MediaSource.prototype, 'addSourceBuffer', (was) => function (mime) {
      const sb = was.apply(this, arguments);
      try { tracks.set(sb, { id: name(), media: nameOf(this), mime: String(mime), told: false }); tell('plays'); } catch (e) {}
      return sb;
    });
    wrap(SourceBuffer.prototype, 'changeType', (was) => function (mime) {
      const r = was.apply(this, arguments);
      try { const t = tracks.get(this); if (t) tracks.set(this, { id: name(), media: t.media, mime: String(mime), told: false }); } catch (e) {}
      return r;
    });
    wrap(SourceBuffer.prototype, 'appendBuffer', (was) => function (data) {
      const shift = this.timestampOffset || 0;
      const r = was.apply(this, arguments); // a piece the player refuses is offered again, so only taken ones count
      try {
        const t = tracks.get(this);
        if (t && saving() > 0) {
          if (!t.told) { t.told = true; tell('track', t.id, t.media, t.mime); }
          pass(t.id, shift, ArrayBuffer.isView(data) ? new Uint8Array(data.buffer, data.byteOffset, data.byteLength) : new Uint8Array(data));
        }
      } catch (e) {}
      return r;
    });
  }

  // A new window opens only when the person asked for one: a tap on a link to that very address, or on a button
  // that says what it opens (signing in, sharing, a download). Any other window, above all one fired by a tap on the
  // player, is an ad: it never opens, and the page gets a stand-in it can talk to. Closing an ad window once it is
  // open can freeze the page, and the phone used to load it in place of the video.
  let tapped = null;
  let tappedAt = 0;
  const note = (e) => { tapped = e.target; tappedAt = Date.now(); };
  for (const k of ['pointerdown', 'mousedown', 'touchstart', 'click']) { try { addEventListener(k, note, true); } catch (e) {} }
  const where = (u) => { try { return new URL(String(u || 'about:blank'), location.href).href; } catch (e) { return null; } };
  const SAYS = /sign|log ?in|continue with|connect|share|download|print|help|google|apple|facebook|microsoft|github/i;
  const asked = (u) => {
    const el = Date.now() - tappedAt < 1500 && tapped && tapped.closest ? tapped : null;
    if (!el) return false;
    const a = el.closest('a[href]');
    if (a) { const to = where(a.getAttribute('href')); return to !== null && to === where(u); }
    const b = el.closest('button, [role="button"], input[type="button"], input[type="submit"]');
    if (!b) return false;
    return SAYS.test([b.textContent || '', b.value || '', b.getAttribute('aria-label') || '', b.getAttribute('title') || ''].join(' '));
  };
  const standIn = () => {
    const w = { closed: false, opener: window, name: '', focus() {}, blur() {}, close() { this.closed = true; }, postMessage() {},
      addEventListener() {}, removeEventListener() {}, location: { href: 'about:blank', assign() {}, replace() {}, reload() {} } };
    w.window = w.self = w;
    return w;
  };
  let shutAt = 0;
  const opens = window.open;
  if (typeof opens === 'function') {
    try {
      Object.defineProperty(window, 'open', { configurable: false, writable: false, value: function (u) {
        if (asked(u)) return opens.apply(window, arguments);
        if (Date.now() - shutAt > 5000) { shutAt = Date.now(); tell('shut'); } // said once, however often a page tries
        return standIn();
      } });
    } catch (e) {}
  }

  // A stream's list of pieces, told by what is in it: many have an address that says nothing. When a list of qualities
  // came, the lists of each quality are already in it.
  const lists = new Set();
  let whole = false;
  const listed = (at, text) => {
    const head = String(text || '').slice(0, 20000).trimStart();
    const hls = head.startsWith('#EXTM3U');
    if (!hls && !/^(<\?xml[^>]*>\s*)?(<!--[^]*?-->\s*)*<MPD[\s>]/.test(head)) return;
    const u = where(at);
    if (!u || lists.has(u) || whole) return;
    lists.add(u);
    if (!hls || head.includes('#EXT-X-STREAM-INF')) whole = true;
    tell('list', u, hls);
  };
  const xhr = window.XMLHttpRequest && XMLHttpRequest.prototype;
  wrap(xhr, 'open', (was) => function (how, at) {
    try {
      this.addEventListener('load', () => {
        try {
          const k = this.responseType;
          if (k === '' || k === 'text') { if (/^\s*[#<]/.test(this.responseText.slice(0, 40))) listed(at, this.responseText); }
          else if (k === 'arraybuffer' && this.response) listed(at, new TextDecoder().decode(new Uint8Array(this.response).subarray(0, 20000)));
        } catch (e) {}
      }, { once: true });
    } catch (e) {}
    return was.apply(this, arguments);
  });
  wrap(window, 'fetch', (was) => function (what) {
    const p = was.apply(this, arguments);
    try {
      p.then((r) => { if (/mpegurl|dash\+xml/i.test((r.headers && r.headers.get('content-type')) || '')) r.clone().text().then((t) => listed((what && what.url) || what, t)).catch(() => {}); }, () => {});
    } catch (e) {}
    return p;
  });

  // A page that asks for a key plays protected video. Asking which kinds of key exist proves nothing: players do
  // that for open video too.
  const keys = window.MediaKeySession && MediaKeySession.prototype;
  for (const k of ['generateRequest', 'load']) wrap(keys, k, (was) => function () { tell('locked'); return was.apply(this, arguments); });

  // Files a page makes inside itself. The last few are remembered with the name their link gives them, because a
  // page lets go of its address right after the tap. One is passed on only when the app asks for it, with its key.
  const made = new Map(); // blob: address -> { blob, name }
  const linked = (a) => { try { const m = a && a.href && made.get(a.href); if (m && a.download) m.name = String(a.download); } catch (e) {} };
  try { addEventListener('click', (e) => linked(e.target && e.target.closest && e.target.closest('a[download]')), true); } catch (e) {}
  wrap(window.HTMLAnchorElement && HTMLAnchorElement.prototype, 'click', (was) => function () { linked(this); return was.apply(this, arguments); });
  try {
    addEventListener('siphon-give', async (e) => {
      const { url, key } = e.detail || {};
      try {
        const m = made.get(url);
        const blob = m ? m.blob : await (await fetch(url)).blob();
        if (!tell('give', key, (m && m.name) || '', blob.type, blob.size)) return;
        for (let i = 0; i < blob.size; i += STEP) if (!tell('piece', key, base64(new Uint8Array(await blob.slice(i, i + STEP).arrayBuffer())))) return;
        tell('given', key);
      } catch (x) { tell('kept', key); }
    });
  } catch (e) {}

  // A whole file held in memory. Taken when it is made: the page can let go of it right after.
  wrap(URL, 'createObjectURL', (was) => function (o) {
    const url = was.apply(this, arguments);
    try {
      if (o instanceof Blob) { made.set(url, { blob: o, name: '' }); if (made.size > 6) made.delete(made.keys().next().value); }
      if (window.MediaSource && o instanceof MediaSource) urls.set(url, nameOf(o));
      else if (o instanceof Blob && /^(video|audio)\//i.test(o.type)) {
        const id = name();
        urls.set(url, id);
        tell('plays');
        if (saving() > 0) (async () => {
          tell('whole', id, o.type, o.size);
          for (let i = 0; i < o.size && saving() > 0; i += STEP) pass(id, 0, new Uint8Array(await o.slice(i, i + STEP).arrayBuffer()));
        })().catch(() => {});
      }
    } catch (e) {}
    return url;
  });

  // Players keep their <video> where a search of the page can miss it, so those that play are remembered too.
  const seen = new Set();
  wrap(window.HTMLMediaElement && HTMLMediaElement.prototype, 'play', (was) => function () { seen.add(this); return was.apply(this, arguments); });
  const driven = new Map(); // element -> how it was before
  const playing = (v) => { const o = v.srcObject; return (o && media.get(o)) || urls.get(v.currentSrc) || urls.get(v.src); };
  setInterval(() => {
    const rate = saving();
    for (const v of new Set([...document.querySelectorAll('video, audio'), ...seen])) {
      try {
        if (rate > 0) {
          const m = playing(v);
          if (!m) continue;
          if (!driven.has(v)) {
            driven.set(v, { muted: v.muted, rate: v.playbackRate, loop: v.loop });
            if (v.currentTime > 1 && isFinite(v.duration)) v.currentTime = 0;
          }
          v.muted = true;
          v.loop = false;
          if (v.playbackRate !== rate) v.playbackRate = rate; // players set it back when they change quality
          if (v.paused && !v.ended) { const p = v.play(); if (p && p.catch) p.catch(() => {}); }
          tell('place', m, v.currentTime || 0, isFinite(v.duration) ? v.duration : 0, !!v.ended);
        } else if (driven.has(v)) {
          const was = driven.get(v);
          driven.delete(v);
          v.pause(); v.muted = was.muted; v.playbackRate = was.rate; v.loop = was.loop;
        }
      } catch (e) {}
    }
  }, 500);
})();
