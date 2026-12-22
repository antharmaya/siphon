import { ICON, LOCKUP, MARK } from "./mark.ts";
import { CSS } from "./page.css.ts";
import { JS } from "./page.js.ts";

const icon = (d: string) =>
	`<svg class="i" viewBox="0 0 256 256" aria-hidden="true"><path d="${d}"/></svg>`;
const LOOK = icon(
	"M229.7 218.3 179.6 168.3a88.2 88.2 0 1 0-11.3 11.3l50 50.1a8 8 0 0 0 11.4-11.4ZM40 112a72 72 0 1 1 72 72 72.1 72.1 0 0 1-72-72Z",
);
const PHONE = icon(
	"M176 16H80a24 24 0 0 0-24 24v176a24 24 0 0 0 24 24h96a24 24 0 0 0 24-24V40a24 24 0 0 0-24-24Zm8 200a8 8 0 0 1-8 8H80a8 8 0 0 1-8-8V40a8 8 0 0 1 8-8h96a8 8 0 0 1 8 8ZM140 60a12 12 0 1 1-12-12 12 12 0 0 1 12 12Z",
);
const SHUT = icon(
	"M205.7 194.3a8 8 0 0 1-11.4 11.4L128 139.3l-66.3 66.4a8 8 0 0 1-11.4-11.4L116.7 128 50.3 61.7a8 8 0 0 1 11.4-11.4L128 116.7l66.3-66.4a8 8 0 0 1 11.4 11.4L139.3 128Z",
);
const LEFT = icon(
	"M165.7 202.3a8 8 0 0 1-11.4 11.4l-80-80a8 8 0 0 1 0-11.4l80-80a8 8 0 0 1 11.4 11.4L91.3 128Z",
);
const RIGHT = icon(
	"m181.7 133.7-80 80a8 8 0 0 1-11.4-11.4L164.7 128 90.3 53.7a8 8 0 0 1 11.4-11.4l80 80a8 8 0 0 1 0 11.4Z",
);

/** Your Siphon in a browser: a wall of what you kept, and a place to paste a link. */
export function renderHubPage(): Response {
	const nonce = btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(16))));
	const html = `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="theme-color" content="#000000">
<title>Siphon</title>
<link rel="icon" type="image/svg+xml" href="data:image/svg+xml,${encodeURIComponent(ICON)}">
<style nonce="${nonce}">${CSS}</style>
</head>
<body>
<header class="top">
	<div class="brand">${LOCKUP}</div>
	<form id="paste" class="paste" autocomplete="off">
		<input id="url" type="text" inputmode="url" enterkeyhint="go" spellcheck="false" autocapitalize="off" placeholder="Paste a link" aria-label="Paste a link">
		<input id="find" type="search" placeholder="Find something you kept" aria-label="Find something you kept" hidden>
		<button id="go" class="main" disabled>Get it</button>
	</form>
	<div class="acts">
		<button id="seek" class="round" aria-label="Find" aria-pressed="false">${LOOK}</button>
		<button id="devs" class="round" aria-label="Your phones">${PHONE}</button>
	</div>
</header>
<div class="how" role="radiogroup" aria-label="What to keep">
	<label><input type="radio" name="how" value="best" checked><span>Best there is</span></label>
	<label><input type="radio" name="how" value="small"><span>Smaller</span></label>
	<label><input type="radio" name="how" value="compat"><span>Plays anywhere</span></label>
	<label><input type="radio" name="how" value="sound"><span>Just the sound</span></label>
</div>
<div id="say" class="say" role="status" aria-live="polite"></div>
<main>
	<section id="none" class="empty" hidden>
		${MARK}
		<h1>Paste a link, and it's here on everything you own</h1>
		<p>Videos, pictures, songs and files. Your phone puts things here too.</p>
		<button id="join" class="soft">Add your phone</button>
	</section>
	<section id="wall" class="wall" aria-label="What you kept"></section>
	<div id="more"></div>
</main>
<dialog id="view" aria-labelledby="name">
	<div id="stage" class="stage"></div>
	<button id="prev" class="turn" aria-label="The one before"><i>${LEFT}</i></button>
	<button id="next" class="turn n" aria-label="The next one"><i>${RIGHT}</i></button>
	<div class="bar t"><button id="shut" class="round" aria-label="Back">${SHUT}</button><h2 id="name"></h2><span id="size"></span></div>
	<div class="bar b"><a id="save" class="main">Save here</a><a id="from" class="soft" target="_blank" rel="noopener noreferrer"></a><button id="del" class="soft">Delete</button></div>
</dialog>
<dialog id="phones" aria-label="Your phones">
	<h2>Your phones</h2>
	<p id="hint">What they save can land here, and what's here opens on them.</p>
	<div id="code" class="code" role="img" hidden></div>
	<div id="list"></div>
	<div class="foot"><button id="done" class="soft">Done</button><button id="add" class="main">Add a phone</button></div>
</dialog>
<script nonce="${nonce}">${JS}</script>
</body>
</html>`;
	return new Response(html, {
		headers: {
			"content-type": "text/html; charset=utf-8",
			"cache-control": "no-store",
			// Titles and names come from strangers' pages: nothing but this page's own script runs.
			"content-security-policy": `default-src 'none'; script-src 'nonce-${nonce}'; style-src 'nonce-${nonce}'; style-src-attr 'unsafe-inline'; img-src 'self' data:; media-src 'self'; frame-src 'self'; connect-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'`,
			"referrer-policy": "no-referrer",
			"x-content-type-options": "nosniff",
		},
	});
}
