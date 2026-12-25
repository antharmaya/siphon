export interface Env {
	DB: D1Database;
	VAULT: R2Bucket;
	ACCESS_TEAM: string;
	ACCESS_AUD: string;
	R2_ACCOUNT_ID: string;
	R2_BUCKET: string;
	RELAY_URL: string;
	DEV_NO_ACCESS: string;
	R2_ACCESS_KEY_ID: string;
	R2_SECRET_ACCESS_KEY: string;
	RELAY_SECRET: string;
	/** "container" (default when RELAY_CONTAINER is bound) or "tunnel" (laptop via Cloudflare Tunnel). */
	RELAY_MODE?: string;
	/** Public hub URL the relay container calls back to. */
	HUB_URL?: string;
	/** Hours the relay container may be awake per billing month (from the 22nd). */
	RELAY_MONTH_HOURS?: string;
	RELAY_CONTAINER?: DurableObjectNamespace<import("./container.ts").RelayContainer>;
}

export interface AuthActor {
	kind: "access" | "device" | "relay";
	id: string;
	email: string;
	name: string;
}

export interface JobRow {
	id: string;
	url: string;
	status: string;
	stage: string | null;
	title: string | null;
	preset: string;
	audio: number;
	format: string | null;
	section: string | null;
	sponsorblock: number;
	playlist: number;
	dest: string;
	priority: number;
	category: string | null;
	tags_json: string;
	found_json: string;
	tried_json: string;
	claimed_by?: string | null;
	chosen_json: string | null;
	files_json: string;
	vault_ids_json: string;
	remote_json: string;
	logs_json: string;
	size: number | null;
	progress_json: string | null;
	error: string | null;
	added: string;
	started: string | null;
	finished: string | null;
	updated_at: string;
	created_by: string;
}

export interface VaultItemRow {
	id: string;
	job_id: string | null;
	device_id: string | null;
	r2_key: string;
	name: string;
	mime: string;
	size: number;
	sha256: string | null;
	source_url: string | null;
	source_kind: string | null;
	title: string | null;
	upload_id: string | null;
	status: string;
	created_at: string;
	updated_at: string;
}

export function nowIso(): string {
	return new Date().toISOString().slice(0, 19);
}

export function randomHex(bytes: number): string {
	return Array.from(crypto.getRandomValues(new Uint8Array(bytes)), (b) =>
		b.toString(16).padStart(2, "0"),
	).join("");
}

export async function sha256Hex(value: string): Promise<string> {
	const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
	return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, "0")).join("");
}

export function timingSafeEqualStr(a: string, b: string): boolean {
	if (a.length !== b.length) return false;
	let diff = 0;
	for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
	return diff === 0;
}

export function jsonResp(
	data: unknown,
	status = 200,
	extraHeaders: Record<string, string> = {},
): Response {
	return new Response(JSON.stringify(data), {
		status,
		headers: {
			"content-type": "application/json; charset=utf-8",
			"cache-control": "no-store",
			...extraHeaders,
		},
	});
}

export function errResp(status: number, error: string): Response {
	return jsonResp({ error }, status);
}
