// The page listener in a make-believe browser: what a player does on one side, what the app hears on the other.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import vm from 'node:vm';

const code = readFileSync(new URL('../../android/app/src/main/assets/page/listen.js', import.meta.url), 'utf8');

function browser({ rate = 0, blob = false, lists = {} } = {}) {
  const said = [];
  const app = { turn: () => app.at, rate: (t) => (t === app.at ? app.now : 0), at: 3, now: rate };
  app.give = (...a) => { said.push(['give', ...a]); return true; };
  app.piece = (...a) => { said.push(['piece', ...a]); return true; };
  for (const k of ['given', 'kept', 'plays', 'locked', 'track', 'whole', 'bytes', 'place', 'shut', 'list']) app[k] = (...a) => { said.push([k, ...a]); };
  class SourceBuffer { timestampOffset = 0; got = []; full = false; appendBuffer(d) { if (this.full) throw new Error('QuotaExceededError'); this.got.push(d); } changeType() {} }
  class MediaSource { addSourceBuffer() { return new SourceBuffer(); } }
  class MediaKeySession { generateRequest() { return 'asked'; } load() { return 'loaded'; } }
  class HTMLMediaElement { muted = false; playbackRate = 1; loop = true; paused = true; ended = false; currentTime = 0; duration = 60; currentSrc = ''; play() { this.paused = false; return Promise.resolve(); } pause() { this.paused = true; } }
  let n = 0; let tick;
  const opened = [];
  const heard = {};
  const page = [];
  const w = {
    SiphonBridge: app, SourceBuffer, MediaSource, MediaKeySession, HTMLMediaElement, Blob,
    URL: Object.assign(class extends URL {}, { createObjectURL: () => `blob:x/${n++}` }), btoa, Uint8Array, ArrayBuffer, String, Math, Map, Set, WeakMap, Object, isFinite, Date,
    document: { querySelectorAll: () => page }, setInterval: (f) => { tick = f; }, Promise,
    location: { href: 'https://videos.example/watch/1' },
    open: (...a) => { opened.push(a[0]); return { real: true }; },
    HTMLAnchorElement: class { constructor(href, download) { this.href = href; this.download = download; } click() { return 'clicked'; } },
    fetch: async (u) => { if (lists[u]) return new Response(lists[u], { headers: { 'content-type': 'application/x-mpegURL' } }); throw new Error('the page let go of it'); }, TextDecoder,
    XMLHttpRequest: class { responseType = ''; on = []; open(how, u) { this.u = u; } addEventListener(k, f) { this.on.push(f); } send() { this.responseText = lists[this.u] || '{}'; this.response = this.responseType === 'arraybuffer' ? new TextEncoder().encode(this.responseText).buffer : this.responseText; this.on.forEach((f) => f()); } },
    addEventListener: (k, f) => { (heard[k] ||= []).push(f); },
  };
  w.window = w;
  vm.createContext(w);
  vm.runInContext(code, w);
  const tap = (target) => { for (const f of heard.pointerdown || []) f({ target }); };
  return { w, app, said, give: async (d) => { for (const f of heard['siphon-give'] || []) await f({ detail: d }); }, page, opened, tap, tick: () => tick(), heard: (k) => said.filter((s) => s[0] === k) };
}
const bytes = (list) => Buffer.concat(list.map((s) => Buffer.from(s[4], 'base64')));

test('says a page plays from memory, and passes nothing on until asked', () => {
  const b = browser();
  const sb = new b.w.MediaSource().addSourceBuffer('video/mp4');
  sb.appendBuffer(new Uint8Array([1, 2, 3]));
  assert.equal(b.heard('plays').length, 1);
  assert.equal(b.heard('bytes').length, 0);
  assert.equal(sb.got.length, 1, 'the player still gets its bytes');
});

