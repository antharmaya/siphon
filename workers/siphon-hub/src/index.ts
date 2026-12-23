import {
	authenticate,
	createPairCode,
	redeemPairCode,
	verifyAccessJwt,
	verifyRelaySecret,
} from "./auth.ts";
import { assertSafeHttpUrl, tryEdgeFunnel } from "./funnel.ts";
import {
	getRelayBackend,
	handleRelayClaim,
	handleRelayComplete,
	handleRelayFail,
	PHONE_WAITS,
	reportFromPhone,
	takeOnPhone,
	waitForPhone,
	handleRelayHeartbeat,
	handleRelayProgress,
	serializeJob,
} from "./relay.ts";
import { type Env, type JobRow, errResp, jsonResp, nowIso, randomHex } from "./types.ts";
import { runMaintenance } from "./maintenance.ts";
import { renderHubPage } from "./ui.ts";
import {
	abortVaultUpload,
	appendEvent,
	completeVaultUpload,
	createVaultUpload,
	deleteVaultItem,
	getVaultItemUrl,
	listVaultItems,
	streamVaultItemFile,
} from "./vault.ts";

export { RelayContainer } from "./container.ts";

const VALID_PRESETS = new Set(["best", "compat", "small", "archive"]);

/** A choice that is the same on all of a person's devices, and when it was made. */
interface SharedChoice {
	v: string | number | boolean;
	at: number;
}
const SHARED = "shared:";
const MOST_SHARED = 64;

/** What may be shared: small plain values under short names. A choice made "in the future" counts as made now, so a wrong clock can't win for ever. */
function sharedIn(raw: unknown): Array<[string, SharedChoice]> {
	if (!raw || typeof raw !== "object") return [];
	return Object.entries(raw as Record<string, Partial<SharedChoice> | null>)
		.filter(
			([k, c]) =>
				/^[a-z][a-z-]{0,30}$/.test(k) &&
				c !== null &&
				["string", "number", "boolean"].includes(typeof c?.v) &&
				String(c?.v).length <= 200 &&
				Number.isFinite(c?.at),
		)
		.slice(0, MOST_SHARED)
		.map(([k, c]) => [k, { v: c!.v!, at: Math.max(0, Math.min(Math.round(c!.at!), Date.now())) }]);
}

async function getSettings(env: Env): Promise<{
	concurrency: number;
	rate_limit: number | null;
	shared: Record<string, SharedChoice>;
}> {
	const rows = await env.DB.prepare(
		"SELECT key, value FROM settings WHERE key IN ('concurrency', 'rate_limit') OR key LIKE 'shared:%'",
	).all<{
		key: string;
		value: string;
	}>();
	const map = Object.fromEntries((rows.results || []).map((r) => [r.key, r.value]));
	const concurrency = Math.min(8, Math.max(1, Number(map.concurrency || "2") || 2));
	const rl = map.rate_limit && map.rate_limit !== "null" ? Number(map.rate_limit) : null;
	const shared: Record<string, SharedChoice> = {};
	for (const r of rows.results || [])
		if (r.key.startsWith(SHARED))
			shared[r.key.slice(SHARED.length)] = JSON.parse(r.value) as SharedChoice;
	return { concurrency, rate_limit: rl && Number.isFinite(rl) ? rl : null, shared };
}

function normalizeApiPath(rawPath: string): string {
	return rawPath.startsWith("/api/v1/") ? `/api/${rawPath.slice("/api/v1/".length)}` : rawPath;
}

