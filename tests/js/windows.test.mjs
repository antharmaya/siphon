// Siphon's out-of-sight browser (resolve/sniff.py NO_WINDOWS_JS) in a make-believe page: no new window ever opens.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import vm from 'node:vm';

const py = readFileSync(new URL('../../src/siphon/resolve/sniff.py', import.meta.url), 'utf8');
const code = py.match(/NO_WINDOWS_JS = r"""([\s\S]*?)"""/)[1];

function page() {
  const opened = [];
  const listeners = {};
  class HTMLIFrameElement { constructor(w) { this.w = w; } }
  Object.defineProperty(HTMLIFrameElement.prototype, 'contentWindow', { configurable: true, enumerable: true, get() { return this.w; } });
  const doc = { implementation: { createHTMLDocument: () => ({ blank: true }) } };
  const child = { open: (u) => { opened.push(['frame', u]); return { real: true }; }, document: doc };
  const w = {
    open: (u) => { opened.push(['page', u]); return { real: true }; },
    document: doc, HTMLIFrameElement, Object, String,
    addEventListener: (k, f) => { (listeners[k] ||= []).push(f); },
  };
  w.window = w;
  vm.createContext(w);
  vm.runInContext(code, w);
  const fire = (k, target) => { let stopped = false; for (const f of listeners[k] || []) f({ target, preventDefault: () => { stopped = true; } }); return stopped; };
  return { w, opened, fire, frame: new HTMLIFrameElement(child) };
}

const link = (target) => ({ closest: () => ({ getAttribute: () => target }) });

test('window.open hands back a stand-in and opens nothing', () => {
  const p = page();
  const ad = p.w.open('https://ads.example/pop', '_blank');
  assert.equal(p.opened.length, 0);
  assert.equal(ad.closed, false);
  ad.focus(); ad.blur(); ad.location.assign('x'); ad.close();
  assert.equal(ad.closed, true, 'the page can close it as if it were there');
  assert.throws(() => { 'use strict'; Object.defineProperty(p.w, 'open', { value: () => 1 }); }, 'a page cannot put it back');
});

test("a frame's own window.open is shut too", () => {
  const p = page();
  p.frame.contentWindow.open('https://ads.example/frame');
  assert.equal(p.opened.length, 0);
});

test('links and forms aimed at a new window stay put; others work', () => {
  const p = page();
  assert.equal(p.fire('click', link('_blank')), true);
  assert.equal(p.fire('click', link('ad_window')), true);
  assert.equal(p.fire('auxclick', link('_blank')), true);
  assert.equal(p.fire('click', link('_self')), false);
  assert.equal(p.fire('click', { closest: () => null }), false);
  assert.equal(p.fire('submit', { getAttribute: () => '_blank' }), true);
  assert.equal(p.fire('submit', { getAttribute: () => null }), false);
});