test('passes every byte on, in order, with its track and shift', () => {
  const b = browser({ rate: 8 });
  const m = new b.w.MediaSource();
  const v = m.addSourceBuffer('video/mp4; codecs="avc1"');
  const a = m.addSourceBuffer('audio/mp4');
  const big = new Uint8Array(700_000).map((_, i) => i % 251);
  v.appendBuffer(big.buffer);
  a.timestampOffset = 12.5;
  a.appendBuffer(new Uint8Array(new Uint8Array([9, 9, 1, 2, 3, 9]).buffer, 2, 3)); // a view into a larger buffer
  const [tv, ta] = b.heard('track');
  assert.equal(tv[3], 'video/mp4; codecs="avc1"');
  assert.equal(tv[2], ta[2], 'picture and sound of one video share its name');
  const mine = b.heard('bytes').filter((s) => s[1] === tv[1]);
  assert.ok(mine.length > 1);
  assert.deepEqual(mine.map((s) => s[3]), mine.map((_, i) => i === 0));
  assert.ok(bytes(mine).equals(Buffer.from(big)));
  const other = b.heard('bytes').filter((s) => s[1] === ta[1]);
  assert.equal(other[0][2], 12.5);
  assert.deepEqual([...bytes(other)], [1, 2, 3]);
});

test('a piece the player refuses is not counted', () => {
  const b = browser({ rate: 8 });
  const sb = new b.w.MediaSource().addSourceBuffer('video/mp4');
  sb.full = true;
  assert.throws(() => sb.appendBuffer(new Uint8Array([1])), /Quota/);
  assert.equal(b.heard('bytes').length, 0);
});

test('a new kind of picture on the way is a track of its own', () => {
  const b = browser({ rate: 8 });
  const sb = new b.w.MediaSource().addSourceBuffer('video/mp4');
  sb.appendBuffer(new Uint8Array([1]));
  sb.changeType('video/webm');
  sb.appendBuffer(new Uint8Array([2]));
  assert.deepEqual(b.heard('track').map((t) => t[3]), ['video/mp4', 'video/webm']);
});

test('says when a page asks for a key, and lets it', () => {
  const b = browser();
  assert.equal(new b.w.MediaKeySession().generateRequest(), 'asked');
  assert.equal(b.heard('locked').length, 1);
});

test('drives the video while saving, and gives it back after', () => {
  const b = browser({ rate: 8 });
  const m = new b.w.MediaSource();
  const sb = m.addSourceBuffer('video/mp4');
  sb.appendBuffer(new Uint8Array([1]));
  const v = new b.w.HTMLMediaElement();
  v.currentSrc = b.w.URL.createObjectURL(m);
  v.currentTime = 30;
  b.page.push(v);
  b.tick();
  assert.deepEqual([v.muted, v.playbackRate, v.loop, v.paused, v.currentTime], [true, 8, false, false, 0]);
  v.currentTime = 59; v.ended = true; b.tick();
  const [, name, at, length, ended] = b.heard('place').at(-1);
  assert.deepEqual([name, at, length, ended], [b.heard('track')[0][2], 59, 60, true]);
  b.app.now = 0; b.tick();
  assert.deepEqual([v.muted, v.playbackRate, v.loop, v.paused], [false, 1, true, true]);
});

test('finds a video no search of the page can', () => {
  const b = browser({ rate: 8 });
  const m = new b.w.MediaSource();
  const v = new b.w.HTMLMediaElement();
  v.srcObject = m;
  m.addSourceBuffer('video/mp4');
  v.play();
  b.tick();
  assert.equal(b.heard('place').length, 1);
});

test('takes a whole file held in memory', async () => {
  const b = browser({ rate: 8 });
  const data = new Uint8Array(600_000).map((_, i) => i % 97);
  b.w.URL.createObjectURL(new Blob([data], { type: 'video/mp4' }));
  b.w.URL.createObjectURL(new Blob(['x'], { type: 'image/png' }));
  await new Promise((r) => setTimeout(r, 50));
  const [, id, type, size] = b.heard('whole')[0];
  assert.deepEqual([type, size, b.heard('whole').length], ['video/mp4', 600_000, 1]);
  assert.ok(bytes(b.heard('bytes').filter((s) => s[1] === id)).equals(Buffer.from(data)));
});

test('the page a save starts from is not heard, only the one loaded for it', () => {
  const b = browser({ rate: 8 });
  const sb = new b.w.MediaSource().addSourceBuffer('video/mp4');
  b.app.at = 4;
  sb.appendBuffer(new Uint8Array([1]));
  assert.equal(b.heard('bytes').length, 0);
});

test('put in twice, it listens once', () => {
  const b = browser();
  vm.runInContext(code, b.w);
  new b.w.MediaSource().addSourceBuffer('video/mp4');
  assert.equal(b.heard('plays').length, 1);
});

