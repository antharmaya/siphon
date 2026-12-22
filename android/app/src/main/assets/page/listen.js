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

  // A page that asks for a key plays protected video. Asking which kinds of key exist proves nothing: players do
  // that for open video too.
  const keys = window.MediaKeySession && MediaKeySession.prototype;
  for (const k of ['generateRequest', 'load']) wrap(keys, k, (was) => function () { tell('locked'); return was.apply(this, arguments); });

  // A whole file held in memory. Taken when it is made: the page can let go of it right after.
  wrap(URL, 'createObjectURL', (was) => function (o) {
    const url = was.apply(this, arguments);
    try {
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
