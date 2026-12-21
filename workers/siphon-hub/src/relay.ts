import { RELAY_INSTANCE } from "./container.ts";
import { appendEvent } from "./vault.ts";
import { type Env, type JobRow, errResp, jsonResp, nowIso } from "./types.ts";

export interface RelayHealth {
	mode: "tunnel" | "container";
	online: boolean;
	host: string | null;
	version: string | null;
	lastSeen: string | null;
	/** Container mode: asleep is normal; a new job starts it. */
	onDemand?: boolean;
}

export interface RelayBackend {
	readonly mode: "tunnel" | "container";
	dispatch(job: JobRow): Promise<{ woken: boolean; note: string }>;
	health(): Promise<RelayHealth>;
}

export class TunnelRelay implements RelayBackend {
	readonly mode = "tunnel" as const;
	constructor(private readonly env: Env) {}

	async dispatch(job: JobRow): Promise<{ woken: boolean; note: string }> {
		const url = (this.env.RELAY_URL || "").trim().replace(/\/$/, "");
		if (!url || !this.env.RELAY_SECRET) {
			return { woken: false, note: "queued for box relay (pull)" };
		}
		try {
			const resp = await fetch(`${url}/api/relay/wake`, {
				method: "POST",
				headers: {
					"content-type": "application/json",
					"x-siphon-relay": this.env.RELAY_SECRET,
				},
				body: JSON.stringify({ id: job.id, url: job.url }),
				signal: AbortSignal.timeout(3500),
			});
			if (resp.ok) {
				return { woken: true, note: "dispatched to tunnel relay" };
			}
			return { woken: false, note: `tunnel returned HTTP ${resp.status}; queued for claim` };
		} catch {
			return { woken: false, note: "tunnel offline; queued until siphon serve wakes" };
		}
	}

	async health(): Promise<RelayHealth> {
		return { mode: "tunnel", ...(await readHeartbeat(this.env)) };
	}
}

/** Last heartbeat any relay (laptop or container) posted to /api/relay/heartbeat. */
async function readHeartbeat(env: Env): Promise<Omit<RelayHealth, "mode">> {
	const rows = await env.DB.prepare(
		"SELECT key, value FROM settings WHERE key IN ('relay_seen_at', 'relay_host', 'relay_version')",
	).all<{ key: string; value: string }>();
	const map = Object.fromEntries((rows.results || []).map((r) => [r.key, r.value]));
	const seenAt = map.relay_seen_at || null;
	return {
		online: Boolean(seenAt && Date.now() - Date.parse(seenAt) < 90_000),
		host: map.relay_host || null,
		version: map.relay_version || null,
		lastSeen: seenAt,
	};
}

/**
 * Relay in a Cloudflare Container (see container.ts). It starts on demand when a job needs it
 * and sleeps a few minutes after the work runs out, so no laptop has to stay on.
 * `online` reflects the container's own heartbeat; when it is asleep `onDemand` says a job
 * will start it.
 */
export class ContainerRelay implements RelayBackend {
	readonly mode = "container" as const;
	constructor(private readonly env: Env) {}

	async dispatch(_job: JobRow): Promise<{ woken: boolean; note: string }> {
		const ns = this.env.RELAY_CONTAINER;
		if (!ns) return { woken: false, note: "container relay not bound; queued" };
		try {
			const { started } = await ns.getByName(RELAY_INSTANCE).wake();
			return {
				woken: true,
				note: started ? "started container relay" : "dispatched to container relay",
			};
		} catch (e) {
			const why = e instanceof Error ? e.message : String(e);
			return { woken: false, note: `container relay did not start (${why.slice(0, 80)}); queued` };
		}
	}

	async health(): Promise<RelayHealth> {
		return { mode: "container", ...(await readHeartbeat(this.env)), onDemand: true };
	}
}

