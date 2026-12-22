import { env, exports } from "cloudflare:workers";
import { beforeAll, describe, expect, it } from "vite-plus/test";
import worker from "../src/index.ts";
import { normalizePairCode } from "../src/auth.ts";
import { inferNameFromResponse } from "../src/funnel.ts";
import { disposition } from "../src/vault.ts";
import type { Env } from "../src/types.ts";

function createTestCtx(): { ctx: ExecutionContext; flush: () => Promise<void> } {
	const tasks: Promise<unknown>[] = [];
	const ctx = {
		waitUntil(promise: Promise<unknown>) {
			tasks.push(promise);
		},
		passThroughOnException() {},
	} as unknown as ExecutionContext;
	return {
		ctx,
		flush: async () => {
			await Promise.all(tasks);
		},
	};
}

function testEnv(overrides: Partial<Env> = {}): Env {
	return {
		...env,
		ACCESS_TEAM: "cold-flower-d6b6.cloudflareaccess.com",
		ACCESS_AUD: "test-aud",
		R2_ACCOUNT_ID: "testaccountid",
		R2_BUCKET: "siphon-vault",
		RELAY_URL: "",
		DEV_NO_ACCESS: "yes",
		R2_ACCESS_KEY_ID: "test-r2-access-key",
		R2_SECRET_ACCESS_KEY: "test-r2-secret-key",
		RELAY_SECRET: "test-relay-secret",
		// Tests never start a real container; container dispatch has its own test with a fake.
		RELAY_MODE: "tunnel",
		RELAY_CONTAINER: undefined,
		...overrides,
	};
}

beforeAll(async () => {
	await env.DB.batch([
		env.DB.prepare(
			`CREATE TABLE IF NOT EXISTS devices (id TEXT PRIMARY KEY, name TEXT NOT NULL, email TEXT NOT NULL, token_hash TEXT NOT NULL UNIQUE, created_at TEXT NOT NULL, last_seen TEXT, revoked_at TEXT)`,
		),
		env.DB.prepare(
			`CREATE TABLE IF NOT EXISTS pair_codes (code_hash TEXT PRIMARY KEY, email TEXT NOT NULL, created_at TEXT NOT NULL, expires_at TEXT NOT NULL, used_at TEXT)`,
		),
		env.DB.prepare(
			`CREATE TABLE IF NOT EXISTS pair_failures (day TEXT PRIMARY KEY, count INTEGER NOT NULL DEFAULT 0)`,
		),
		env.DB.prepare(
			`CREATE TABLE IF NOT EXISTS jobs (id TEXT PRIMARY KEY, url TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'pending', stage TEXT, title TEXT, preset TEXT NOT NULL DEFAULT 'best', audio INTEGER NOT NULL DEFAULT 0, format TEXT, section TEXT, sponsorblock INTEGER NOT NULL DEFAULT 0, playlist INTEGER NOT NULL DEFAULT 0, dest TEXT NOT NULL DEFAULT 'r2', priority INTEGER NOT NULL DEFAULT 0, category TEXT, tags_json TEXT NOT NULL DEFAULT '[]', found_json TEXT NOT NULL DEFAULT '[]', tried_json TEXT NOT NULL DEFAULT '[]', chosen_json TEXT, files_json TEXT NOT NULL DEFAULT '[]', vault_ids_json TEXT NOT NULL DEFAULT '[]', remote_json TEXT NOT NULL DEFAULT '[]', logs_json TEXT NOT NULL DEFAULT '[]', size INTEGER, progress_json TEXT, error TEXT, added TEXT NOT NULL, started TEXT, finished TEXT, updated_at TEXT NOT NULL, created_by TEXT NOT NULL DEFAULT '', claimed_by TEXT)`,
		),
		env.DB.prepare(
			`CREATE TABLE IF NOT EXISTS vault_items (id TEXT PRIMARY KEY, job_id TEXT, device_id TEXT, r2_key TEXT NOT NULL UNIQUE, name TEXT NOT NULL, mime TEXT NOT NULL, size INTEGER NOT NULL, sha256 TEXT, source_url TEXT, source_kind TEXT, title TEXT, upload_id TEXT, status TEXT NOT NULL DEFAULT 'uploading', created_at TEXT NOT NULL, updated_at TEXT)`,
		),
		env.DB.prepare(
			`CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)`,
		),
		env.DB.prepare(
			`CREATE TABLE IF NOT EXISTS relays (host TEXT PRIMARY KEY, kind TEXT NOT NULL DEFAULT 'box', version TEXT, seen_at TEXT NOT NULL)`,
		),
		env.DB.prepare(
			`CREATE TABLE IF NOT EXISTS pair_limits (bucket TEXT PRIMARY KEY, count INTEGER NOT NULL DEFAULT 0, updated_at TEXT NOT NULL)`,
		),
		env.DB.prepare(
			`CREATE TABLE IF NOT EXISTS events (seq INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, payload_json TEXT NOT NULL, created_at TEXT NOT NULL)`,
		),
	]);
});

