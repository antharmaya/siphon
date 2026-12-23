// The page's script is text to every other check. Here it is read as a program, so a broken one can't be deployed.
import { Script } from "node:vm";
import { renderHubPage } from "../src/ui.ts";

const html = await renderHubPage().text();
const code = /<script nonce="[^"]+">([^]*)<\/script>/.exec(html)?.[1];
if (!code) throw new Error("the page has no script");
// Inside a strict block two functions of one name are an error too; outside one, the second quietly replaces the first.
new Script(`"use strict";{${code}\n}`, { filename: "page.js" });
const ids = new Set([...html.replace(code, "").matchAll(/ id="([\w-]+)"/g)].map((m) => m[1]));
const asked = new Set([...code.matchAll(/\$\("#([\w-]+)"\)/g)].map((m) => m[1]));
const missing = [...asked].filter((id) => !ids.has(id));
if (missing.length)
	throw new Error(`the script asks for what isn't on the page: ${missing.join(", ")}`);
const drawn = Object.keys(JSON.parse(/const I = (\{.*?\});/s.exec(code)[1]));
const used = [...code.matchAll(/icon\("([\w-]+)"\)/g)]
	.map((m) => m[1])
	.filter((n) => !drawn.includes(n));
if (used.length) throw new Error(`no such icon: ${used.join(", ")}`);
console.log(`page: ${Math.round(html.length / 1024)} KB, script reads, ${asked.size} parts found`);
