(() => {
  // An album page is a wall of cards. Each has a small picture and leads to a page of its own, where the real thing is.
  // This says what stands behind each card: its page, its name, its size, its length, and whether it is a video.
  // The desktop and the phone run this same file. It only counts as a wall when the cards themselves say they are files.
  const VIDEO = /\.(mp4|m4v|mov|webm|mkv|avi|wmv|flv|ts|mpe?g|3gp)$/i, SOUND = /\.(mp3|m4a|flac|wav|ogg|opus|aac)$/i, PICTURE = /\.(jpe?g|png|gif|webp|avif|bmp|heic|tiff?)$/i;
  const NAME = /[^\n\/\\:*?"<>|]{1,200}\.(mp4|m4v|mov|webm|mkv|avi|wmv|flv|ts|mpe?g|3gp|mp3|m4a|flac|wav|ogg|opus|aac|jpe?g|png|gif|webp|avif|bmp|heic|tiff?|zip|rar|7z|pdf|epub|apk|iso|docx?|xlsx?|pptx?|txt)(?![\w.])/i;
  const SIZE = /(\d+(?:[.,]\d+)?)\s?([KMGT])i?B\b/i, LONG = /(?:^|[^\d:])((?:\d{1,2}:)?\d{1,2}:\d{2})(?![\d:])/;
  const DATE = /\d{1,2}:\d{2}(?::\d{2})?[\s,]+\d{1,4}[\/.-]\d{1,2}[\/.-]\d{2,4}|\d{1,4}[\/.-]\d{1,2}[\/.-]\d{2,4}[\sT,]+\d{1,2}:\d{2}(?::\d{2})?/g;
  const ALBUM = /\/(a|album|albums|gallery|galleries|folder|folders|collection|set|sets|playlist|f|d|s|l|share)\//i;
  // Drawn icon-sized once it has loaded; one that hasn't loaded says nothing about its size.
  const tiny = (i) => i.naturalWidth > 0 && i.width > 0 && i.height > 0 && i.width < 48 && i.height < 48;
  const CARD = 300; // letters a card may hold: a name, a size, a date, a length, a few words
  const site = (h) => h.split(".").slice(-2).join("."), here = location.href.split("#")[0], put = document.documentElement;
  const groups = new Map();
  for (const a of document.querySelectorAll("a[href]")) {
    let u; try { u = new URL(a.href); } catch { continue; }
    const to = u.href.split("#")[0], parts = u.pathname.split("/").filter(Boolean);
    if (!/^https?:$/.test(u.protocol) || to === here || site(u.hostname) !== site(location.hostname) || !parts.length) continue;
    if (u.pathname === location.pathname) continue;
    // "/v/abc" and "/i/def" are the same kind of place: sites use one letter for videos and another for pictures.
    const shape = u.hostname + "/" + parts.slice(0, -1).map((p) => (p.length === 1 ? "?" : /^\d+$/.test(p) ? "#" : p)).join("/") + "/" + parts.length + (u.search ? "?" : "");
    if (!groups.has(shape)) groups.set(shape, new Map());
    const g = groups.get(shape); if (!g.has(to)) g.set(to, []); g.get(to).push(a);
  }
  const text = (e) => (e.innerText || e.textContent || "").replace(DATE, " ");
  const read = (to, links, all) => {
    // The card is the largest box around the link that holds no other card's link. A card says little: a box with a
    // lot of text is a stretch of the page, and a size or a length in it belongs to whatever the text is about.
    let card = links[0];
    for (let up = card.parentElement, n = 0; up && up !== document.body && n < 8; up = up.parentElement, n++) {
      if ([...up.querySelectorAll("a[href]")].some((x) => { const h = x.href.split("#")[0]; return h !== to && all.has(h); })) break;
      if ((up.textContent || "").trim().length > CARD) break;
      card = up;
    }
    const every = [card, ...card.querySelectorAll("*")].slice(0, 80), said = [text(card)], marks = [];
    for (const e of every) {
      for (const k of ["title", "alt", "aria-label", "data-name", "data-filename", "data-title", "download"]) { const v = e.getAttribute(k); if (v) said.push(v); }
      for (const k of ["class", "id", "data-type", "data-kind", "data-icon", "alt", "aria-label"]) { const v = e.getAttribute(k); if (v) marks.push(v); }
    }
    const path = new URL(to).pathname, last = decodeURIComponent(path.split("/").pop().replace(/%(?![0-9a-f]{2})/gi, "%25")), words = said.join("\n");
    const name = (NAME.exec(words) || NAME.exec(last) || [""])[0].trim(), size = SIZE.exec(words), long = LONG.exec(text(card)), mark = marks.join(" ");
    // An icon or a logo (a sign-in button's, a site's) is no picture of a thing.
    const img = [...card.querySelectorAll("img")].find((i) => !tiny(i)), back = every.map((e) => /url\(["']?(https?:[^"')]+)/.exec(e.style && e.style.backgroundImage || "")).find(Boolean);
    const picture = img ? img.currentSrc || img.dataset.src || img.src : back ? back[1] : "";
    const kind = VIDEO.test(name) ? "video" : SOUND.test(name) ? "sound" : PICTURE.test(name) ? "picture" : name ? "file"
      : long || /\/(v|videos?|watch|embed|clips?|movies?)\//i.test(path) || /(^|[^a-z])(video|videos|film|play|movie|duration)([^a-z]|$)/i.test(mark) ? "video" : /\/(i|images?|photos?|pictures?)\//i.test(path) || /(^|[^a-z])(image|photo|picture)([^a-z]|$)/i.test(mark) ? "picture" : "";
    const bytes = size ? Math.round(parseFloat(size[1].replace(",", ".")) * 1024 ** (" KMGT".indexOf(size[2].toUpperCase()))) : 0;
    const seconds = long ? long[1].split(":").reduce((t, n) => t * 60 + +n, 0) : 0;
    const title = name || (card.querySelector("h1,h2,h3,h4,h5,[class*=title i],[class*=name i]") || links.find((l) => l.innerText.trim()) || { innerText: "" }).innerText.trim().split("\n")[0].slice(0, 200) || (img && img.alt) || "";
    return { url: to, name: title, picture: /^https?:/.test(picture) ? picture : "", size: bytes, seconds, kind, sure: !!(name || size), named: !!name, box: !!(img || back), told: !!kind, still: PICTURE.test(path), card };
  };
  let best = [];
  for (const g of groups.values()) {
    if (g.size > 3000) continue;
    const cards = [...g].map(([to, links]) => read(to, links, g)), sure = cards.filter((c) => c.sure).length, timed = cards.filter((c) => c.seconds && c.box).length;
    if (cards.every((c) => c.still)) continue; // small pictures of larger ones: the page itself holds those
    // At an album's address the pictures are enough, when nearly every one leads on, several say what they are, and the page has no large picture of its own.
    const own = () => [...document.images].some((i) => i.naturalWidth >= 500 && i.naturalHeight >= 300 && !cards.some((c) => c.card.contains(i)));
    const plain = cards.length > 1 && ALBUM.test(location.pathname) && cards.filter((c) => c.box).length / cards.length >= 0.8 && cards.filter((c) => c.told || c.sure).length / cards.length >= 0.5 && !document.querySelector("video") && !own();
    // Names and sizes are what files have. A length alone is also what "watch next" has, so it needs an album's address.
    // One card alone is a wall only when it names its file: a lone size or length on a page is too easily something else.
    const wall = plain || sure / cards.length >= 0.6 && (cards.length > 1 || ALBUM.test(location.pathname) && cards[0].named) || cards.length > 1 && timed / cards.length >= 0.6 && ALBUM.test(location.pathname) && !document.querySelector("video[src],video source");
    if (wall && cards.length > best.length) best = cards;
  }
  const next = [...document.querySelectorAll("a[rel~=next],link[rel~=next],a[href*='page=' i],a[href*='/page/' i]")].find((a) => {
    const n = (u) => +((/(?:[?&]page=|\/page\/)(\d+)/i.exec(u) || [0, 1])[1]);
    return a.rel && /\bnext\b/.test(a.rel) || a.href.split("?")[0].replace(/\/page\/\d+/, "") === here.split("?")[0].replace(/\/page\/\d+/, "") && n(a.href) === n(here) + 1;
  });
  document.getElementById("siphon-wall")?.remove();
  if (!best.length) return 0;
  const s = document.createElement("script"); s.type = "application/json"; s.id = "siphon-wall";
  s.textContent = JSON.stringify({ next: next && next.href !== here ? next.href : "", cards: best.map(({ sure, named, box, told, still, card, ...c }) => c) }).replace(/</g, "\\u003c");
  put.appendChild(s);
  return best.length;
})()
