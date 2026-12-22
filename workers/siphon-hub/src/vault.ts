import { AwsClient } from "aws4fetch";
import {
	type AuthActor,
	type Env,
	type VaultItemRow,
	errResp,
	jsonResp,
	nowIso,
	randomHex,
} from "./types.ts";

const DEFAULT_PART_SIZE = 8_388_608; // 8 MiB per CLOUD-SPLIT.md
const MAX_UPLOAD_BYTES = 50_000_000_000; // 50 GB sanity cap

export function sanitizeFileName(raw: string): string {
	const noCtrl = Array.from(String(raw || "file.bin"), (ch) =>
		ch.charCodeAt(0) < 32 ? "_" : ch,
	).join("");
	const cleaned = noCtrl
		.replace(/[\\/:*?"<>|]/g, "_")
		.replace(/\s+/g, " ")
		.trim()
		.slice(0, 140);
	return cleaned || "file.bin";
}

/** A header holds only plain letters, and names come in every script: both ways of saying it are sent. */
export function disposition(kind: "inline" | "attachment", name: string): string {
	const plain = name.replace(/[^\x20-\x7e]/g, "_").replace(/["\\]/g, "");
	const whole = encodeURIComponent(name).replace(
		/['()*]/g,
		(c) => `%${c.charCodeAt(0).toString(16).toUpperCase()}`,
	);
	return `${kind}; filename="${plain}"; filename*=UTF-8''${whole}`;
}

function r2AwsClient(env: Env): AwsClient {
	if (!env.R2_ACCESS_KEY_ID || !env.R2_SECRET_ACCESS_KEY || !env.R2_ACCOUNT_ID || !env.R2_BUCKET) {
		throw new Error("R2 S3 credentials are not configured");
	}
	return new AwsClient({
		accessKeyId: env.R2_ACCESS_KEY_ID,
		secretAccessKey: env.R2_SECRET_ACCESS_KEY,
		service: "s3",
		region: "auto",
	});
}

function encodeR2Key(key: string): string {
	return key
		.split("/")
		.map((seg) => encodeURIComponent(seg))
		.join("/");
}

export async function presignR2Url(
	env: Env,
	method: "GET" | "PUT",
	key: string,
	queryParams: Record<string, string> = {},
	expiresSeconds = 3600,
): Promise<string> {
	const aws = r2AwsClient(env);
	const url = new URL(
		`https://${env.R2_ACCOUNT_ID}.r2.cloudflarestorage.com/${env.R2_BUCKET}/${encodeR2Key(key)}`,
	);
	for (const [k, v] of Object.entries(queryParams)) {
		url.searchParams.set(k, v);
	}
	url.searchParams.set("X-Amz-Expires", String(expiresSeconds));
	const signed = await aws.sign(new Request(url.toString(), { method }), {
		aws: { signQuery: true },
	});
	return signed.url;
}

export async function appendEvent(env: Env, kind: string, payload: unknown): Promise<number> {
	const res = await env.DB.prepare(
		"INSERT INTO events (kind, payload_json, created_at) VALUES (?1, ?2, ?3) RETURNING seq",
	)
		.bind(kind, JSON.stringify(payload), new Date().toISOString())
		.first<{ seq: number }>();
	return res?.seq ?? 0;
}

export async function createVaultUpload(
	req: Request,
	env: Env,
	actor: AuthActor,
): Promise<Response> {
	const body = (await req.json().catch(() => null)) as {
		name?: string;
		size?: number;
		mime?: string;
		sha256?: string;
		jobId?: string;
		job?: { url?: string; source?: string; title?: string; kind?: string };
	} | null;
	if (!body) return errResp(400, "invalid JSON body");

	const size = Number(body.size);
	if (!Number.isFinite(size) || size <= 0 || size > MAX_UPLOAD_BYTES) {
		return errResp(400, "size must be a positive integer within 50 GB");
	}
	const safeName = sanitizeFileName(body.name || "download.bin");
	const mime = String(body.mime || "application/octet-stream").slice(0, 120);
	const sha256 = body.sha256 ? String(body.sha256).trim().slice(0, 128) : null;

	const id = `v_${Date.now().toString(36)}_${randomHex(4)}`;
	const now = new Date();
	const yyyy = String(now.getUTCFullYear());
	const mm = String(now.getUTCMonth() + 1).padStart(2, "0");
	const devSlug = actor.id.replace(/[^a-zA-Z0-9_-]/g, "_").slice(0, 24) || "device";
	const key = `u/${devSlug}/${yyyy}/${mm}/${id}/${safeName}`;

	const partSize = Math.max(DEFAULT_PART_SIZE, Math.ceil(size / 250));
	const partCount = Math.max(1, Math.ceil(size / partSize));

	const mpu = await env.VAULT.createMultipartUpload(key, {
		httpMetadata: { contentType: mime },
		customMetadata: {
			vaultId: id,
			...(body.job?.url ? { sourceUrl: String(body.job.url).slice(0, 500) } : {}),
		},
	});

	const parts: Array<{ n: number; url: string }> = [];
	for (let n = 1; n <= partCount; n++) {
		const url = await presignR2Url(env, "PUT", key, {
			partNumber: String(n),
			uploadId: mpu.uploadId,
		});
		parts.push({ n, url });
	}

	const iso = nowIso();
	await env.DB.prepare(
		`INSERT INTO vault_items
			(id, job_id, device_id, r2_key, name, mime, size, sha256, source_url, source_kind, title, upload_id, status, created_at, updated_at)
		 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, 'uploading', ?13, ?13)`,
	)
		.bind(
			id,
			body.jobId || null,
			actor.id,
			key,
			safeName,
			mime,
			size,
			sha256,
			body.job?.url || null,
			body.job?.source || "device",
			body.job?.title || safeName,
			mpu.uploadId,
			iso,
		)
		.run();

	return jsonResp({
		id,
		key,
		partSize,
		uploadId: mpu.uploadId,
		parts,
	});
}

export async function completeVaultUpload(id: string, req: Request, env: Env): Promise<Response> {
	const item = await env.DB.prepare("SELECT * FROM vault_items WHERE id = ?1")
		.bind(id)
		.first<VaultItemRow>();
	if (!item) return errResp(404, "upload not found");
	if (item.status === "ready") {
		return jsonResp({ id: item.id, key: item.r2_key, size: item.size });
	}
	if (item.status !== "uploading" || !item.upload_id) {
		return errResp(409, `upload is ${item.status}`);
	}

	const body = (await req.json().catch(() => null)) as {
		parts?: Array<{ n: number; etag: string }>;
	} | null;
	if (!body?.parts?.length) return errResp(400, "parts array required");

	const uploadedParts: R2UploadedPart[] = body.parts
		.slice()
		.sort((a, b) => a.n - b.n)
		.map((p) => ({
			partNumber: Number(p.n),
			etag: String(p.etag || "").replace(/^"|"$/g, ""),
		}));

	const mpu = env.VAULT.resumeMultipartUpload(item.r2_key, item.upload_id);
	const obj = await mpu.complete(uploadedParts);

	const iso = nowIso();
	const actualSize = obj.size || item.size;
	await env.DB.prepare(
		"UPDATE vault_items SET status = 'ready', size = ?1, updated_at = ?2 WHERE id = ?3",
	)
		.bind(actualSize, iso, item.id)
		.run();

	await appendEvent(env, "vault_item", {
		id: item.id,
		key: item.r2_key,
		name: item.name,
		size: actualSize,
	});
	return jsonResp({ id: item.id, key: item.r2_key, size: actualSize });
}

export async function abortVaultUpload(id: string, env: Env): Promise<Response> {
	const item = await env.DB.prepare("SELECT * FROM vault_items WHERE id = ?1")
		.bind(id)
		.first<VaultItemRow>();
	if (!item) return errResp(404, "upload not found");
	if (item.status === "uploading" && item.upload_id) {
		await env.VAULT.resumeMultipartUpload(item.r2_key, item.upload_id)
			.abort()
			.catch(() => {});
		await env.DB.prepare("UPDATE vault_items SET status = 'aborted', updated_at = ?1 WHERE id = ?2")
			.bind(nowIso(), item.id)
			.run();
	}
	return jsonResp({ ok: true });
}

export async function listVaultItems(req: Request, env: Env): Promise<Response> {
	const u = new URL(req.url);
	const cursor = u.searchParams.get("cursor") || "";
	const q = (u.searchParams.get("q") || "").trim();
	const limit = Math.min(100, Math.max(1, Number(u.searchParams.get("limit") || "40")));

	let rows: VaultItemRow[];
	if (q) {
		const like = `%${q}%`;
		const res = await env.DB.prepare(
			`SELECT * FROM vault_items
			 WHERE status = 'ready' AND (name LIKE ?1 OR COALESCE(title, '') LIKE ?1 OR COALESCE(source_url, '') LIKE ?1)
			 ORDER BY created_at DESC, id DESC LIMIT ?2`,
		)
			.bind(like, limit + 1)
			.all<VaultItemRow>();
		rows = res.results || [];
	} else if (cursor) {
		const res = await env.DB.prepare(
			`SELECT * FROM vault_items
			 WHERE status = 'ready' AND (created_at < ?1 OR (created_at = ?1 AND id < ?2))
			 ORDER BY created_at DESC, id DESC LIMIT ?3`,
		)
			.bind(cursor.split("|")[0] || "", cursor.split("|")[1] || "", limit + 1)
			.all<VaultItemRow>();
		rows = res.results || [];
	} else {
		const res = await env.DB.prepare(
			"SELECT * FROM vault_items WHERE status = 'ready' ORDER BY created_at DESC, id DESC LIMIT ?1",
		)
			.bind(limit + 1)
			.all<VaultItemRow>();
		rows = res.results || [];
	}

	const hasMore = rows.length > limit;
	const page = hasMore ? rows.slice(0, limit) : rows;
	const last = page.at(-1);
	const nextCursor = hasMore && last ? `${last.created_at}|${last.id}` : null;

	return jsonResp({
		items: page.map((r) => ({
			id: r.id,
			jobId: r.job_id,
			key: r.r2_key,
			name: r.name,
			mime: r.mime,
			size: r.size,
			sha256: r.sha256,
			sourceUrl: r.source_url,
			sourceKind: r.source_kind,
			title: r.title,
			createdAt: r.created_at,
		})),
		nextCursor,
	});
}

export async function getVaultItemUrl(id: string, env: Env): Promise<Response> {
	const item = await env.DB.prepare("SELECT * FROM vault_items WHERE id = ?1 AND status = 'ready'")
		.bind(id)
		.first<VaultItemRow>();
	if (!item) return errResp(404, "vault item not found");

	const signedUrl = await presignR2Url(
		env,
		"GET",
		item.r2_key,
		{ "response-content-disposition": disposition("inline", item.name) },
		900,
	);
	return jsonResp({
		id: item.id,
		key: item.r2_key,
		name: item.name,
		mime: item.mime,
		size: item.size,
		expiresIn: 900,
		url: signedUrl,
		streamPath: `/api/vault/items/${item.id}/file`,
	});
}

export async function streamVaultItemFile(id: string, req: Request, env: Env): Promise<Response> {
	const item = await env.DB.prepare("SELECT * FROM vault_items WHERE id = ?1 AND status = 'ready'")
		.bind(id)
		.first<VaultItemRow>();
	if (!item) return errResp(404, "vault item not found");

	const rangeHeader = req.headers.get("range");
	const obj = await env.VAULT.get(item.r2_key, rangeHeader ? { range: req.headers } : undefined);
	if (!obj) return errResp(404, "object missing from R2");

	const headers = new Headers();
	obj.writeHttpMetadata(headers);
	headers.set("etag", obj.httpEtag);
	headers.set("accept-ranges", "bytes");
	headers.set("cache-control", "private, max-age=300");
	if (!headers.get("content-type")) headers.set("content-type", item.mime);

	const download = new URL(req.url).searchParams.get("download") === "1";
	headers.set("content-disposition", disposition(download ? "attachment" : "inline", item.name));
	// A kept file comes from a stranger. Opened here it may be looked at, but it runs nothing and reads nothing of Siphon's.
	headers.set("x-content-type-options", "nosniff");
	if (!/^(image\/(?!svg)|video\/|audio\/|application\/pdf$)/.test(item.mime)) {
		headers.set(
			"content-security-policy",
			"sandbox; default-src 'none'; style-src 'unsafe-inline'; img-src data:",
		);
	}

	if (rangeHeader && obj.range && "offset" in obj.range && "length" in obj.range) {
		const start = obj.range.offset ?? 0;
		const len = obj.range.length ?? Math.max(0, obj.size - start);
		const end = Math.max(start, start + len - 1);
		headers.set("content-range", `bytes ${start}-${end}/${obj.size}`);
		headers.set("content-length", String(len));
		return new Response(obj.body, { status: 206, headers });
	}

	headers.set("content-length", String(obj.size));
	return new Response(obj.body, { status: 200, headers });
}

export async function deleteVaultItem(id: string, env: Env): Promise<Response> {
	const item = await env.DB.prepare("SELECT * FROM vault_items WHERE id = ?1")
		.bind(id)
		.first<VaultItemRow>();
	if (!item) return errResp(404, "vault item not found");
	await env.VAULT.delete(item.r2_key).catch(() => {});
	await env.DB.prepare("DELETE FROM vault_items WHERE id = ?1").bind(id).run();
	return jsonResp({ ok: true });
}