export function getRelayBackend(env: Env): RelayBackend {
	const mode = (env.RELAY_MODE || "").trim().toLowerCase();
	if (mode === "tunnel" || !env.RELAY_CONTAINER) return new TunnelRelay(env);
	return new ContainerRelay(env);
}

export function serializeJob(row: JobRow): Record<string, unknown> {
	const parse = <T>(raw: string | null, fallback: T): T => {
		if (!raw) return fallback;
		try {
			return JSON.parse(raw) as T;
		} catch {
			return fallback;
		}
	};
	return {
		id: row.id,
		url: row.url,
		status: row.status,
		stage: row.stage,
		title: row.title,
		preset: row.preset,
		audio: Boolean(row.audio),
		format: row.format,
		section: row.section,
		sponsorblock: Boolean(row.sponsorblock),
		playlist: Boolean(row.playlist),
		dest: row.dest,
		priority: row.priority,
		category: row.category,
		tags: parse(row.tags_json, []),
		found: parse(row.found_json, []),
		tried: parse(row.tried_json, []),
		chosen: parse(row.chosen_json, null),
		files: parse(row.files_json, []),
		vaultIds: parse(row.vault_ids_json, []),
		remote: parse(row.remote_json, []),
		size: row.size,
		progress: parse(row.progress_json, null),
		error: row.error,
		added: row.added,
		started: row.started,
		finished: row.finished,
	};
}

export async function handleRelayHeartbeat(req: Request, env: Env): Promise<Response> {
	const body = (await req.json().catch(() => null)) as { host?: string; version?: string } | null;
	const now = new Date().toISOString();
	await env.DB.batch([
		env.DB.prepare(
			"INSERT OR REPLACE INTO settings (key, value) VALUES ('relay_seen_at', ?1)",
		).bind(now),
		env.DB.prepare("INSERT OR REPLACE INTO settings (key, value) VALUES ('relay_host', ?1)").bind(
			String(body?.host || "box").slice(0, 64),
		),
		env.DB.prepare(
			"INSERT OR REPLACE INTO settings (key, value) VALUES ('relay_version', ?1)",
		).bind(String(body?.version || "").slice(0, 32)),
	]);
	return jsonResp({ ok: true, serverTime: now });
}

export async function handleRelayClaim(env: Env): Promise<Response> {
	const now = nowIso();
	const row = await env.DB.prepare(
		`UPDATE jobs
		 SET status = 'active', stage = 'resolving', started = ?1, updated_at = ?1
		 WHERE id = (
			SELECT id FROM jobs WHERE status = 'pending' ORDER BY priority DESC, added ASC LIMIT 1
		 )
		 RETURNING *`,
	)
		.bind(now)
		.first<JobRow>();
	if (!row) return jsonResp({ job: null });

	const job = serializeJob(row);
	await appendEvent(env, "job", job);
	return jsonResp({ job });
}

export async function handleRelayProgress(id: string, req: Request, env: Env): Promise<Response> {
	const existing = await env.DB.prepare("SELECT * FROM jobs WHERE id = ?1")
		.bind(id)
		.first<JobRow>();
	if (!existing) return errResp(404, "job not found");
	if (existing.status === "paused") return errResp(409, "job was paused");

	const body = (await req.json().catch(() => null)) as {
		stage?: string;
		title?: string;
		progress?: Record<string, unknown>;
		logs?: string[];
		found?: unknown[];
		status?: string;
		error?: string;
	} | null;
	if (!body) return errResp(400, "invalid JSON");

	const iso = nowIso();
	const nextStatus = body.status || existing.status;
	const nextStage = body.stage ?? existing.stage;
	const nextTitle = body.title ?? existing.title;
	const nextProgress =
		body.progress !== undefined ? JSON.stringify(body.progress) : existing.progress_json;
	const nextLogs =
		body.logs !== undefined ? JSON.stringify(body.logs.slice(-200)) : existing.logs_json;
	const nextFound = body.found !== undefined ? JSON.stringify(body.found) : existing.found_json;

	const updated = await env.DB.prepare(
		`UPDATE jobs
		 SET status = ?1, stage = ?2, title = ?3, progress_json = ?4, logs_json = ?5, found_json = ?6, error = ?7, updated_at = ?8
		 WHERE id = ?9
		 RETURNING *`,
	)
		.bind(
			nextStatus,
			nextStage,
			nextTitle,
			nextProgress,
			nextLogs,
			nextFound,
			body.error ?? existing.error,
			iso,
			id,
		)
		.first<JobRow>();

	if (updated) {
		await appendEvent(env, "job", serializeJob(updated));
		return jsonResp(serializeJob(updated));
	}
	return errResp(404, "job not found");
}

