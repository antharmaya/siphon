import { env } from "cloudflare:workers";
import { beforeAll, beforeEach, describe, expect, it } from "vite-plus/test";
import worker from "../src/index.ts";
import { relayHasWork } from "../src/container.ts";
import { runMaintenance } from "../src/maintenance.ts";
import { ContainerRelay, TunnelRelay, getRelayBackend } from "../src/relay.ts";
import type { Env } from "../src/types.ts";

const SCHEMA = [
	`CREATE TABLE IF NOT EXISTS devices (id TEXT PRIMARY KEY, name TEXT NOT NULL, email TEXT NOT NULL, token_hash TEXT NOT NULL UNIQUE, created_at TEXT NOT NULL, last_seen TEXT, revoked_at TEXT)`,
	`CREATE TABLE IF NOT EXISTS pair_codes (code_hash TEXT PRIMARY KEY, email TEXT NOT NULL, created_at TEXT NOT NULL, expires_at TEXT NOT NULL, used_at TEXT)`,
	`CREATE TABLE IF NOT EXISTS pair_limits (bucket TEXT PRIMARY KEY, count INTEGER NOT NULL DEFAULT 0, updated_at TEXT NOT NULL)`,
	`CREATE TABLE IF NOT EXISTS jobs (id TEXT PRIMARY KEY, url TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'pending', stage TEXT, title TEXT, preset TEXT NOT NULL DEFAULT 'best', audio INTEGER NOT NULL DEFAULT 0, format TEXT, section TEXT, sponsorblock INTEGER NOT NULL DEFAULT 0, playlist INTEGER NOT NULL DEFAULT 0, dest TEXT NOT NULL DEFAULT 'r2', priority INTEGER NOT NULL DEFAULT 0, category TEXT, tags_json TEXT NOT NULL DEFAULT '[]', found_json TEXT NOT NULL DEFAULT '[]', tried_json TEXT NOT NULL DEFAULT '[]', chosen_json TEXT, files_json TEXT NOT NULL DEFAULT '[]', vault_ids_json TEXT NOT NULL DEFAULT '[]', remote_json TEXT NOT NULL DEFAULT '[]', logs_json TEXT NOT NULL DEFAULT '[]', size INTEGER, progress_json TEXT, error TEXT, added TEXT NOT NULL, started TEXT, finished TEXT, updated_at TEXT NOT NULL, created_by TEXT NOT NULL DEFAULT '', claimed_by TEXT)`,
	`CREATE TABLE IF NOT EXISTS vault_items (id TEXT PRIMARY KEY, job_id TEXT, device_id TEXT, r2_key TEXT NOT NULL UNIQUE, name TEXT NOT NULL, mime TEXT NOT NULL, size INTEGER NOT NULL, sha256 TEXT, source_url TEXT, source_kind TEXT, title TEXT, upload_id TEXT, status TEXT NOT NULL DEFAULT 'uploading', created_at TEXT NOT NULL, updated_at TEXT)`,
	`CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)`,
	`CREATE TABLE IF NOT EXISTS relays (host TEXT PRIMARY KEY, kind TEXT NOT NULL DEFAULT 'box', version TEXT, seen_at TEXT NOT NULL)`,
	`CREATE TABLE IF NOT EXISTS events (seq INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, payload_json TEXT NOT NULL, created_at TEXT NOT NULL)`,
];

const iso = (msAgo: number) => new Date(Date.now() - msAgo).toISOString().slice(0, 19);
const HOUR = 60 * 60_000;

function testEnv(overrides: Partial<Env> = {}): Env {
	return {
		...env,
		ACCESS_TEAM: "cold-flower-d6b6.cloudflareaccess.com",
		ACCESS_AUD: "test-aud",
		R2_ACCOUNT_ID: "testaccountid",
		R2_BUCKET: "siphon-vault",
		RELAY_URL: "",
		DEV_NO_ACCESS: "",
		R2_ACCESS_KEY_ID: "k",
		R2_SECRET_ACCESS_KEY: "s",
		RELAY_SECRET: "test-relay-secret",
		RELAY_MODE: "tunnel",
		RELAY_CONTAINER: undefined,
		...overrides,
	};
}

const ctx = { waitUntil() {}, passThroughOnException() {} } as unknown as ExecutionContext;

async function insertJob(id: string, status: string, added: string, updated: string) {
	await env.DB.prepare(
		"INSERT INTO jobs (id, url, status, added, updated_at) VALUES (?1, 'https://example.com/v', ?2, ?3, ?4)",
	)
		.bind(id, status, added, updated)
		.run();
}

beforeAll(async () => {
	await env.DB.batch(SCHEMA.map((s) => env.DB.prepare(s)));
});

beforeEach(async () => {
	await env.DB.batch(
		["jobs", "vault_items", "pair_limits", "pair_codes", "events", "relays"].map((t) =>
			env.DB.prepare(`DELETE FROM ${t}`),
		),
	);
});

