import { DurableObject } from "cloudflare:workers";
import type { Env } from "./types.ts";

/** Port the relay process listens on inside the container (`container/relay_main.py`). */
export const RELAY_PORT = 8080;
/** The container stops this long after the Durable Object last did anything. */
export const IDLE_TIMEOUT_MS = 5 * 60_000;
/** While relay work remains, an alarm touches the Durable Object this often to keep it awake. */
export const KEEPALIVE_MS = 60_000;
const READY_TIMEOUT_MS = 90_000;
/** One instance only: every dispatch goes to this one Durable Object. */
export const RELAY_INSTANCE = "relay";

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
 * Runs the Siphon relay (yt-dlp + gallery-dl + ffmpeg) in a Cloudflare Container, on demand.
 *
 * The container pulls work the same way the laptop relay did: it heartbeats, claims jobs from
 * `/api/relay/claim`, downloads, uploads each file straight to the R2 vault and reports
 * `/complete` or `/fail`. This object only starts it, nudges it to claim now, and keeps it awake
 * while D1 shows relay work. With nothing to do it sleeps after IDLE_TIMEOUT_MS.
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

	/** Start the container if needed, wait until it answers, and tell it to claim jobs now. */
	async wake(): Promise<{ started: boolean }> {
		const container = this.requireContainer();
		const wasRunning = container.running;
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
		if (!container?.running) return;
		if (!(await relayHasWork(this.env.DB))) return; // let the inactivity timeout stop it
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
