import { DurableObject } from "cloudflare:workers";
import type { Env } from "./types.ts";

/** Port the relay process listens on inside the container (`container/relay_main.py`). */
export const RELAY_PORT = 8080;
/** The container stops this long after the Durable Object last did anything. */
export const IDLE_TIMEOUT_MS = 60_000;
/** While relay work remains, an alarm touches the Durable Object this often to keep it awake. */
export const KEEPALIVE_MS = 60_000;
const READY_TIMEOUT_MS = 90_000;
/** One instance only: every dispatch goes to this one Durable Object. */
export const RELAY_INSTANCE = "relay";
/** Awake hours per billing month when RELAY_MONTH_HOURS is unset. */
export const DEFAULT_MONTH_HOURS = 3;
/** Thrown by wake() once this month's awake time is used; dispatch hands the job back. */
export const ALLOWANCE_USED = "relay allowance used";

/** Cloudflare's billing month here turns on the 22nd: the key names the month it started in. */
export function billingMonth(now = Date.now()): string {
	const d = new Date(now);
	let y = d.getUTCFullYear();
	let m = d.getUTCMonth();
	if (d.getUTCDate() < 22) m -= 1;
	if (m < 0) {
		m = 11;
		y -= 1;
	}
	return `${y}-${String(m + 1).padStart(2, "0")}`;
}

export interface Meter {
	month: string;
	ms: number;
	last: number;
}

/**
 * Add the time since the last tick to this month's awake time. A gap longer than a keep-alive
 * plus the idle tail means the container slept in between, so only that much is counted.
 */
export function tick(m: Meter | undefined, now = Date.now()): Meter {
	const month = billingMonth(now);
	const base = m && m.month === month ? m : { month, ms: 0, last: now };
	const gap = Math.max(0, Math.min(now - base.last, KEEPALIVE_MS + IDLE_TIMEOUT_MS));
	return { month, ms: base.ms + gap, last: now };
}

export function monthLimitMs(raw: string | undefined): number {
	const h = Number.parseFloat(raw ?? "");
	return (Number.isFinite(h) && h >= 0 ? h : DEFAULT_MONTH_HOURS) * 60 * 60_000;
}

/**
 * Whether the relay still has work: jobs waiting to be claimed (recent ones), or jobs it is
 * running that reported progress recently. Old pending jobs and silent active jobs don't count,
 * so a broken job can't keep the container (and the bill) running.
 */
export async function relayHasWork(db: D1Database, now = Date.now()): Promise<boolean> {
	const iso = (ms: number) => new Date(now - ms).toISOString().slice(0, 19);
	const row = await db
		.prepare(
			`SELECT COUNT(*) AS n FROM jobs
			 WHERE (status = 'pending' AND added > ?1) OR (status = 'active' AND updated_at > ?2)`,
		)
		.bind(iso(2 * 60 * 60_000), iso(20 * 60_000))
		.first<{ n: number }>();
	return (row?.n ?? 0) > 0;
}

/**
 * Runs the Siphon relay (yt-dlp + ffmpeg) in a Cloudflare Container, on demand.
 *
 * The container pulls work the same way the laptop relay did: it heartbeats, claims jobs from
 * `/api/relay/claim`, downloads, uploads each file straight to the R2 vault and reports
 * `/complete` or `/fail`. This object only starts it, nudges it to claim now, and keeps it awake
 * while D1 shows relay work. With nothing to do it sleeps after IDLE_TIMEOUT_MS. Awake time is
 * metered per billing month; past RELAY_MONTH_HOURS it won't start, and jobs go back to the person.
 */
export class RelayContainer extends DurableObject<Env> {
	private starting: Promise<void> | undefined;

	constructor(ctx: DurableObjectState, env: Env) {
		super(ctx, env);
		const container = ctx.container;
		if (container?.running) {
			void ctx.blockConcurrencyWhile(() => container.setInactivityTimeout(IDLE_TIMEOUT_MS));
		}
	}

