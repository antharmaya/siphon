import { env } from "cloudflare:workers";
import { beforeAll, beforeEach, describe, expect, it } from "vite-plus/test";
import worker from "../src/index.ts";
import { runMaintenance } from "../src/maintenance.ts";
import type { Env } from "../src/types.ts";

const ctx = { waitUntil() {}, passThroughOnException() {} } as unknown as ExecutionContext;
const E = {
	...env,
	ACCESS_TEAM: "t.cloudflareaccess.com",
	ACCESS_AUD: "aud",
	R2_ACCOUNT_ID: "a",
	R2_BUCKET: "b",
	RELAY_URL: "",
	DEV_NO_ACCESS: "yes",
	R2_ACCESS_KEY_ID: "k",
	R2_SECRET_ACCESS_KEY: "s",
	RELAY_SECRET: "relay-secret",
	RELAY_MODE: "tunnel",
	RELAY_CONTAINER: undefined,
} as unknown as Env;
const PHONE = "a".repeat(40);
const OTHER = "b".repeat(40);
const LINK = "https://example.com/a-song";

async function ask(
	path: string,
	method = "GET",
	body?: unknown,
	headers: Record<string, string> = {},
) {
	const r = await worker.fetch!(
		new Request(`https://hub.example${path}`, {
			method,
			body: body === undefined ? undefined : JSON.stringify(body),
			headers: { "content-type": "application/json", "x-siphon": "1", ...headers },
		}) as never,
		E,
		ctx,
	);
	return { status: r.status, json: (await r.json()) as Record<string, any> };
}
const as = (token: string) => ({ authorization: `Bearer ${token}` });
const hash = async (t: string) =>
	[...new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(t)))]
		.map((b) => b.toString(16).padStart(2, "0"))
		.join("");

beforeAll(async () => {
	for (const sql of [
		`CREATE TABLE IF NOT EXISTS devices (id TEXT PRIMARY KEY, name TEXT NOT NULL, email TEXT NOT NULL, token_hash TEXT NOT NULL UNIQUE, created_at TEXT NOT NULL, last_seen TEXT, revoked_at TEXT)`,
		`CREATE TABLE IF NOT EXISTS pair_limits (bucket TEXT PRIMARY KEY, count INTEGER NOT NULL DEFAULT 0, updated_at TEXT NOT NULL)`,
		`CREATE TABLE IF NOT EXISTS relays (host TEXT PRIMARY KEY, kind TEXT NOT NULL DEFAULT 'box', version TEXT, seen_at TEXT NOT NULL)`,
		`CREATE TABLE IF NOT EXISTS jobs (id TEXT PRIMARY KEY, url TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'pending', stage TEXT, title TEXT, preset TEXT NOT NULL DEFAULT 'best', audio INTEGER NOT NULL DEFAULT 0, format TEXT, section TEXT, sponsorblock INTEGER NOT NULL DEFAULT 0, playlist INTEGER NOT NULL DEFAULT 0, dest TEXT NOT NULL DEFAULT 'r2', priority INTEGER NOT NULL DEFAULT 0, category TEXT, tags_json TEXT NOT NULL DEFAULT '[]', found_json TEXT NOT NULL DEFAULT '[]', tried_json TEXT NOT NULL DEFAULT '[]', chosen_json TEXT, files_json TEXT NOT NULL DEFAULT '[]', vault_ids_json TEXT NOT NULL DEFAULT '[]', remote_json TEXT NOT NULL DEFAULT '[]', logs_json TEXT NOT NULL DEFAULT '[]', size INTEGER, progress_json TEXT, error TEXT, added TEXT NOT NULL, started TEXT, finished TEXT, updated_at TEXT NOT NULL, created_by TEXT NOT NULL DEFAULT '', claimed_by TEXT)`,
		`CREATE TABLE IF NOT EXISTS vault_items (id TEXT PRIMARY KEY, job_id TEXT, device_id TEXT, r2_key TEXT NOT NULL UNIQUE, name TEXT NOT NULL, mime TEXT NOT NULL, size INTEGER NOT NULL, sha256 TEXT, source_url TEXT, source_kind TEXT, title TEXT, upload_id TEXT, status TEXT NOT NULL DEFAULT 'uploading', created_at TEXT NOT NULL, updated_at TEXT)`,
		`CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)`,
		`CREATE TABLE IF NOT EXISTS events (seq INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, payload_json TEXT NOT NULL, created_at TEXT NOT NULL)`,
	])
		await env.DB.prepare(sql).run();
	for (const [id, token] of [
		["p1", PHONE],
		["p2", OTHER],
	] as const)
		await env.DB.prepare(
			"INSERT OR IGNORE INTO devices (id, name, email, token_hash, created_at) VALUES (?1, ?1, 'me@example.com', ?2, '2026-12-23')",
		)
			.bind(id, await hash(token))
			.run();
});
beforeEach(async () => {
	await env.DB.prepare("DELETE FROM jobs").run();
});