export default {
	async fetch(req: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
		const url = new URL(req.url);
		const method = req.method.toUpperCase();
		const path = normalizeApiPath(url.pathname);

		if (method === "GET" && path === "/health") {
			return jsonResp({ ok: true, service: "siphon-hub" });
		}

		// Public pairing redemption (rate-limited inside redeemPairCode).
		if (method === "POST" && path === "/api/pair") {
			return redeemPairCode(req, env);
		}

		// Access-only admin endpoints & HTML dashboard.
		if (method === "GET" && path === "/") {
			const user = await verifyAccessJwt(req, env);
			if (!user) return errResp(401, "Sign in with Cloudflare Access at siphon.antharmaya.com");
			return renderHubPage();
		}

		if (path === "/api/pair/code" && method === "POST") {
			const user = await verifyAccessJwt(req, env);
			if (!user) return errResp(401, "Access session required to mint pairing codes");
			return createPairCode(env, user.email);
		}

		if (path === "/api/devices") {
			const user = await verifyAccessJwt(req, env);
			if (!user) return errResp(401, "Access session required");
			if (method === "GET") {
				const rows = await env.DB.prepare(
					"SELECT id, name, email, created_at, last_seen, revoked_at FROM devices ORDER BY revoked_at IS NOT NULL, created_at DESC LIMIT 50",
				).all();
				return jsonResp(rows.results || []);
			}
		}

		if (path.startsWith("/api/devices/") && method === "DELETE") {
			const user = await verifyAccessJwt(req, env);
			if (!user) return errResp(401, "Access session required");
			const id = path.slice("/api/devices/".length);
			const res = await env.DB.prepare(
				"UPDATE devices SET revoked_at = ?1 WHERE id = ?2 AND revoked_at IS NULL",
			)
				.bind(new Date().toISOString(), id)
				.run();
			return res.meta?.changes ? jsonResp({ ok: true }) : errResp(404, "device not found");
		}

		// Relay daemon endpoints (authenticated strictly by RELAY_SECRET).
		if (path.startsWith("/api/relay/")) {
			if (!verifyRelaySecret(req, env)) return errResp(401, "invalid relay secret");
			if (method === "POST" && path === "/api/relay/heartbeat")
				return handleRelayHeartbeat(req, env);
			if (method === "POST" && path === "/api/relay/claim") return handleRelayClaim(req, env);
			const m = path.match(/^\/api\/relay\/jobs\/([^/]+)\/(progress|complete|fail)$/);
			if (m && method === "POST") {
				const [, jobId, op] = m;
				if (op === "progress") return handleRelayProgress(jobId, req, env);
				if (op === "complete") return handleRelayComplete(jobId, req, env);
				return handleRelayFail(jobId, req, env);
			}
			return errResp(404, "unknown relay route");
		}

		// All remaining /api/* routes accept valid Access JWT, paired device Bearer/cookie, or relay secret.
		const actor = await authenticate(req, env, ctx);
		if (!actor) return errResp(401, "authentication required");

		// ---------- Interface 2: R2 Vault endpoints ----------
		if (path === "/api/vault/uploads" && method === "POST") {
			return createVaultUpload(req, env, actor);
		}
		const uploadComplete = path.match(/^\/api\/vault\/uploads\/([^/]+)\/complete$/);
		if (uploadComplete && method === "POST") {
			return completeVaultUpload(uploadComplete[1], req, env);
		}
		const uploadAbort = path.match(/^\/api\/vault\/uploads\/([^/]+)$/);
		if (uploadAbort && method === "DELETE") {
			return abortVaultUpload(uploadAbort[1], env);
		}
		if (path === "/api/vault/items" && method === "GET") {
			return listVaultItems(req, env);
		}
		const itemUrl = path.match(/^\/api\/vault\/items\/([^/]+)\/url$/);
		if (itemUrl && method === "GET") {
			return getVaultItemUrl(itemUrl[1], env);
		}
		const itemFile = path.match(/^\/api\/vault\/items\/([^/]+)\/file$/);
		if (itemFile && method === "GET") {
			return streamVaultItemFile(itemFile[1], req, env);
		}
		const itemDel = path.match(/^\/api\/vault\/items\/([^/]+)$/);
		if (itemDel && method === "DELETE") {
			return deleteVaultItem(itemDel[1], env);
		}

		// ---------- Interface 1: /api/v1/* Engine & Funnel ----------
		if (method === "GET" && path === "/api/status") {
			const relay = await getRelayBackend(env).health();
			return jsonResp({
				version: "0.4.0",
				api: 1,
				tools: { edge: "workers+r2", ...(relay.online ? { relay: relay.version || "box" } : {}) },
				host: "siphon-hub",
				downloads: `r2://${env.R2_BUCKET}`,
				features: [
					"jobs",
					"events.resume",
					"jobs.pause",
					"jobs.retry",
					"phone",
					"shared",
					"jobs.log",
					"settings",
					"vault",
					"relay",
				],
				destinations: ["r2", "device", "box"],
				clouds: [{ id: "r2", name: "R2 Vault", type: "r2" }],
				relay,
			});
		}

		if (method === "GET" && path === "/api/settings") {
			return jsonResp(await getSettings(env));
		}

		if (method === "PATCH" && path === "/api/settings") {
			const body = (await req.json().catch(() => null)) as {
				concurrency?: number;
				rate_limit?: number | null;
				shared?: unknown;
			} | null;
			if (!body) return errResp(400, "invalid JSON");
			const stmts: D1PreparedStatement[] = [];
			if (body.concurrency !== undefined) {
				const c = Math.min(8, Math.max(1, Math.round(Number(body.concurrency) || 2)));
				stmts.push(
					env.DB.prepare(
						"INSERT OR REPLACE INTO settings (key, value) VALUES ('concurrency', ?1)",
					).bind(String(c)),
				);
			}
			if (body.rate_limit !== undefined) {
				const rl =
					body.rate_limit === null ? "null" : String(Math.max(10_240, Number(body.rate_limit)));
				stmts.push(
					env.DB.prepare(
						"INSERT OR REPLACE INTO settings (key, value) VALUES ('rate_limit', ?1)",
					).bind(rl),
				);
			}
			// Each choice by itself: the one made last stays, whichever device's word arrives last.
			for (const [k, c] of sharedIn(body.shared))
				stmts.push(
					env.DB.prepare(
						`INSERT INTO settings (key, value) VALUES (?1, ?2) ON CONFLICT(key) DO UPDATE SET value = excluded.value
						 WHERE json_extract(excluded.value, '$.at') > json_extract(settings.value, '$.at')`,
					).bind(SHARED + k, JSON.stringify(c)),
				);
			if (stmts.length) await env.DB.batch(stmts);
			const next = await getSettings(env);
			await appendEvent(env, "settings", next);
			return jsonResp(next);
		}

		if (method === "GET" && path === "/api/events") {
			return streamSseEvents(req, env);
		}

		if (method === "GET" && path === "/api/jobs") {
			const rows = await env.DB.prepare(
				"SELECT * FROM jobs ORDER BY priority DESC, added DESC LIMIT 200",
			).all<JobRow>();
			return jsonResp((rows.results || []).map(serializeJob));
		}

		if (method === "POST" && path === "/api/jobs") {
			const body = (await req.json().catch(() => null)) as {
				url?: string;
				preset?: string;
				audio?: boolean;
				format?: string;
				section?: string;
				sponsorblock?: boolean;
				playlist?: boolean;
				dest?: string;
				priority?: number;
				category?: string;
				tags?: string[];
				hold?: boolean;
			} | null;
			if (!body?.url) return errResp(400, "url is required");
			let safeUrl: URL;
			try {
				safeUrl = assertSafeHttpUrl(body.url.trim());
			} catch (e) {
				return errResp(400, e instanceof Error ? e.message : "invalid url");
			}

			const preset = VALID_PRESETS.has(body.preset || "") ? String(body.preset) : "best";
			const dest = String(body.dest || "r2").slice(0, 40);
			// For the person's own phone: kept here until it takes it. Neither this server nor a relay touches it.
			const forPhone = dest === "phone";
			const hold = Boolean(body.hold) || forPhone;
			const id = randomHex(4);
			const iso = nowIso();

			await env.DB.prepare(
				`INSERT INTO jobs
					(id, url, status, stage, preset, audio, format, section, sponsorblock, playlist, dest, priority, category, tags_json, added, updated_at, created_by)
				 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?15, ?16)`,
			)
				.bind(
					id,
					safeUrl.toString(),
					hold ? "held" : "active",
					forPhone ? PHONE_WAITS : hold ? "inspecting" : "resolving",
					preset,
					body.audio ? 1 : 0,
					body.format || null,
					body.section || null,
					body.sponsorblock ? 1 : 0,
					body.playlist ? 1 : 0,
					dest,
					Number(body.priority) || 0,
					body.category || null,
					JSON.stringify(Array.isArray(body.tags) ? body.tags : []),
					iso,
					actor.email,
				)
				.run();

			if (forPhone) {
				const row = await env.DB.prepare("SELECT * FROM jobs WHERE id = ?1")
					.bind(id)
					.first<JobRow>();
				const jobObj = serializeJob(row!);
				await appendEvent(env, "job", jobObj);
				return jsonResp(jobObj, 201);
			}

			// Try Edge Funnel synchronously first unless hold=true or caller explicitly forces box-only.
			if (
				!hold &&
				dest !== "box-only" &&
				!body.audio &&
				!body.section &&
				!body.sponsorblock &&
				!body.playlist
			) {
				const edge = await tryEdgeFunnel(safeUrl.toString(), id, env, actor);
				if (edge.handled) {
					const totalSize = edge.items.reduce((acc, it) => acc + it.size, 0);
					const updated = await env.DB.prepare(
						`UPDATE jobs
						 SET status = 'done', stage = 'saved', title = ?1, tried_json = ?2, chosen_json = ?3,
						     files_json = ?4, vault_ids_json = ?5, size = ?6, finished = ?7, updated_at = ?7
						 WHERE id = ?8
						 RETURNING *`,
					)
						.bind(
							edge.title,
							JSON.stringify(edge.tried),
							JSON.stringify(edge.chosen),
							JSON.stringify(edge.items.map((it) => it.key)),
							JSON.stringify(edge.items.map((it) => it.id)),
							totalSize,
							nowIso(),
							id,
						)
						.first<JobRow>();
					if (updated) {
						const jobObj = serializeJob(updated);
						await appendEvent(env, "job", jobObj);
						return jsonResp(jobObj, 201);
					}
				} else {
					const pending = await env.DB.prepare(
						"UPDATE jobs SET status = 'pending', stage = 'queued', tried_json = ?1, updated_at = ?2 WHERE id = ?3 RETURNING *",
					)
						.bind(JSON.stringify(edge.tried), nowIso(), id)
						.first<JobRow>();
					if (pending) {
						ctx.waitUntil(
							getRelayBackend(env)
								.dispatch(pending)
								.catch(() => {}),
						);
						const jobObj = serializeJob(pending);
						await appendEvent(env, "job", jobObj);
						return jsonResp(jobObj, 201);
					}
				}
			}

			// Escalated or held job: mark pending/held and notify Box Relay cleanly.
			const finalRow = await env.DB.prepare(
				"UPDATE jobs SET status = ?1, stage = ?2, updated_at = ?3 WHERE id = ?4 RETURNING *",
			)
				.bind(hold ? "held" : "pending", hold ? "inspecting" : "queued", nowIso(), id)
				.first<JobRow>();
			if (!finalRow) return errResp(500, "failed to load created job");
			ctx.waitUntil(
				getRelayBackend(env)
					.dispatch(finalRow)
					.catch(() => {}),
			);
			const jobObj = serializeJob(finalRow);
			await appendEvent(env, "job", jobObj);
			return jsonResp(jobObj, 201);
		}

		const jobMatch = path.match(
			/^\/api\/jobs\/([^/]+)(?:\/(start|pause|resume|retry|log|inspect|take|report)|\/files\/(\d+))?$/,
		);
		if (jobMatch) {
			const [, jobId, action, fileIdxStr] = jobMatch;
			const row = await env.DB.prepare("SELECT * FROM jobs WHERE id = ?1")
				.bind(jobId)
				.first<JobRow>();
			if (!row) return errResp(404, "job not found");

			if (!action && !fileIdxStr) {
				if (method === "GET") return jsonResp(serializeJob(row));
				if (method === "DELETE") {
					await env.DB.prepare("DELETE FROM jobs WHERE id = ?1").bind(jobId).run();
					await appendEvent(env, "removed", { id: jobId });
					return jsonResp({ ok: true });
				}
				if (method === "PATCH") {
					const b = (await req.json().catch(() => null)) as {
						priority?: number;
						category?: string | null;
						tags?: string[];
					} | null;
					if (!b) return errResp(400, "invalid JSON");
					const updated = await env.DB.prepare(
						"UPDATE jobs SET priority = COALESCE(?1, priority), category = ?2, tags_json = COALESCE(?3, tags_json), updated_at = ?4 WHERE id = ?5 RETURNING *",
					)
						.bind(
							b.priority ?? null,
							b.category === undefined ? row.category : b.category,
							b.tags ? JSON.stringify(b.tags) : null,
							nowIso(),
							jobId,
						)
						.first<JobRow>();
					if (!updated) return errResp(404, "job not found");
					const obj = serializeJob(updated);
					await appendEvent(env, "job", obj);
					return jsonResp(obj);
				}
			}

			if (fileIdxStr && method === "GET") {
				const vaultIds = JSON.parse(row.vault_ids_json || "[]") as string[];
				const vid = vaultIds[Number(fileIdxStr)];
				if (!vid) return errResp(404, "file not found in vault for this job");
				return streamVaultItemFile(vid, req, env);
			}

			if (action === "log" && method === "GET") {
				const lines = JSON.parse(row.logs_json || "[]") as string[];
				return jsonResp({ lines });
			}

			if (action === "take" && method === "POST") return takeOnPhone(jobId, actor, env);
			if (action === "report" && method === "POST") return reportFromPhone(row, req, actor, env);

			if (action === "pause" && method === "POST") {
				if (row.status === "done" || row.status === "error")
					return errResp(409, `cannot pause ${row.status} job`);
				const updated = await env.DB.prepare(
					"UPDATE jobs SET status = 'paused', stage = 'queued', progress_json = NULL, updated_at = ?1 WHERE id = ?2 RETURNING *",
				)
					.bind(nowIso(), jobId)
					.first<JobRow>();
				const obj = serializeJob(updated!);
				await appendEvent(env, "job", obj);
				return jsonResp(obj);
			}

			if (
				(action === "resume" || action === "retry" || action === "start" || action === "inspect") &&
				method === "POST"
			) {
				if (action === "start" && row.status !== "held") return errResp(409, "job is not held");
				if (action === "resume" && row.status !== "paused")
					return errResp(409, "job is not paused");

				if (row.dest === "phone") return waitForPhone(jobId, env);

				let nextPreset = row.preset;
				let nextAudio = row.audio;
				let nextFormat = row.format;
				if (action === "start") {
					const b = (await req.json().catch(() => null)) as {
						preset?: string;
						audio?: boolean;
						format?: string;
					} | null;
					if (b?.preset && VALID_PRESETS.has(b.preset)) nextPreset = b.preset;
					if (b?.audio !== undefined) nextAudio = b.audio ? 1 : 0;
					if (b?.format !== undefined) nextFormat = b.format;
				}
				const nextStatus = action === "inspect" ? "held" : "pending";
				const nextStage = action === "inspect" ? "inspecting" : "queued";
				const updated = await env.DB.prepare(
					"UPDATE jobs SET status = ?1, stage = ?2, preset = ?3, audio = ?4, format = ?5, error = NULL, updated_at = ?6 WHERE id = ?7 RETURNING *",
				)
					.bind(nextStatus, nextStage, nextPreset, nextAudio, nextFormat, nowIso(), jobId)
					.first<JobRow>();
				ctx.waitUntil(
					getRelayBackend(env)
						.dispatch(updated!)
						.catch(() => {}),
				);
				const obj = serializeJob(updated!);
				await appendEvent(env, "job", obj);
				return jsonResp(obj);
			}
		}

		return errResp(404, "not found");
	},

	/** Daily housekeeping: stale vault uploads, stuck relay jobs, old pairing limits. */
	async scheduled(
		_controller: ScheduledController,
		env: Env,
		ctx: ExecutionContext,
	): Promise<void> {
		ctx.waitUntil(
			runMaintenance(env).then((r) => {
				console.log("maintenance", JSON.stringify(r));
			}),
		);
	},
} satisfies ExportedHandler<Env>;