describe("pairing limits", () => {
	const tryPair = (ip: string, code: string) =>
		worker.fetch(
			new Request("https://siphon.antharmaya.com/api/pair", {
				method: "POST",
				headers: { "content-type": "application/json", "cf-connecting-ip": ip },
				body: JSON.stringify({ code, name: "Test" }),
			}),
			testEnv(),
			ctx,
		);

	it("blocks one network after 5 wrong codes without locking out anyone else", async () => {
		for (let i = 0; i < 5; i++) {
			expect((await tryPair("198.51.100.7", "WRONGCODE2")).status).toBe(401);
		}
		expect((await tryPair("198.51.100.7", "WRONGCODE2")).status).toBe(429);
		// A different network still gets a normal answer, and a real code still pairs.
		expect((await tryPair("203.0.113.9", "WRONGCODE2")).status).toBe(401);

		const mint = await worker.fetch(
			new Request("https://siphon.antharmaya.com/api/pair/code", { method: "POST" }),
			testEnv({ DEV_NO_ACCESS: "yes" }),
			ctx,
		);
		const { code } = (await mint.json()) as { code: string };
		const ok = await tryPair("203.0.113.9", code);
		expect(ok.status).toBe(200);
	});
});

describe("daily maintenance", () => {
	it("aborts abandoned uploads, fails stuck relay jobs and keeps live ones", async () => {
		const mpu = await env.VAULT.createMultipartUpload("u/dev/old/a.mp4");
		const rows = [
			["v_old", "u/dev/old/a.mp4", mpu.uploadId, "uploading", iso(30 * HOUR)],
			["v_bogus", "u/dev/bogus/b.mp4", "not-a-real-upload", "uploading", iso(30 * HOUR)],
			["v_new", "u/dev/new/c.mp4", "x", "uploading", iso(1 * HOUR)],
			["v_aborted", "u/dev/ab/d.mp4", "y", "aborted", iso(1 * HOUR)],
			["v_ready", "u/dev/ok/e.mp4", null, "ready", iso(48 * HOUR)],
		];
		for (const [id, key, up, status, at] of rows) {
			await env.DB.prepare(
				"INSERT INTO vault_items (id, r2_key, name, mime, size, upload_id, status, created_at, updated_at) VALUES (?1, ?2, 'f', 'video/mp4', 10, ?3, ?4, ?5, ?5)",
			)
				.bind(id, key, up, status, at)
				.run();
		}
		await insertJob("stuck", "active", iso(5 * HOUR), iso(3 * HOUR));
		await insertJob("busy", "active", iso(5 * HOUR), iso(0.1 * HOUR));
		await insertJob("done", "done", iso(5 * HOUR), iso(4 * HOUR));

		const report = await runMaintenance(testEnv());
		expect(report.rowsRemoved).toBe(3);
		expect(report.uploadsAborted).toBe(1);
		expect(report.jobsFailed).toBe(1);

		const left = await env.DB.prepare("SELECT id FROM vault_items ORDER BY id").all<{
			id: string;
		}>();
		expect(left.results.map((r) => r.id)).toEqual(["v_new", "v_ready"]);
		const jobs = await env.DB.prepare("SELECT id, status FROM jobs ORDER BY id").all<{
			id: string;
			status: string;
		}>();
		expect(Object.fromEntries(jobs.results.map((r) => [r.id, r.status]))).toEqual({
			busy: "active",
			done: "done",
			stuck: "error",
		});
	});
});

describe("relay selection and keep-alive", () => {
	it("uses the tunnel unless a container is bound and selected", () => {
		expect(getRelayBackend(testEnv())).toBeInstanceOf(TunnelRelay);
		const fakeNs = { getByName: () => ({ wake: async () => ({ started: true }) }) };
		const withContainer = testEnv({
			RELAY_MODE: "container",
			RELAY_CONTAINER: fakeNs as unknown as Env["RELAY_CONTAINER"],
		});
		expect(getRelayBackend(withContainer)).toBeInstanceOf(ContainerRelay);
		expect(getRelayBackend({ ...withContainer, RELAY_MODE: "tunnel" })).toBeInstanceOf(TunnelRelay);
	});

	it("dispatches to the container and queues the job if it won't start", async () => {
		const job = { id: "j1", url: "https://example.com/v" } as never;
		const up = new ContainerRelay(
			testEnv({
				RELAY_CONTAINER: {
					getByName: () => ({ wake: async () => ({ started: true }) }),
				} as unknown as Env["RELAY_CONTAINER"],
			}),
		);
		expect(await up.dispatch(job)).toEqual({ woken: true, note: "started container relay" });

		const down = new ContainerRelay(
			testEnv({
				RELAY_CONTAINER: {
					getByName: () => ({
						wake: async () => {
							throw new Error("no capacity");
						},
					}),
				} as unknown as Env["RELAY_CONTAINER"],
			}),
		);
		const res = await down.dispatch(job);
		expect(res.woken).toBe(false);
		expect(res.note).toContain("queued");
		expect((await down.health()).mode).toBe("container");
	});

	it("stays awake only for recent pending or progressing jobs", async () => {
		expect(await relayHasWork(env.DB)).toBe(false);
		await insertJob("old-pending", "pending", iso(3 * HOUR), iso(3 * HOUR));
		await insertJob("silent", "active", iso(1 * HOUR), iso(0.5 * HOUR));
		expect(await relayHasWork(env.DB)).toBe(false);
		await insertJob("fresh", "pending", iso(0.01 * HOUR), iso(0.01 * HOUR));
		expect(await relayHasWork(env.DB)).toBe(true);
	});
});

