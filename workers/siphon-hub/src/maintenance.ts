import { type Env, type VaultItemRow, nowIso } from "./types.ts";
import { appendEvent } from "./vault.ts";
import { serializeJob } from "./relay.ts";
import type { JobRow } from "./types.ts";

/** Uploads still 'uploading' after this long were abandoned (the client died or gave up). */
export const STALE_UPLOAD_MS = 24 * 60 * 60_000;
/** A relay job with no progress for this long lost its relay (container stopped, laptop slept). */
export const STALE_ACTIVE_JOB_MS = 2 * 60 * 60_000;
/** A phone may be off for a day in the middle of one. */
export const STALE_PHONE_JOB_MS = 24 * 60 * 60_000;
const PAIR_LIMIT_KEEP_MS = 2 * 24 * 60 * 60_000;

function isoBefore(ms: number, now = Date.now()): string {
	return new Date(now - ms).toISOString().slice(0, 19);
}

export interface MaintenanceReport {
	uploadsAborted: number;
	rowsRemoved: number;
	jobsFailed: number;
	pairBucketsRemoved: number;
}

/**
 * Daily housekeeping (cron):
 *  - abort R2 multipart uploads left 'uploading' for over a day and delete their rows, so
 *    incomplete parts stop costing storage; rows already 'aborted' are deleted too
 *  - fail relay jobs stuck 'active' with no progress for 2 hours, so they don't keep the
 *    relay container awake or look busy forever
 *  - drop pairing-limit buckets older than two days
 */
export async function runMaintenance(env: Env, now = Date.now()): Promise<MaintenanceReport> {
	const report: MaintenanceReport = {
		uploadsAborted: 0,
		rowsRemoved: 0,
		jobsFailed: 0,
		pairBucketsRemoved: 0,
	};

	const stale = await env.DB.prepare(
		`SELECT * FROM vault_items
		 WHERE (status = 'uploading' AND created_at < ?1) OR status = 'aborted'
		 LIMIT 500`,
	)
		.bind(isoBefore(STALE_UPLOAD_MS, now))
		.all<VaultItemRow>();
	for (const item of stale.results || []) {
		if (item.status === "uploading" && item.upload_id) {
			try {
				await env.VAULT.resumeMultipartUpload(item.r2_key, item.upload_id).abort();
				report.uploadsAborted++;
			} catch {
				// Already completed, aborted or expired on R2's side: nothing left to free.
			}
		}
		await env.DB.prepare(
			"DELETE FROM vault_items WHERE id = ?1 AND status IN ('uploading', 'aborted')",
		)
			.bind(item.id)
			.run();
		report.rowsRemoved++;
	}

	const stuck = await env.DB.prepare(
		`UPDATE jobs
		 SET status = 'error', stage = 'failed', error = 'The relay stopped responding. Retry to run it again.',
		     progress_json = NULL, finished = ?1, updated_at = ?1
		 WHERE status = 'active' AND updated_at < CASE WHEN dest = 'phone' THEN ?3 ELSE ?2 END
		 RETURNING *`,
	)
		.bind(nowIso(), isoBefore(STALE_ACTIVE_JOB_MS, now), isoBefore(STALE_PHONE_JOB_MS, now))
		.all<JobRow>();
	for (const row of stuck.results || []) {
		await appendEvent(env, "job", serializeJob(row));
		report.jobsFailed++;
	}

	const pair = await env.DB.prepare("DELETE FROM pair_limits WHERE updated_at < ?1")
		.bind(new Date(now - PAIR_LIMIT_KEEP_MS).toISOString())
		.run();
	report.pairBucketsRemoved = pair.meta?.changes ?? 0;
	return report;
}
