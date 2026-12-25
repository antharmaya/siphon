import { ALLOWANCE_USED, RELAY_INSTANCE } from "./container.ts";
import { appendEvent } from "./vault.ts";
import { type AuthActor, type Env, type JobRow, errResp, jsonResp, nowIso } from "./types.ts";

export interface RelayHealth {
	mode: "tunnel" | "container";
	online: boolean;
	host: string | null;
	version: string | null;
	lastSeen: string | null;
	/** Container mode: asleep is normal; a new job starts it. */
	onDemand?: boolean;
	/** Every relay that has checked in, newest first. */
	relays: RelayInfo[];
}

export interface RelayInfo {
	host: string;
	kind: string;
	version: string | null;
	lastSeen: string;
	online: boolean;
}

const RELAY_ONLINE_MS = 90_000;

function relayIdentity(body: { host?: unknown; kind?: unknown } | null): {
	host: string;
	kind: string;
} {
	const text = (v: unknown) => (typeof v === "string" ? v : "");
	const host = text(body?.host).slice(0, 64) || "box";
	const kind =
		text(body?.kind)
			.replace(/[^a-z0-9_-]/gi, "")
			.slice(0, 16) || "box";
	return { host, kind };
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

/** Every relay's last heartbeat; the newest one fills the summary fields. */
async function readHeartbeat(env: Env): Promise<Omit<RelayHealth, "mode">> {
	const rows = await env.DB.prepare(
		"SELECT host, kind, version, seen_at FROM relays ORDER BY seen_at DESC LIMIT 20",
	).all<{ host: string; kind: string; version: string | null; seen_at: string }>();
	const now = Date.now();
	const relays: RelayInfo[] = (rows.results || []).map((r) => ({
		host: r.host,
		kind: r.kind,
		version: r.version,
		lastSeen: r.seen_at,
		online: now - Date.parse(r.seen_at) < RELAY_ONLINE_MS,
	}));
	const newest = relays[0];
	return {
		online: relays.some((r) => r.online),
		host: newest?.host ?? null,
		version: newest?.version ?? null,
		lastSeen: newest?.lastSeen ?? null,
		relays,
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

	async dispatch(job: JobRow): Promise<{ woken: boolean; note: string }> {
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
			if (why.includes(ALLOWANCE_USED)) {
				await handBack(this.env, job);
				return { woken: false, note: "relay resting this month; handed back" };
			}
			return { woken: false, note: `container relay did not start (${why.slice(0, 80)}); queued` };
		}
	}

	async health(): Promise<RelayHealth> {
		return { mode: "container", ...(await readHeartbeat(this.env)), onDemand: true };
	}
}

/** The cloud box has used this month's time: the job fails with a line the person can act on. */
export const RESTING =
	"Siphon's cloud box is resting until the 22nd. Get this on your phone or computer instead.";

async function handBack(env: Env, job: JobRow): Promise<void> {
	const row = await env.DB.prepare(
		"UPDATE jobs SET status = 'error', stage = 'failed', error = ?1, updated_at = ?2 WHERE id = ?3 AND status = 'pending' RETURNING *",
	)
		.bind(RESTING, nowIso(), job.id)
		.first<JobRow>();
	if (row) await appendEvent(env, "job", serializeJob(row));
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
		claimedBy: row.claimed_by ?? null,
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
	const body = (await req.json().catch(() => null)) as {
		host?: string;
		version?: string;
		kind?: string;
	} | null;
	const { host, kind } = relayIdentity(body);
	const now = new Date().toISOString();
	await env.DB.prepare(
		`INSERT INTO relays (host, kind, version, seen_at) VALUES (?1, ?2, ?3, ?4)
		 ON CONFLICT(host) DO UPDATE SET kind = ?2, version = ?3, seen_at = ?4`,
	)
		.bind(host, kind, String(body?.version || "").slice(0, 32), now)
		.run();
	return jsonResp({ ok: true, serverTime: now });
}

export async function handleRelayClaim(req: Request, env: Env): Promise<Response> {
	const body = (await req.json().catch(() => null)) as { host?: string; kind?: string } | null;
	const { host, kind } = relayIdentity(body);
	const now = nowIso();
	const row = await env.DB.prepare(
		`UPDATE jobs
		 SET status = 'active', stage = 'resolving', started = ?1, updated_at = ?1, claimed_by = ?2
		 WHERE id = (
			SELECT id FROM jobs WHERE status = 'pending' ORDER BY priority DESC, added ASC LIMIT 1
		 )
		 RETURNING *`,
	)
		.bind(now, `${kind}:${host}`)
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
		title?: string;
		/** Where the same thing is, when the link itself can't give it. The person picks. */
		found?: unknown[];
	} | null;
	const iso = nowIso();
	const prevTried = JSON.parse(existing.tried_json || "[]") as Array<[string, string]>;
	const mergedTried = [...prevTried, ...(body?.tried || [])];

	const updated = await env.DB.prepare(
		`UPDATE jobs
		 SET status = 'error', stage = 'failed', error = ?1, tried_json = ?2,
		     logs_json = COALESCE(?3, logs_json), progress_json = NULL, finished = ?4, updated_at = ?4,
		     title = COALESCE(?6, title), found_json = COALESCE(?7, found_json)
		 WHERE id = ?5
		 RETURNING *`,
	)
		.bind(
			String(body?.error || "Relay download failed").slice(0, 400),
			JSON.stringify(mergedTried),
			body?.logs ? JSON.stringify(body.logs.slice(-200)) : null,
			iso,
			id,
			body?.title ? String(body.title).slice(0, 300) : null,
			Array.isArray(body?.found) ? JSON.stringify(body.found.slice(0, 8)) : null,
		)
		.first<JobRow>();

	if (!updated) return errResp(404, "job not found");
	const job = serializeJob(updated);
	await appendEvent(env, "job", job);
	return jsonResp(job);
}