describe("several relays", () => {
	const relayCall = (path: string, body: unknown) =>
		worker.fetch(
			new Request(`https://siphon.antharmaya.com/api/relay/${path}`, {
				method: "POST",
				headers: { "content-type": "application/json", "x-siphon-relay": testEnv().RELAY_SECRET },
				body: JSON.stringify(body),
			}),
			testEnv(),
			ctx,
		);

	it("keeps one heartbeat per relay and records which relay claimed each job", async () => {
		expect(
			(await relayCall("heartbeat", { host: "fed", kind: "box", version: "0.4.0" })).status,
		).toBe(200);
		expect(
			(await relayCall("heartbeat", { host: "relay", kind: "container", version: "0.4.1" })).status,
		).toBe(200);

		const health = await new TunnelRelay(testEnv()).health();
		expect(health.online).toBe(true);
		expect(health.relays.map((r) => `${r.kind}:${r.host}`).sort()).toEqual([
			"box:fed",
			"container:relay",
		]);

		await insertJob("j1", "pending", iso(0.01 * HOUR), iso(0.01 * HOUR));
		const res = (await (await relayCall("claim", { host: "relay", kind: "container" })).json()) as {
			job: { id: string; claimedBy: string };
		};
		expect(res.job.id).toBe("j1");
		expect(res.job.claimedBy).toBe("container:relay");

		await insertJob("j2", "pending", iso(0.01 * HOUR), iso(0.01 * HOUR));
		const old = (await (await relayCall("claim", {})).json()) as { job: { claimedBy: string } };
		expect(old.job.claimedBy).toBe("box:box");
	});
});

describe("relay allowance", () => {
	const at = (s: string) => Date.parse(s);
	it("the billing month turns on the 22nd", async () => {
		const { billingMonth } = await import("../src/container.ts");
		expect(billingMonth(at("2026-12-21T23:59:00Z"))).toBe("2026-11");
		expect(billingMonth(at("2026-12-22T00:00:00Z"))).toBe("2026-12");
		expect(billingMonth(at("2027-01-05T00:00:00Z"))).toBe("2026-12");
		expect(billingMonth(at("2027-01-22T00:00:00Z"))).toBe("2027-01");
	});
	it("counts awake time, never a long sleep, and starts over each month", async () => {
		const { tick, KEEPALIVE_MS, IDLE_TIMEOUT_MS } = await import("../src/container.ts");
		const t0 = at("2026-12-25T10:00:00Z");
		let m = tick(undefined, t0);
		expect(m.ms).toBe(0);
		m = tick(m, t0 + KEEPALIVE_MS);
		expect(m.ms).toBe(KEEPALIVE_MS);
		m = tick(m, t0 + 10 * 60 * 60_000); // slept for hours in between
		expect(m.ms).toBe(2 * KEEPALIVE_MS + IDLE_TIMEOUT_MS);
		m = tick(m, at("2027-01-22T01:00:00Z"));
		expect(m.month).toBe("2027-01");
		expect(m.ms).toBe(0);
	});
	it("reads the limit in hours, with a default", async () => {
		const { monthLimitMs, DEFAULT_MONTH_HOURS } = await import("../src/container.ts");
		expect(monthLimitMs("3")).toBe(3 * HOUR);
		expect(monthLimitMs("0.5")).toBe(HOUR / 2);
		expect(monthLimitMs(undefined)).toBe(DEFAULT_MONTH_HOURS * HOUR);
		expect(monthLimitMs("nonsense")).toBe(DEFAULT_MONTH_HOURS * HOUR);
	});
	it("a job the resting relay can't take goes back to the person", async () => {
		await insertJob("rest1", "pending", iso(0), iso(0));
		const ns = {
			getByName: () => ({
				wake: async () => {
					throw new Error("relay allowance used");
				},
			}),
		};
		const relay = new ContainerRelay(testEnv({ RELAY_CONTAINER: ns as never }));
		const row = await env.DB.prepare("SELECT * FROM jobs WHERE id = 'rest1'").first();
		const r = await relay.dispatch(row as never);
		expect(r.woken).toBe(false);
		const after = await env.DB.prepare("SELECT status, error FROM jobs WHERE id = 'rest1'").first<{
			status: string;
			error: string;
		}>();
		expect(after?.status).toBe("error");
		expect(after?.error).toContain("phone or computer");
	});
});
