// Reads a page someone keeps: its writing as Readability finds it, cleaned so that nothing in it can run, and what the
// page says about itself. Siphon puts readability.js (and turndown.js with turndown-gfm.js for Markdown) in front of
// this file, all inside one function, so nothing is left behind on the page. The app decides the title and builds the
// copy; this only reads. It answers with one JSON text.
function siphonKeep(want) {
  var doc = document;
  function meta(sel) { var m = doc.querySelector(sel); return m ? (m.getAttribute('content') || '').trim() : ''; }
  function words(s) { return (s || '').replace(/\s+/g, ' ').trim(); }

  // Writing that is a part of something else, or a way to act on the page, is no part of a copy to read.
  var DROP = 'script,style,link,meta,base,iframe,frame,frameset,object,embed,applet,form,input,button,select,textarea,' +
    'option,noscript,template,video,audio,source,track,canvas,dialog,foreignObject';

  // The largest picture a srcset offers; a page often names a tiny placeholder in src.
  function largest(set) {
    var best = '', most = -1;
    (set || '').split(/,\s+(?=\S)/).forEach(function (part) {
      var bits = part.trim().split(/\s+/);
      var n = bits[1] ? parseFloat(bits[1]) * (/x$/.test(bits[1]) ? 1000 : 1) : 1;
      if (bits[0] && n > most) { most = n; best = bits[0]; }
    });
    return best;
  }

  function absolute(u) { try { return new URL(u, location.href).href; } catch (e) { return ''; } }

  // A document of its own that loads nothing and runs nothing: what is put into it stays words and tags. The article
  // is moved in as nodes, never written in as markup, so pages that allow no markup to be written (Trusted Types) keep too.
  function clean(node) {
    var inert = doc.implementation.createHTMLDocument('');
    inert.body.appendChild(inert.importNode(node, true));
    var gone = inert.body.querySelectorAll(DROP);
    for (var i = gone.length - 1; i >= 0; i--) gone[i].remove();
    var all = inert.body.querySelectorAll('*');
    for (var j = 0; j < all.length; j++) {
      var e = all[j];
      if (e.tagName === 'IMG') {
        var src = e.getAttribute('src') || '';
        var set = largest(e.getAttribute('srcset') || e.getAttribute('data-srcset'));
        if (set && (!src || /^data:/i.test(src) || /1x1|blank|spacer|placeholder/i.test(src))) src = set;
        if (src && !/^data:image\//i.test(src)) src = absolute(src);
        if (src) e.setAttribute('src', src); else { e.remove(); continue; }
      }
      for (var k = e.attributes.length - 1; k >= 0; k--) {
        var a = e.attributes[k].name.toLowerCase();
        var v = e.attributes[k].value;
        var keep = a === 'href' || a === 'src' || a === 'alt' || a === 'title' || a === 'colspan' || a === 'rowspan' ||
          a === 'datetime' || a === 'start' || a === 'lang' || a === 'dir' || ((a === 'width' || a === 'height') && e.tagName === 'IMG');
        if (!keep || ((a === 'href' || a === 'src') && /^\s*(javascript|vbscript|data:text)/i.test(v))) e.removeAttribute(e.attributes[k].name);
      }
      if (e.tagName === 'A' && e.getAttribute('href')) e.setAttribute('href', absolute(e.getAttribute('href')) || '#');
    }
    return inert.body;
  }

  // Each block on a line of its own, as a person would copy it.
  function textOf(body) {
    var out = [];
    (function walk(n) {
      if (n.nodeType === 3) { out.push(n.nodeValue.replace(/\s+/g, ' ')); return; }
      if (n.nodeType !== 1) return;
      var block = /^(P|DIV|H[1-6]|LI|TR|BLOCKQUOTE|PRE|SECTION|ARTICLE|HEADER|FOOTER|TABLE|UL|OL|DL|DT|DD|FIGURE|FIGCAPTION|HR)$/.test(n.tagName);
      if (n.tagName === 'BR') { out.push('\n'); return; }
      if (block) out.push('\n\n');
      if (n.tagName === 'PRE') { out.push(n.textContent); } else for (var c = n.firstChild; c; c = c.nextSibling) walk(c);
      if (n.tagName === 'TD' || n.tagName === 'TH') out.push('\t');
      if (block) out.push('\n\n');
    })(body);
    return out.join('').replace(/[ \t]+\n/g, '\n').replace(/\n{3,}/g, '\n\n').trim();
  }

  var art = null;
  // The article comes back as its element, not as markup to be read in again.
  var copy = doc.cloneNode(true);
  // Writing a person can open on the page (folded sections, details) is part of what is kept.
  copy.querySelectorAll('[hidden="until-found"]').forEach(function (e) { e.removeAttribute('hidden'); });
  copy.querySelectorAll('details').forEach(function (e) { e.setAttribute('open', ''); });
  try { art = new Readability(copy, { charThreshold: 200, serializer: function (el) { return el; } }).parse(); } catch (e) { art = null; }
  var body = art && art.content ? clean(art.content) : null;
  var html = body ? body.innerHTML : '';
  var heading = '';
  if (body) {
    var h = body.querySelector('h1,h2,h3');
    heading = h ? words(h.textContent) : '';
  }
  if (!heading) { var top = doc.querySelector('main h1, article h1, h1'); heading = top ? words(top.textContent) : ''; }
  var time = doc.querySelector('time[datetime]');
  var said = {
    at: location.href,
    title: words(art && art.title),
    pageTitle: words(doc.title),
    ogTitle: meta('meta[property="og:title"]'),
    site: words(art && art.siteName) || meta('meta[property="og:site_name"]') || meta('meta[name="application-name"]'),
    heading: heading,
    byline: words(art && art.byline),
    published: (art && art.publishedTime) || meta('meta[property="article:published_time"]') || (time ? time.getAttribute('datetime') : ''),
    lang: (doc.documentElement.getAttribute('lang') || '').trim(),
    dir: (art && art.dir) || doc.documentElement.getAttribute('dir') || '',
    html: html,
    text: body ? textOf(body) : '',
    // What stands on the page as a person sees it, for when no article is found in it.
    visible: doc.body ? (doc.body.innerText || '').slice(0, 400000) : '',
    markdown: '',
  };
  if (want && want.markdown && body && typeof TurndownService === 'function') {
    try {
      var td = new TurndownService({ headingStyle: 'atx', codeBlockStyle: 'fenced', bulletListMarker: '-', emDelimiter: '*' });
      if (typeof turndownPluginGfm === 'object') td.use(turndownPluginGfm.gfm);
      said.markdown = td.turndown(body.cloneNode(true));
    } catch (e) { said.markdown = ''; }
  }
  return JSON.stringify(said);
}