	/** Count awake time since the last tick (asleep, nothing is counted); add any idle tail. */
	private async meter(running: boolean, tail = 0): Promise<Meter> {
		const now = Date.now();
		const old = await this.ctx.storage.get<Meter>("meter");
		const m = running ? tick(old, now) : tick(old ? { ...old, last: now } : undefined, now);
		m.ms += tail;
		await this.ctx.storage.put("meter", m);
		return m;
	}

	/** This month's awake time so far, in hours, and the limit. */
	async allowance(): Promise<{ month: string; usedHours: number; limitHours: number }> {
		const m = await this.meter(Boolean(this.ctx.container?.running));
		const h = (ms: number) => Math.round((ms / 3_600_000) * 100) / 100;
		return {
			month: m.month,
			usedHours: h(m.ms),
			limitHours: h(monthLimitMs(this.env.RELAY_MONTH_HOURS)),
		};
	}

	/** Start the container if needed, wait until it answers, and tell it to claim jobs now. */
	async wake(): Promise<{ started: boolean }> {
		const container = this.requireContainer();
		const wasRunning = container.running;
		const used = await this.meter(wasRunning);
		if (!wasRunning && used.ms >= monthLimitMs(this.env.RELAY_MONTH_HOURS)) {
			throw new Error(ALLOWANCE_USED);
		}
		this.starting ??= this.startAndWait().finally(() => {
			this.starting = undefined;
		});
		await this.starting;
		await this.port()
			.fetch("http://container/wake", {
				method: "POST",
				headers: { "x-siphon-relay": this.env.RELAY_SECRET },
				signal: AbortSignal.timeout(5_000),
			})
			.then((r) => r.body?.cancel())
			.catch(() => {});
		await this.ctx.storage.setAlarm(Date.now() + KEEPALIVE_MS);
		return { started: !wasRunning };
	}

	async running(): Promise<boolean> {
		return Boolean(this.ctx.container?.running);
	}

	/** Keep-alive tick: stays awake only while there is relay work. */
	async alarm(): Promise<void> {
		const container = this.ctx.container;
		if (!container?.running) {
			await this.meter(false);
			return;
		}
		if (!(await relayHasWork(this.env.DB))) {
			await this.meter(true, IDLE_TIMEOUT_MS); // the inactivity timeout stops it after this
			return;
		}
		const m = await this.meter(true);
		if (m.ms >= monthLimitMs(this.env.RELAY_MONTH_HOURS) + 15 * 60_000) return; // hard stop: let it sleep
		await this.port()
			.fetch("http://container/health", { signal: AbortSignal.timeout(5_000) })
			.then((r) => r.body?.cancel())
			.catch(() => {});
		await this.ctx.storage.setAlarm(Date.now() + KEEPALIVE_MS);
	}

	private requireContainer(): Container {
		const container = this.ctx.container;
		if (!container) throw new Error("No container is configured for RelayContainer");
		return container;
	}

	private port() {
		return this.requireContainer().getTcpPort(RELAY_PORT);
	}

	private async startAndWait(): Promise<void> {
		const container = this.requireContainer();
		if (!container.running) {
			const hubUrl = (this.env.HUB_URL || "").replace(/\/$/, "");
			if (!hubUrl || !this.env.RELAY_SECRET)
				throw new Error("HUB_URL and RELAY_SECRET are required");
			container.start({
				image: container.images.relay,
				instance: "basic",
				enableInternet: true, // downloads come from the open Internet
				env: {
					SIPHON_HUB_URL: hubUrl,
					SIPHON_RELAY_SECRET: this.env.RELAY_SECRET,
					PYTHONUNBUFFERED: "1",
				},
			});
		}
		await container.setInactivityTimeout(IDLE_TIMEOUT_MS);

		const deadline = Date.now() + READY_TIMEOUT_MS;
		let lastError: unknown;
		while (Date.now() < deadline) {
			try {
				const r = await this.port().fetch("http://container/health", {
					signal: AbortSignal.timeout(2_000),
				});
				await r.body?.cancel();
				if (r.ok) return;
				lastError = new Error(`health returned ${r.status}`);
			} catch (e) {
				lastError = e;
			}
			await scheduler.wait(500);
		}
		throw new Error("relay container did not become ready", { cause: lastError });
	}
}