describe("siphon-hub auth, pairing, vault, and relay", () => {
	it("fails closed when unauthenticated while allowing /health", async () => {
		const h = await exports.default.fetch("https://siphon.antharmaya.com/health");
		expect(h.status).toBe(200);
		expect(await h.json()).toEqual({ ok: true, service: "siphon-hub" });

		const home = await exports.default.fetch("https://siphon.antharmaya.com/");
		expect(home.status).toBe(401);

		const jobs = await exports.default.fetch("https://siphon.antharmaya.com/api/v1/jobs");
		expect(jobs.status).toBe(401);

		const vault = await exports.default.fetch("https://siphon.antharmaya.com/api/vault/items");
		expect(vault.status).toBe(401);

		const relay = await exports.default.fetch("https://siphon.antharmaya.com/api/relay/claim", {
			method: "POST",
		});
		expect(relay.status).toBe(401);
	});

	it("pairs a phone cleanly, enforces revocation, and supports vault + relay flows", async () => {
		const e = testEnv();
		const { ctx, flush } = createTestCtx();

		// 1. Mint pairing code as Access owner
		const codeRes = await worker.fetch(
			new Request("https://siphon.antharmaya.com/api/pair/code", { method: "POST" }),
			e,
			ctx,
		);
		expect(codeRes.status).toBe(200);
		const { code } = (await codeRes.json()) as { code: string };
		expect(code).toMatch(/^[A-Z0-9]{5}-[A-Z0-9]{5}$/);

		// 2. Phone redeems pairing code -> gets Bearer token + Set-Cookie
		const strictEnv = testEnv({ DEV_NO_ACCESS: "" });
		const pairRes = await worker.fetch(
			new Request("https://siphon.antharmaya.com/api/pair", {
				method: "POST",
				headers: { "content-type": "application/json" },
				body: JSON.stringify({ code, name: "OnePlus 8T" }),
			}),
			strictEnv,
			ctx,
		);
		expect(pairRes.status).toBe(200);
		const pairData = (await pairRes.json()) as {
			ok: boolean;
			token: string;
			device: { id: string };
		};
		expect(pairData.ok).toBe(true);
		expect(pairData.token.length).toBe(64);
		expect(pairRes.headers.get("set-cookie")).toContain(`siphon=${pairData.token}`);

		const authHeaders = {
			authorization: `Bearer ${pairData.token}`,
			"content-type": "application/json",
		};

		// 3. Rejects private SSRF URLs on POST /api/v1/jobs
		const ssrfRes = await worker.fetch(
			new Request("https://siphon.antharmaya.com/api/v1/jobs", {
				method: "POST",
				headers: authHeaders,
				body: JSON.stringify({ url: "http://169.254.169.254/latest/meta-data/" }),
			}),
			strictEnv,
			ctx,
		);
		expect(ssrfRes.status).toBe(400);

		// 4. Creates a held/relay job -> Relay claims -> completes with Vault item
		const jobRes = await worker.fetch(
			new Request("https://siphon.antharmaya.com/api/v1/jobs", {
				method: "POST",
				headers: authHeaders,
				body: JSON.stringify({
					url: "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
					dest: "box-only",
				}),
			}),
			strictEnv,
			ctx,
		);
		expect(jobRes.status).toBe(201);
		const createdJob = (await jobRes.json()) as { id: string; status: string };
		expect(createdJob.status).toBe("pending");

		// Relay heartbeat & claim
		const relayHeaders = {
			"x-siphon-relay": strictEnv.RELAY_SECRET,
			"content-type": "application/json",
		};
		const hbRes = await worker.fetch(
			new Request("https://siphon.antharmaya.com/api/relay/heartbeat", {
				method: "POST",
				headers: relayHeaders,
				body: JSON.stringify({ host: "fed-laptop", version: "0.4.0" }),
			}),
			strictEnv,
			ctx,
		);
		expect(hbRes.status).toBe(200);

		const claimRes = await worker.fetch(
			new Request("https://siphon.antharmaya.com/api/relay/claim", {
				method: "POST",
				headers: relayHeaders,
			}),
			strictEnv,
			ctx,
		);
		expect(claimRes.status).toBe(200);
		const claimed = (await claimRes.json()) as { job: { id: string; status: string } };
		expect(claimed.job.id).toBe(createdJob.id);
		expect(claimed.job.status).toBe("active");

		// 5. Interface 2 Vault multipart initiation + R2 direct upload simulation + complete + signed URL + stream
		const initUpRes = await worker.fetch(
			new Request("https://siphon.antharmaya.com/api/vault/uploads", {
				method: "POST",
				headers: authHeaders,
				body: JSON.stringify({
					name: "clip.mp4",
					size: 12,
					mime: "video/mp4",
					jobId: createdJob.id,
					job: {
						url: "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
						source: "ytdlp",
						title: "Clip",
					},
				}),
			}),
			strictEnv,
			ctx,
		);
		expect(initUpRes.status).toBe(200);
		const up = (await initUpRes.json()) as {
			id: string;
			key: string;
			uploadId: string;
			parts: Array<{ n: number; url: string }>;
		};
		expect(up.parts.length).toBe(1);
		expect(up.parts[0].url).toContain("X-Amz-Signature=");

		// Upload part bytes directly via Miniflare R2 multipart handle (simulating phone PUT to presigned S3 URL)
		const payload = new TextEncoder().encode("siphon-video");
		const uploadedPart = await env.VAULT.resumeMultipartUpload(up.key, up.uploadId).uploadPart(
			1,
			payload,
		);

		const compRes = await worker.fetch(
			new Request(`https://siphon.antharmaya.com/api/vault/uploads/${up.id}/complete`, {
				method: "POST",
				headers: authHeaders,
				body: JSON.stringify({ parts: [{ n: 1, etag: uploadedPart.etag }] }),
			}),
			strictEnv,
			ctx,
		);
		expect(compRes.status).toBe(200);
		const compData = (await compRes.json()) as { id: string; size: number };
		expect(compData.size).toBe(12);

		// Relay marks job done pointing to vault item
		const doneRes = await worker.fetch(
			new Request(`https://siphon.antharmaya.com/api/relay/jobs/${createdJob.id}/complete`, {
				method: "POST",
				headers: relayHeaders,
				body: JSON.stringify({
					title: "Clip",
					vaultIds: [up.id],
					files: [up.key],
					size: 12,
					tried: [["ytdlp", "ok"]],
					chosen: { source: "ytdlp", kind: "video", note: "best" },
				}),
			}),
			strictEnv,
			ctx,
		);
		expect(doneRes.status).toBe(200);

		// Range stream + signed URL check
		const urlRes = await worker.fetch(
			new Request(`https://siphon.antharmaya.com/api/vault/items/${up.id}/url`, {
				headers: authHeaders,
			}),
			strictEnv,
			ctx,
		);
		expect(urlRes.status).toBe(200);
		const urlJson = (await urlRes.json()) as { url: string };
		expect(urlJson.url).toContain("X-Amz-Signature=");

		const rangeRes = await worker.fetch(
			new Request(`https://siphon.antharmaya.com/api/vault/items/${up.id}/file`, {
				headers: { ...authHeaders, range: "bytes=0-5" },
			}),
			strictEnv,
			ctx,
		);
		expect(rangeRes.status).toBe(206);
		expect(await rangeRes.text()).toBe("siphon");

		// 6. Revoke device token -> old Bearer stops working immediately
		const revRes = await worker.fetch(
			new Request(`https://siphon.antharmaya.com/api/devices/${pairData.device.id}`, {
				method: "DELETE",
			}),
			e,
			ctx,
		);
		expect(revRes.status).toBe(200);

		const afterRevoke = await worker.fetch(
			new Request("https://siphon.antharmaya.com/api/vault/items", { headers: authHeaders }),
			strictEnv,
			ctx,
		);
		expect(afterRevoke.status).toBe(401);

		await flush();
	});

	it("validates helper normalization rules", () => {
		expect(normalizePairCode("ab23-cd45-ef")).toBe("AB23CD45EF");
		const headers = new Headers({
			"content-disposition": 'attachment; filename="hello world.mp4"',
		});
		expect(inferNameFromResponse("https://cdn.example/x", headers)).toBe("hello world.mp4");
	});

	it("serves a page that runs nothing but its own script", async () => {
		const res = await worker.fetch(
			new Request("https://siphon.antharmaya.com/"),
			testEnv(),
			createTestCtx().ctx,
		);
		expect(res.status).toBe(200);
		const csp = res.headers.get("content-security-policy") || "";
		const nonce = /script-src 'nonce-([^']+)'/.exec(csp)?.[1];
		const html = await res.text();
		expect(nonce).toBeTruthy();
		expect(html).toContain(`<script nonce="${nonce}">`);
		expect(html.match(/<script/g)?.length).toBe(1);
		expect(html.replace(/<script[^]*<\/script>/, "")).not.toMatch(/ on\w+=|vault|relay|R2/i);
	});

	it("opens files named in any script, and lets none of them run", async () => {
		expect(disposition("inline", "కళ్యాణి.mp4")).toBe(
			"inline; filename=\"_______.mp4\"; filename*=UTF-8''%E0%B0%95%E0%B0%B3%E0%B1%8D%E0%B0%AF%E0%B0%BE%E0%B0%A3%E0%B0%BF.mp4",
		);
		for (const [id, name, mime, held] of [
			["v_te", "కళ్యాణి.mp4", "video/mp4", false],
			["v_html", "page.html", "text/html", true],
			["v_svg", "art.svg", "image/svg+xml", true],
		] as const) {
			await env.VAULT.put(id, "x");
			await env.DB.prepare(
				"INSERT INTO vault_items (id, r2_key, name, mime, size, status, created_at, updated_at) VALUES (?1, ?1, ?2, ?3, 1, 'ready', '2026-12-22T00:00:00', '')",
			)
				.bind(id, name, mime)
				.run();
			const res = await worker.fetch(
				new Request(`https://siphon.antharmaya.com/api/vault/items/${id}/file`),
				testEnv(),
				createTestCtx().ctx,
			);
			expect(res.status).toBe(200);
			expect(res.headers.get("x-content-type-options")).toBe("nosniff");
			expect((res.headers.get("content-security-policy") || "").startsWith("sandbox")).toBe(held);
			await res.arrayBuffer();
		}
	});
});