export async function handleRelayComplete(id: string, req: Request, env: Env): Promise<Response> {
	const existing = await env.DB.prepare("SELECT * FROM jobs WHERE id = ?1")
		.bind(id)
		.first<JobRow>();
	if (!existing) return errResp(404, "job not found");

	const body = (await req.json().catch(() => null)) as {
		title?: string;
		vaultIds?: string[];
		files?: string[];
		size?: number;
		tried?: Array<[string, string]>;
		chosen?: Record<string, unknown>;
		logs?: string[];
	} | null;
	if (!body) return errResp(400, "invalid JSON");

	const iso = nowIso();
	const prevTried = JSON.parse(existing.tried_json || "[]") as Array<[string, string]>;
	const mergedTried = [...prevTried, ...(body.tried || [])];

	const updated = await env.DB.prepare(
		`UPDATE jobs
		 SET status = 'done', stage = 'saved', title = COALESCE(?1, title),
		     vault_ids_json = ?2, files_json = ?3, size = ?4,
		     tried_json = ?5, chosen_json = ?6, logs_json = COALESCE(?7, logs_json),
		     progress_json = NULL, error = NULL, finished = ?8, updated_at = ?8
		 WHERE id = ?9
		 RETURNING *`,
	)
		.bind(
			body.title || null,
			JSON.stringify(body.vaultIds || []),
			JSON.stringify(body.files || []),
			body.size ?? null,
			JSON.stringify(mergedTried),
			body.chosen ? JSON.stringify(body.chosen) : existing.chosen_json,
			body.logs ? JSON.stringify(body.logs.slice(-200)) : null,
			iso,
			id,
		)
		.first<JobRow>();

	if (!updated) return errResp(404, "job not found");
	const job = serializeJob(updated);
	await appendEvent(env, "job", job);
	return jsonResp(job);
}

export async function handleRelayFail(id: string, req: Request, env: Env): Promise<Response> {
	const existing = await env.DB.prepare("SELECT * FROM jobs WHERE id = ?1")
		.bind(id)
		.first<JobRow>();
	if (!existing) return errResp(404, "job not found");

	const body = (await req.json().catch(() => null)) as {
		error?: string;
		tried?: Array<[string, string]>;
		logs?: string[];
	} | null;
	const iso = nowIso();
	const prevTried = JSON.parse(existing.tried_json || "[]") as Array<[string, string]>;
	const mergedTried = [...prevTried, ...(body?.tried || [])];

	const updated = await env.DB.prepare(
		`UPDATE jobs
		 SET status = 'error', stage = 'failed', error = ?1, tried_json = ?2,
		     logs_json = COALESCE(?3, logs_json), progress_json = NULL, finished = ?4, updated_at = ?4
		 WHERE id = ?5
		 RETURNING *`,
	)
		.bind(
			String(body?.error || "Relay download failed").slice(0, 400),
			JSON.stringify(mergedTried),
			body?.logs ? JSON.stringify(body.logs.slice(-200)) : null,
			iso,
			id,
		)
		.first<JobRow>();

	if (!updated) return errResp(404, "job not found");
	const job = serializeJob(updated);
	await appendEvent(env, "job", job);
	return jsonResp(job);
}
