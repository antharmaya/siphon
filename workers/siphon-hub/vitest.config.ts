import { cloudflareTest } from "@cloudflare/vitest-plugin";
import { defineConfig } from "vite-plus";

// Unit tests never start the relay container (no Docker needed); the laptop test covers it.

export default defineConfig({
	plugins: [cloudflareTest({ config: true, containers: false })],
});