describe("a link for the person's own phone", () => {
	const send = async () =>
		(
			await ask("/api/v1/jobs", "POST", {
				url: LINK,
				dest: "phone",
				audio: true,
				format: "from:https://open.example/x",
			})
		).json;

	it("waits for the phone, and no server takes it", async () => {
		const j = await send();
		expect([j.status, j.stage, j.dest, j.tried]).toEqual(["held", "phone", "phone", []]);
		const relay = await ask(
			"/api/relay/claim",
			"POST",
			{ host: "x", kind: "container" },
			{ "X-Siphon-Relay": "relay-secret" },
		);
		expect(relay.json.job).toBeNull();
		expect((await ask(`/api/v1/jobs/${j.id}/take`, "POST", {})).status).toBe(403); // the web page itself is no phone
	});

	it("goes to one phone, which says how it goes", async () => {
		const { id } = await send();
		const took = await ask(`/api/v1/jobs/${id}/take`, "POST", {}, as(PHONE));
		expect([took.status, took.json.status, took.json.stage, took.json.format]).toEqual([
			200,
			"active",
			"on phone",
			"from:https://open.example/x",
		]);
		expect((await ask(`/api/v1/jobs/${id}/take`, "POST", {}, as(OTHER))).status).toBe(409);
		expect(
			(await ask(`/api/v1/jobs/${id}/report`, "POST", { status: "done" }, as(OTHER))).status,
		).toBe(403);
		expect(
			(await ask(`/api/v1/jobs/${id}/report`, "POST", { status: "gone" }, as(PHONE))).status,
		).toBe(400);
		const half = await ask(
			`/api/v1/jobs/${id}/report`,
			"POST",
			{ status: "active", percent: 140 },
			as(PHONE),
		);
		expect(half.json.progress).toEqual({ percent: 100 });
		const done = await ask(
			`/api/v1/jobs/${id}/report`,
			"POST",
			{ status: "done", title: "A song", size: 4353113 },
			as(PHONE),
		);
		expect([
			done.json.status,
			done.json.title,
			done.json.size,
			done.json.vaultIds,
			done.json.progress,
		]).toEqual(["done", "A song", 4353113, [], null]);
	});

	it("tried again, it waits for a phone again, never for a server", async () => {
		const { id } = await send();
		await ask(`/api/v1/jobs/${id}/take`, "POST", {}, as(PHONE));
		await ask(
			`/api/v1/jobs/${id}/report`,
			"POST",
			{ status: "error", error: "no space left" },
			as(PHONE),
		);
		const again = await ask(`/api/v1/jobs/${id}/retry`, "POST", {});
		expect([again.json.status, again.json.stage, again.json.error, again.json.claimedBy]).toEqual([
			"held",
			"phone",
			null,
			null,
		]);
		expect((await ask(`/api/v1/jobs/${id}/take`, "POST", {}, as(OTHER))).status).toBe(200);
	});

	it("gives a phone a day, where a server gets two hours", async () => {
		const { id } = await send();
		await ask(`/api/v1/jobs/${id}/take`, "POST", {}, as(PHONE));
		const age = (h: number) =>
			env.DB.prepare("UPDATE jobs SET updated_at = ?1 WHERE id = ?2")
				.bind(new Date(Date.now() - h * 3_600_000).toISOString().slice(0, 19), id)
				.run();
		await age(5);
		await runMaintenance(E);
		expect((await ask(`/api/v1/jobs/${id}`)).json.status).toBe("active");
		await age(25);
		await runMaintenance(E);
		expect((await ask(`/api/v1/jobs/${id}`)).json.status).toBe("error");
	});
});

describe("choices that follow a person to every device", () => {
	const put = (shared: unknown) => ask("/api/v1/settings", "PATCH", { shared }, as(PHONE));

	it("keeps the one made last, whichever word arrives last", async () => {
		await put({ quality: { v: "small", at: 2000 }, accent: { v: "mint", at: 1000 } });
		const late = await put({ quality: { v: "best", at: 1500 }, accent: { v: "sky", at: 3000 } }); // an older word that was on its way
		expect(late.json.shared).toEqual({
			quality: { v: "small", at: 2000 },
			accent: { v: "sky", at: 3000 },
		});
		const others = await ask("/api/v1/settings", "PATCH", { concurrency: 3 }, as(PHONE));
		expect([others.json.concurrency, others.json.shared.quality.v]).toEqual([3, "small"]);
	});

	it("lets no wrong clock win for ever, and nothing strange in", async () => {
		const before = Date.now();
		const r = await put({
			names: { v: "maker", at: before + 9e9 },
			"Bad Key": { v: "x", at: 1 },
			big: { v: "x".repeat(300), at: 1 },
			deep: { v: { a: 1 }, at: 1 },
			none: null,
			when: { v: "x" },
		});
		expect(Object.keys(r.json.shared).sort()).toEqual(["accent", "names", "quality"]);
		expect(r.json.shared.names.at).toBeLessThanOrEqual(Date.now());
		await new Promise((ok) => setTimeout(ok, 5));
		expect((await put({ names: { v: "title", at: Date.now() } })).json.shared.names.v).toBe(
			"title",
		);
	});
});
