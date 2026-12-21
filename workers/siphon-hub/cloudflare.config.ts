import { bindings, defineConfig } from "cf/config";
import * as entrypoint from "./src/index.ts" with { type: "cf-worker" };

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
			DEV_NO_ACCESS: bindings.text(""),
			R2_ACCESS_KEY_ID: bindings.secret(),
			R2_SECRET_ACCESS_KEY: bindings.secret(),
			RELAY_SECRET: bindings.secret(),
		},
	},
});