test('without the app around it, it leaves the page alone', () => {
  const w = { URL: { createObjectURL: () => 'x' } };
  w.window = w;
  const was = w.URL.createObjectURL;
  vm.createContext(w);
  vm.runInContext(code, w);
  assert.equal(w.URL.createObjectURL, was);
});

// What a tap landed on, as the page's elements answer closest().
const el = ({ link, button } = {}) => ({
  closest: (sel) => {
    if (sel.startsWith('a[') && link) return { getAttribute: () => link };
    if (sel.startsWith('button') && button) return { textContent: button, value: '', getAttribute: () => null };
    return null;
  },
});

test('a window nobody asked for stays shut, and the app hears it once', () => {
  const b = browser();
  const w1 = b.w.open('https://ads.example/pop');
  b.tap(el()); // a tap on the player
  const w2 = b.w.open('https://ads.example/pop2');
  b.tap(el({ button: 'Play' }));
  b.w.open('');
  assert.deepEqual(b.opened, []);
  assert.equal(w1.closed, false);
  w2.close();
  assert.equal(w2.closed, true, 'the page can close it as if it were there');
  assert.equal(b.heard('shut').length, 1);
});

test('a window the person asked for opens', () => {
  const b = browser();
  b.tap(el({ link: '/help' }));
  b.w.open('https://videos.example/help');
  b.tap(el({ link: 'https://other.example/a' }));
  b.w.open('https://ads.example/b'); // a link, but not to what opens
  b.tap(el({ button: 'Continue with Google' }));
  b.w.open('https://accounts.example/signin');
  assert.deepEqual(b.opened, ['https://videos.example/help', 'https://accounts.example/signin']);
});


test('a file the page made comes whole, under its own name, though the page has let go of it', async () => {
  const b = browser();
  const url = b.w.URL.createObjectURL(new Blob(['a,b\n1,2\n'], { type: 'text/csv' }));
  assert.equal(new b.w.HTMLAnchorElement(url, 'numbers.csv').click(), 'clicked');
  assert.equal(b.said.length, 0, 'nothing is passed on before the app asks');
  await b.give({ url, key: 'k1' });
  assert.deepEqual(b.heard('give')[0], ['give', 'k1', 'numbers.csv', 'text/csv', 8]);
  assert.equal(Buffer.from(b.heard('piece')[0][2], 'base64').toString(), 'a,b\n1,2\n');
  assert.deepEqual(b.heard('given'), [['given', 'k1']]);
});

test('a file that is gone is said to be gone', async () => {
  const b = browser();
  await b.give({ url: 'blob:x/99', key: 'k2' });
  assert.deepEqual(b.said, [['kept', 'k2']]);
});

test('a stream is known by its list, whatever its address says', async () => {
  const pieces = '#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10,\n/a?n=1\n';
  const b = browser({ lists: { '/share/streaming?type=A': pieces, 'https://videos.example/f?q=1': pieces, '/dash?id=2': '<?xml version="1.0"?>\n<!-- x -->\n<MPD type="static">' } });
  const ask = (u, k = '') => { const x = new b.w.XMLHttpRequest(); x.open('GET', u); x.responseType = k; x.send(); return x; };
  ask('/api/info');
  assert.equal(b.heard('list').length, 0);
  assert.equal(ask('/share/streaming?type=A').responseText, pieces, 'the player still gets it');
  ask('/share/streaming?type=A'); // asked again, as a live one is
  assert.equal(await (await b.w.fetch('https://videos.example/f?q=1')).text(), pieces);
  await new Promise((r) => setTimeout(r, 5));
  ask('/dash?id=2', 'arraybuffer');
  assert.deepEqual(b.heard('list'), [['list', 'https://videos.example/share/streaming?type=A', true], ['list', 'https://videos.example/f?q=1', true], ['list', 'https://videos.example/dash?id=2', false]]);
});

test('with the list of qualities here, the list of each one is not a second video', () => {
  const b = browser({ lists: { '/m': '#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\n/v', '/v': '#EXTM3U\n#EXTINF:4,\n/1' } });
  for (const u of ['/m', '/v']) { const x = new b.w.XMLHttpRequest(); x.open('GET', u); x.send(); }
  assert.deepEqual(b.heard('list'), [['list', 'https://videos.example/m', true]]);
});
