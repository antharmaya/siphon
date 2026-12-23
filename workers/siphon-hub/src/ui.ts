import { ICONS } from "./icons.ts";
import { ICON, LOCKUP, MARK } from "./mark.ts";
import { CSS } from "./page.css.ts";
import { JS } from "./page.js.ts";

const icon = (name: keyof typeof ICONS) =>
	`<svg class="i" viewBox="0 0 256 256" aria-hidden="true"><path d="${ICONS[name]}"/></svg>`;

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
		<button id="go" class="main" disabled>Download</button>
	</form>
	<div class="acts">
		<button id="seek" class="round" aria-label="Find" aria-pressed="false">${icon("find")}</button>
		<button id="devs" class="round" aria-label="Your phones">${icon("phone")}</button>
	</div>
</header>
<div class="how" role="radiogroup" aria-label="What to keep">
	<label><input type="radio" name="how" value="best" checked><span>Best there is</span></label>
	<label><input type="radio" name="how" value="small"><span>Smaller</span></label>
	<label><input type="radio" name="how" value="compat"><span>Plays anywhere</span></label>
	<label><input type="radio" name="how" value="sound"><span>Just the sound</span></label>
	<button id="mine" type="button" class="mine" aria-pressed="false">${icon("phone")}On my phone</button>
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
<dialog id="view" aria-label="Viewer">
	<div id="stage" class="stage" tabindex="-1" autofocus></div>
	<button id="prev" class="turn" tabindex="-1" aria-label="The one before"><i>${icon("left")}</i></button>
	<button id="next" class="turn n" tabindex="-1" aria-label="The next one"><i>${icon("right")}</i></button>
	<div id="held" class="pill top" role="status" hidden></div>
	<div id="jumped" class="pill side" role="status" hidden></div>
	<header class="bar">
		<button id="shut" class="round dark" aria-label="Back">${icon("back")}</button>
		<div class="who"><h2 class="name"></h2><p class="whence"></p></div>
		<button id="rate" class="rate">1×</button>
		<button id="full" class="round dark" aria-label="Fill the screen">${icon("big")}</button>
	</header>
	<footer id="deck" class="deck">
		<div id="pace" class="pace" hidden>
			<b id="says">1×</b>
			<canvas id="dial" role="slider" tabindex="0" aria-label="Speed" aria-valuemin="0.2" aria-valuemax="3"></canvas>
			<canvas id="strip" aria-hidden="true" hidden></canvas>
			<div class="under"><button id="usual" class="soft">Normal speed</button><button id="swap" class="round"></button></div>
		</div>
		<div class="said"><h2 class="name"></h2><p class="whence"></p></div>
		<div id="facts" class="facts" hidden></div>
		<div id="plays" class="plays">
			<div id="line" class="line" role="slider" tabindex="0" aria-label="Where it is" aria-valuemin="0" aria-valuemax="100"><i></i><b></b></div>
			<div class="time"><span id="now">0:00</span><span id="all">0:00</span></div>
		</div>
		<div class="keys">
			<div class="l"><button id="hush" class="round none">${icon("loud")}</button><div id="loud" class="loud" aria-hidden="true"><i></i></div></div>
			<div class="c"><button id="ago" class="none" aria-label="Back 10 seconds">${icon("ago")}</button><button id="play" class="go">${icon("play")}</button><button id="ahead" class="none" aria-label="Forward 10 seconds">${icon("ahead")}</button></div>
			<div class="acts"><a id="save" class="act">${icon("save")}<span>Save</span></a><button id="info" class="act">${icon("info")}<span>Details</span></button><button id="del" class="act">${icon("trash")}<span>Delete</span></button></div>
		</div>
	</footer>
</dialog>
<dialog id="phones" aria-label="Your phones">
	<h2>Your phones</h2>
	<p id="hint">What they save can land here, and what's here opens on them.</p>
	<div id="code" class="code" role="img" hidden></div>
	<div id="list"></div>
	<div class="foot"><button id="done" class="soft">Done</button><button id="add" class="main">Add a phone</button></div>
</dialog>
<script nonce="${nonce}">${JS.replace("/*ICONS*/", () => JSON.stringify(ICONS))}</script>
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