function sseFrame(event: string, data: unknown, id?: number): Uint8Array {
	const lines = [
		...(id != null ? [`id: ${id}`] : []),
		`event: ${event}`,
		`data: ${JSON.stringify(data)}`,
		"",
		"",
	];
	return new TextEncoder().encode(lines.join("\n"));
}

async function streamSseEvents(req: Request, env: Env): Promise<Response> {
	const lastId = Number(req.headers.get("last-event-id") || "0");
	let closed = false;

	const stream = new ReadableStream<Uint8Array>({
		async start(controller) {
			try {
				let cursor = lastId;
				const latest = await env.DB.prepare(
					"SELECT COALESCE(MAX(seq), 0) AS seq FROM events",
				).first<{ seq: number }>();
				const maxSeq = latest?.seq ?? 0;

				if (lastId > 0 && lastId <= maxSeq) {
					const replay = await env.DB.prepare(
						"SELECT seq, kind, payload_json FROM events WHERE seq > ?1 ORDER BY seq ASC LIMIT 100",
					)
						.bind(lastId)
						.all<{ seq: number; kind: string; payload_json: string }>();
					for (const ev of replay.results || []) {
						controller.enqueue(sseFrame(ev.kind, JSON.parse(ev.payload_json), ev.seq));
						cursor = ev.seq;
					}
				} else {
					const rows = await env.DB.prepare(
						"SELECT * FROM jobs ORDER BY priority DESC, added DESC LIMIT 200",
					).all<JobRow>();
					controller.enqueue(sseFrame("snapshot", (rows.results || []).map(serializeJob), maxSeq));
					cursor = maxSeq;
				}

				// Keep connection open up to ~20s polling D1 every 1.5s; client reconnects seamlessly with Last-Event-ID.
				for (let tick = 0; tick < 12 && !closed; tick++) {
					await new Promise((r) => setTimeout(r, 1500));
					if (closed) break;
					const evs = await env.DB.prepare(
						"SELECT seq, kind, payload_json FROM events WHERE seq > ?1 ORDER BY seq ASC LIMIT 50",
					)
						.bind(cursor)
						.all<{ seq: number; kind: string; payload_json: string }>();
					for (const ev of evs.results || []) {
						controller.enqueue(sseFrame(ev.kind, JSON.parse(ev.payload_json), ev.seq));
						cursor = ev.seq;
					}
					if (tick % 5 === 4) {
						controller.enqueue(new TextEncoder().encode(": ping\n\n"));
					}
				}
			} catch {
				// Clean end on disconnect or abort.
			} finally {
				if (!closed) {
					closed = true;
					controller.close();
				}
			}
		},
		cancel() {
			closed = true;
		},
	});

	return new Response(stream, {
		status: 200,
		headers: {
			"content-type": "text/event-stream; charset=utf-8",
			"cache-control": "no-store",
		},
	});
}