/** The stage of a job that waits for the person's phone. A relay claims only 'pending' jobs, so none takes it. */
export const PHONE_WAITS = "phone";

async function changed(env: Env, row: JobRow | null): Promise<Response> {
	if (!row) return errResp(409, "another phone has it, or it isn't waiting any more");
	const job = serializeJob(row);
	await appendEvent(env, "job", job);
	return jsonResp(job);
}

/** One phone takes a waiting link. Two that ask at once: the first gets it. */
export async function takeOnPhone(id: string, actor: AuthActor, env: Env): Promise<Response> {
	if (actor.kind !== "device") return errResp(403, "only a paired phone can take it");
	return changed(
		env,
		await env.DB.prepare(
			`UPDATE jobs SET status = 'active', stage = 'on phone', started = ?1, updated_at = ?1, claimed_by = ?2
			 WHERE id = ?3 AND status = 'held' AND stage = ?4 RETURNING *`,
		)
			.bind(nowIso(), `phone:${actor.id}`, id, PHONE_WAITS)
			.first<JobRow>(),
	);
}

/** Back to waiting: tried again, or given back. */
export async function waitForPhone(id: string, env: Env): Promise<Response> {
	return changed(
		env,
		await env.DB.prepare(
			`UPDATE jobs SET status = 'held', stage = ?1, error = NULL, progress_json = NULL, claimed_by = NULL, finished = NULL, updated_at = ?2
			 WHERE id = ?3 RETURNING *`,
		)
			.bind(PHONE_WAITS, nowIso(), id)
			.first<JobRow>(),
	);
}

/** How it goes on the phone that took it. The file stays there; the hub only learns its name and size. */
export async function reportFromPhone(
	row: JobRow,
	req: Request,
	actor: AuthActor,
	env: Env,
): Promise<Response> {
	if (actor.kind !== "device" || row.claimed_by !== `phone:${actor.id}`)
		return errResp(403, "another phone has it");
	const b = (await req.json().catch(() => null)) as {
		status?: string;
		title?: string;
		size?: number;
		percent?: number;
		error?: string;
	} | null;
	const status = b?.status;
	if (!b || (status !== "active" && status !== "done" && status !== "error"))
		return errResp(400, "status must be active, done or error");
	const percent = Number(b.percent);
	const over = status !== "active";
	return changed(
		env,
		await env.DB.prepare(
			`UPDATE jobs SET status = ?1, stage = ?2, title = COALESCE(?3, title), size = COALESCE(?4, size), progress_json = ?5,
			     error = ?6, finished = ?7, updated_at = ?8
			 WHERE id = ?9 AND claimed_by = ?10 RETURNING *`,
		)
			.bind(
				status,
				status === "done" ? "saved" : status === "error" ? "failed" : "on phone",
				b.title ? String(b.title).slice(0, 300) : null,
				Number.isFinite(b.size) && Number(b.size) >= 0 ? Math.round(Number(b.size)) : null,
				!over && Number.isFinite(percent)
					? JSON.stringify({ percent: Math.max(0, Math.min(100, percent)) })
					: null,
				status === "error" ? String(b.error || "It didn't work on the phone").slice(0, 400) : null,
				over ? nowIso() : null,
				nowIso(),
				row.id,
				`phone:${actor.id}`,
			)
			.first<JobRow>(),
	);
}
