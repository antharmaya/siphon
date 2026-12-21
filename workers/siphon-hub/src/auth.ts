import {
	type AuthActor,
	type Env,
	errResp,
	jsonResp,
	randomHex,
	sha256Hex,
	timingSafeEqualStr,
} from "./types.ts";

let certsCache: { fetchedAt: number; keys: Record<string, CryptoKey> } | null = null;

function b64uToBytes(s: string): Uint8Array<ArrayBuffer> {
	const padded = s
		.replace(/-/g, "+")
		.replace(/_/g, "/")
		.padEnd(Math.ceil(s.length / 4) * 4, "=");
	const raw = atob(padded);
	const out = new Uint8Array(new ArrayBuffer(raw.length));
	for (let i = 0; i < raw.length; i++) out[i] = raw.charCodeAt(i);
	return out;
}

async function accessKeys(team: string): Promise<Record<string, CryptoKey>> {
	if (certsCache && Date.now() - certsCache.fetchedAt < 3_600_000) return certsCache.keys;
	const resp = await fetch(`https://${team}/cdn-cgi/access/certs`);
	if (!resp.ok) throw new Error(`Access certs HTTP ${resp.status}`);
	const data = (await resp.json()) as { keys: Array<JsonWebKey & { kid: string }> };
	const keys: Record<string, CryptoKey> = {};
	for (const jwk of data.keys) {
		keys[jwk.kid] = await crypto.subtle.importKey(
			"jwk",
			jwk,
			{ name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
			false,
			["verify"],
		);
	}
	certsCache = { fetchedAt: Date.now(), keys };
	return keys;
}

export async function verifyAccessJwt(req: Request, env: Env): Promise<AuthActor | null> {
	if (env.DEV_NO_ACCESS === "yes") {
		return { kind: "access", id: "local", email: "local@dev", name: "Local Dev" };
	}
	if (!env.ACCESS_TEAM || !env.ACCESS_AUD) return null;
	const cookieMatch = (req.headers.get("cookie") || "").match(/(?:^|;\s*)CF_Authorization=([^;]+)/);
	const tok = req.headers.get("cf-access-jwt-assertion") || cookieMatch?.[1] || "";
	const parts = tok.split(".");
	if (parts.length !== 3) return null;
	const [h, pl, sig] = parts;
	try {
		const head = JSON.parse(new TextDecoder().decode(b64uToBytes(h))) as { kid?: string };
		const body = JSON.parse(new TextDecoder().decode(b64uToBytes(pl))) as {
			aud?: string[] | string;
			iss?: string;
			exp?: number;
			nbf?: number;
			email?: string;
			sub?: string;
		};
		const audList = Array.isArray(body.aud) ? body.aud : body.aud ? [body.aud] : [];
		const allowedAuds = env.ACCESS_AUD.split(",")
			.map((a) => a.trim())
			.filter(Boolean);
		if (!audList.some((a) => allowedAuds.includes(a))) return null;
		if (body.iss !== `https://${env.ACCESS_TEAM}`) return null;
		if (!body.exp || body.exp * 1000 <= Date.now()) return null;
		if (body.nbf != null && body.nbf * 1000 > Date.now() + 60_000) return null;
		if (!head.kid) return null;
		let key = (await accessKeys(env.ACCESS_TEAM))[head.kid];
		if (!key) {
			certsCache = null;
			key = (await accessKeys(env.ACCESS_TEAM))[head.kid];
		}
		if (!key) return null;
		const valid = await crypto.subtle.verify(
			"RSASSA-PKCS1-v1_5",
			key,
			b64uToBytes(sig),
			new TextEncoder().encode(`${h}.${pl}`),
		);
		if (!valid) return null;
		const email = body.email || body.sub || "owner";
		return { kind: "access", id: body.sub || email, email, name: email };
	} catch {
		return null;
	}
}

export async function verifyDeviceToken(
	req: Request,
	env: Env,
	ctx: ExecutionContext,
): Promise<AuthActor | null> {
	const authHeader = req.headers.get("authorization") || "";
	const bearer = authHeader.match(/^Bearer\s+([A-Za-z0-9_.-]{32,128})$/)?.[1];
	const cookieMatch = (req.headers.get("cookie") || "").match(
		/(?:^|;\s*)siphon=([A-Za-z0-9_.-]{32,128})/,
	);
	const cookieToken = cookieMatch?.[1];
	const token = bearer || cookieToken;
	if (!token) return null;

	// Paired cookies also require X-Siphon: 1 on mutations (matching desktop serve.py).
	if (!bearer && cookieToken && req.method !== "GET" && req.headers.get("x-siphon") !== "1") {
		return null;
	}

	const hash = await sha256Hex(token);
	const row = await env.DB.prepare(
		"SELECT id, name, email, last_seen FROM devices WHERE token_hash = ?1 AND revoked_at IS NULL",
	)
		.bind(hash)
		.first<{ id: string; name: string; email: string; last_seen: string | null }>();
	if (!row) return null;

	if (!row.last_seen || Date.now() - Date.parse(row.last_seen) > 3_600_000) {
		ctx.waitUntil(
			env.DB.prepare("UPDATE devices SET last_seen = ?1 WHERE id = ?2")
				.bind(new Date().toISOString(), row.id)
				.run()
				.catch(() => {}),
		);
	}
	return { kind: "device", id: row.id, email: row.email, name: row.name };
}

export async function authenticate(
	req: Request,
	env: Env,
	ctx: ExecutionContext,
): Promise<AuthActor | null> {
	const relaySecret = req.headers.get("x-siphon-relay") || "";
	if (relaySecret && env.RELAY_SECRET && timingSafeEqualStr(relaySecret, env.RELAY_SECRET)) {
		return { kind: "relay", id: "relay", email: "relay@siphon", name: "Box Relay" };
	}
	const device = await verifyDeviceToken(req, env, ctx);
	if (device) return device;
	return verifyAccessJwt(req, env);
}

export function verifyRelaySecret(req: Request, env: Env): boolean {
	const header = req.headers.get("x-siphon-relay") || "";
	return Boolean(header && env.RELAY_SECRET && timingSafeEqualStr(header, env.RELAY_SECRET));
}

const CODE_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
const PAIR_FAILS_DAILY_CAP = 20;

export function normalizePairCode(raw: string): string {
	return String(raw || "")
		.toUpperCase()
		.replace(/[^A-Z0-9]/g, "");
}

export async function createPairCode(env: Env, email: string): Promise<Response> {
	const bytes = crypto.getRandomValues(new Uint8Array(10));
	const code = Array.from(bytes, (b) => CODE_ALPHABET[b % CODE_ALPHABET.length]).join("");
	const now = new Date();
	const expiresAt = new Date(now.getTime() + 10 * 60_000).toISOString();
	await env.DB.prepare("DELETE FROM pair_codes WHERE expires_at < ?1")
		.bind(now.toISOString())
		.run();
	await env.DB.prepare(
		"INSERT INTO pair_codes (code_hash, email, created_at, expires_at) VALUES (?1, ?2, ?3, ?4)",
	)
		.bind(await sha256Hex(code), email, now.toISOString(), expiresAt)
		.run();
	return jsonResp({
		code: `${code.slice(0, 5)}-${code.slice(5)}`,
		expires_at: expiresAt,
	});
}

export async function redeemPairCode(req: Request, env: Env): Promise<Response> {
	const day = new Date().toISOString().slice(0, 10);
	const failRow = await env.DB.prepare("SELECT count FROM pair_failures WHERE day = ?1")
		.bind(day)
		.first<{ count: number }>();
	if ((failRow?.count ?? 0) >= PAIR_FAILS_DAILY_CAP) {
		return errResp(429, "Too many failed pairing attempts today");
	}

	const body = (await req.json().catch(() => null)) as { code?: string; name?: string } | null;
	const code = normalizePairCode(body?.code || "");
	const name =
		String(body?.name || "")
			.trim()
			.slice(0, 60) || "Phone";
	const now = new Date().toISOString();

	const validCode = code.length >= 8 && code.length <= 12;
	const redeemed = validCode
		? await env.DB.prepare(
				"UPDATE pair_codes SET used_at = ?1 WHERE code_hash = ?2 AND used_at IS NULL AND expires_at > ?1 RETURNING email",
			)
				.bind(now, await sha256Hex(code))
				.first<{ email: string }>()
		: null;

	if (!redeemed) {
		await env.DB.prepare(
			"INSERT INTO pair_failures (day, count) VALUES (?1, 1) ON CONFLICT(day) DO UPDATE SET count = count + 1",
		)
			.bind(day)
			.run();
		return errResp(401, "Pairing code is invalid or expired");
	}

	const token = randomHex(32);
	const deviceId = `dev_${Date.now().toString(36)}_${randomHex(4)}`;
	await env.DB.prepare(
		"INSERT INTO devices (id, name, email, token_hash, created_at, last_seen) VALUES (?1, ?2, ?3, ?4, ?5, ?5)",
	)
		.bind(deviceId, name, redeemed.email, await sha256Hex(token), now)
		.run();

	return jsonResp(
		{
			ok: true,
			token,
			device: { id: deviceId, name, email: redeemed.email },
		},
		200,
		{
			"set-cookie": `siphon=${token}; Path=/; HttpOnly; Secure; SameSite=Strict; Max-Age=2592000`,
		},
	);
}
