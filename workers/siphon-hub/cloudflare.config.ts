import { bindings, defineConfig, defineContainer, exports, triggers } from "cf/config";
import * as entrypoint from "./src/index.ts" with { type: "cf-worker" };

// Relay for jobs the edge can't do (full yt-dlp, ffmpeg). One instance, started on
// demand by RelayContainer (src/container.ts), "basic" size, asleep after 1 idle minute,
// awake at most RELAY_MONTH_HOURS a billing month (a few cents past the plan at most).
// The image builds from the repo root so it installs this repo's own siphon package.
const relayContainer = defineContainer({
	name: "siphon-relay",
	schedulingPolicy: "durable-object",
	images: {
		relay: {
			dockerfile: "./container/Dockerfile",
			buildContext: "../..",
		},
	},
});

export default defineConfig({
	worker: {
		name: "siphon-hub",
		compatibilityDate: "2026-12-08",
		compatibilityFlags: ["nodejs_compat"],
		entrypoint,
		domains: ["siphon.antharmaya.com"],
		env: {
			DB: bindings.d1({
				id: "ccde3beb-7905-4662-935c-d7c6d0d9f5a1",
				name: "siphon-db",
			}),
			VAULT: bindings.r2({
				name: "siphon-vault",
			}),
			ACCESS_TEAM: bindings.text("cold-flower-d6b6.cloudflareaccess.com"),
			ACCESS_AUD: bindings.text("11780eb90fb4ed095e9973607e1644374c20b1d48888214285547565cf78f3dc"),
			R2_ACCOUNT_ID: bindings.text("e3439fed5411b4bbf345612eb1ff9f40"),
			R2_BUCKET: bindings.text("siphon-vault"),
			RELAY_URL: bindings.text("https://box-relay.antharmaya.com"),
			// "container" runs hard jobs in RelayContainer; "tunnel" sends them to the laptop.
			RELAY_MODE: bindings.text("container"),
			HUB_URL: bindings.text("https://siphon.antharmaya.com"),
			RELAY_MONTH_HOURS: bindings.text("3"),
			RELAY_CONTAINER: bindings.durableObject({
				worker: "siphon-hub",
				exportName: "RelayContainer",
			}),
			DEV_NO_ACCESS: bindings.text(""),
			R2_ACCESS_KEY_ID: bindings.secret(),
			R2_SECRET_ACCESS_KEY: bindings.secret(),
			RELAY_SECRET: bindings.secret(),
		},
		exports: {
			RelayContainer: exports.durableObject({
				storage: "sqlite",
				container: relayContainer,
			}),
		},
		// Daily at 03:17 UTC: abort abandoned vault uploads, fail stuck relay jobs.
		triggers: [triggers.scheduled({ schedule: "17 3 * * *" })],
	},
	containers: [relayContainer],
});
