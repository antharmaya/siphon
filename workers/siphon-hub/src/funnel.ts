import { sanitizeFileName, appendEvent } from "./vault.ts";
import { type AuthActor, type Env, nowIso, randomHex } from "./types.ts";

const MAX_EDGE_STREAM_BYTES = 120_000_000; // 120 MB edge pull ceiling; larger or heavy streams hand off to Box Relay

export function assertSafeHttpUrl(raw: string): URL {
	let url: URL;
	try {
		url = new URL(raw);
	} catch {
		throw new Error("Invalid URL");
	}
	if (url.protocol !== "http:" && url.protocol !== "https:") {
		throw new Error("Only http:// and https:// URLs are allowed");
	}
	const host = url.hostname.toLowerCase().replace(/^\[|\]$/g, "");
	if (
		!host ||
		host === "localhost" ||
		host.endsWith(".localhost") ||
		host.endsWith(".local") ||
		host.endsWith(".internal") ||
		host === "metadata.google.internal" ||
		host.startsWith("127.") ||
		host.startsWith("10.") ||
		host.startsWith("192.168.") ||
		host.startsWith("169.254.") ||
		host.startsWith("0.") ||
		/^172\.(1[6-9]|2\d|3[01])\./.test(host) ||
		host === "::1" ||
		host === "::" ||
		host.startsWith("fe80:") ||
		host.startsWith("fc") ||
		host.startsWith("fd")
	) {
		throw new Error("Private or loopback addresses cannot be fetched from the cloud");
	}
	return url;
}

interface ResolvedMediaCandidate {
	url: string;
	name: string;
	mime: string;
	kind: string;
	title?: string;
}

function inferExtFromMime(mime: string): string {
	const m = mime.toLowerCase();
	if (m.includes("mp4")) return "mp4";
	if (m.includes("webm")) return "webm";
	if (m.includes("mpeg") && m.includes("audio")) return "mp3";
	if (m.includes("m4a") || m.includes("mp4a")) return "m4a";
	if (m.includes("png")) return "png";
	if (m.includes("jpeg") || m.includes("jpg")) return "jpg";
	if (m.includes("webp")) return "webp";
	if (m.includes("gif")) return "gif";
	if (m.includes("pdf")) return "pdf";
	if (m.includes("zip")) return "zip";
	return "bin";
}

export function inferNameFromResponse(
	url: string,
	headers: Headers,
	fallbackStem = "siphon",
): string {
	const cd = headers.get("content-disposition") || "";
	const utf8 = cd.match(/filename\*=(?:UTF-8''|utf-8'')([^;\r\n]+)/)?.[1];
	const plain = cd.match(/filename="?([^";\r\n]+)"?/)?.[1];
	if (utf8 || plain) {
		try {
			return sanitizeFileName(decodeURIComponent(utf8 || plain || ""));
		} catch {
			return sanitizeFileName(utf8 || plain || "");
		}
	}
	const cleanPath = url.split("?")[0].split("#")[0].split("/").pop() || "";
	if (cleanPath && cleanPath.includes(".")) {
		try {
			return sanitizeFileName(decodeURIComponent(cleanPath));
		} catch {
			return sanitizeFileName(cleanPath);
		}
	}
	const mime = (headers.get("content-type") || "application/octet-stream").split(";")[0];
	return `${sanitizeFileName(fallbackStem)}.${inferExtFromMime(mime)}`;
}

function extractXTweetId(rawUrl: string): string | null {
	const m = rawUrl.match(
		/^https?:\/\/(?:www\.|mobile\.)?(?:x\.com|twitter\.com)\/[^/]+\/status\/(\d+)/i,
	);
	return m?.[1] || null;
}

function syndicationToken(id: string): string {
	return ((Number(id) / 1e15) * Math.PI).toString(36).replace(/(0+|\.)/g, "");
}

async function resolvePublicXPost(tweetId: string): Promise<{
	title: string;
	candidates: ResolvedMediaCandidate[];
	note: string;
} | null> {
	const endpoint = `https://cdn.syndication.twimg.com/tweet-result?id=${tweetId}&lang=en&token=${syndicationToken(tweetId)}`;
	const resp = await fetch(endpoint, {
		headers: {
			"user-agent": "Mozilla/5.0 (compatible; SiphonEdge/1.0)",
			accept: "application/json",
		},
		signal: AbortSignal.timeout(8000),
	});
	if (!resp.ok) return null;
	const data = (await resp.json().catch(() => null)) as {
		text?: string;
		user?: { screen_name?: string; name?: string };
		mediaDetails?: Array<{
			type?: string;
			media_url_https?: string;
			video_info?: {
				variants?: Array<{ bitrate?: number; content_type?: string; url?: string }>;
			};
		}>;
	} | null;
	if (!data?.mediaDetails?.length) return null;

	const author = data.user?.screen_name || data.user?.name || "x";
	const cleanSnippet = (data.text || "")
		.replace(/https?:\/\/\S+/g, "")
		.trim()
		.slice(0, 64);
	const title = cleanSnippet ? `${author} - ${cleanSnippet}` : `${author} (${tweetId})`;

	const candidates: ResolvedMediaCandidate[] = [];
	data.mediaDetails.forEach((media, idx) => {
		if (media.video_info?.variants?.length) {
			const mp4s = media.video_info.variants
				.filter((v) => v.url && (!v.content_type || v.content_type.includes("mp4")))
				.sort((a, b) => (b.bitrate || 0) - (a.bitrate || 0));
			const best = mp4s[0];
			if (best?.url) {
				const suffix = data.mediaDetails!.length > 1 ? `_${idx + 1}` : "";
				candidates.push({
					url: best.url,
					name: sanitizeFileName(`${title}${suffix}.mp4`),
					mime: "video/mp4",
					kind: media.type === "animated_gif" ? "gif" : "video",
					title,
				});
			}
		} else if (media.media_url_https) {
			const hiRes = media.media_url_https.includes("?")
				? media.media_url_https
				: `${media.media_url_https}?name=orig`;
			const ext = media.media_url_https.split(".").pop()?.split("?")[0] || "jpg";
			const suffix = data.mediaDetails!.length > 1 ? `_${idx + 1}` : "";
			candidates.push({
				url: hiRes,
				name: sanitizeFileName(`${title}${suffix}.${ext}`),
				mime: ext === "png" ? "image/png" : "image/jpeg",
				kind: "image",
				title,
			});
		}
	});

	if (!candidates.length) return null;
	return {
		title,
		candidates,
		note: `X syndication (${candidates.length} item${candidates.length > 1 ? "s" : ""})`,
	};
}

async function fetchSafeResponse(targetUrl: string): Promise<Response> {
	let current = assertSafeHttpUrl(targetUrl).toString();
	for (let hops = 0; hops < 5; hops++) {
		const resp = await fetch(current, {
			method: "GET",
			redirect: "manual",
			headers: { "user-agent": "Mozilla/5.0 (compatible; SiphonEdge/1.0)" },
			signal: AbortSignal.timeout(25_000),
		});
		if (resp.status >= 300 && resp.status < 400) {
			const loc = resp.headers.get("location");
			if (!loc) throw new Error(`Redirect HTTP ${resp.status} without location`);
			current = assertSafeHttpUrl(new URL(loc, current).toString()).toString();
			continue;
		}
		return resp;
	}
	throw new Error("Too many redirects");
}

async function pullSingleMediaToR2(
	env: Env,
	actor: AuthActor,
	jobId: string,
	candidate: ResolvedMediaCandidate,
): Promise<{ id: string; key: string; name: string; size: number; mime: string }> {
	const resp = await fetchSafeResponse(candidate.url);
	if (!resp.ok || !resp.body) {
		throw new Error(`HTTP ${resp.status}`);
	}
	const ct = (
		resp.headers.get("content-type") ||
		candidate.mime ||
		"application/octet-stream"
	).split(";")[0];
	if (
		ct.includes("text/html") ||
		ct.includes("application/xhtml") ||
		ct.includes("mpegurl") ||
		ct.includes("dash+xml")
	) {
		throw new Error(`Unsupported edge content-type ${ct}`);
	}
	const lenHeader = Number(resp.headers.get("content-length") || "0");
	if (lenHeader > MAX_EDGE_STREAM_BYTES) {
		throw new Error(`Too large for edge stream (${lenHeader} bytes)`);
	}

	const finalName =
		candidate.name || inferNameFromResponse(resp.url || candidate.url, resp.headers);
	const vaultId = `v_${Date.now().toString(36)}_${randomHex(4)}`;
	const now = new Date();
	const yyyy = String(now.getUTCFullYear());
	const mm = String(now.getUTCMonth() + 1).padStart(2, "0");
	const key = `u/edge/${yyyy}/${mm}/${vaultId}/${finalName}`;

	const obj = await env.VAULT.put(key, resp.body, {
		httpMetadata: { contentType: ct },
		customMetadata: {
			vaultId,
			jobId,
			sourceUrl: candidate.url.slice(0, 500),
		},
	});
	if (!obj) throw new Error("R2 put returned null");

	const iso = nowIso();
	await env.DB.prepare(
		`INSERT INTO vault_items
			(id, job_id, device_id, r2_key, name, mime, size, sha256, source_url, source_kind, title, status, created_at, updated_at)
		 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, NULL, ?8, ?9, ?10, 'ready', ?11, ?11)`,
	)
		.bind(
			vaultId,
			jobId,
			actor.id,
			key,
			finalName,
			ct,
			obj.size,
			candidate.url,
			candidate.kind,
			candidate.title || finalName,
			iso,
		)
		.run();

	await appendEvent(env, "vault_item", { id: vaultId, key, name: finalName, size: obj.size });
	return { id: vaultId, key, name: finalName, size: obj.size, mime: ct };
}

export async function tryEdgeFunnel(
	url: string,
	jobId: string,
	env: Env,
	actor: AuthActor,
): Promise<
	| {
			handled: true;
			title: string;
			tried: Array<[string, string]>;
			chosen: { source: string; kind: string; note: string };
			items: Array<{ id: string; key: string; name: string; size: number; mime: string }>;
	  }
	| {
			handled: false;
			tried: Array<[string, string]>;
	  }
> {
	const tried: Array<[string, string]> = [];
	const t0 = Date.now();
	const elapsed = () => `${((Date.now() - t0) / 1000).toFixed(1)}s`;

	// 1. Fast X/Twitter syndication resolution for public posts (videos, GIFs, multi-image posts)
	const tweetId = extractXTweetId(url);
	if (tweetId) {
		try {
			const x = await resolvePublicXPost(tweetId);
			if (x) {
				const saved = [];
				for (const c of x.candidates) {
					saved.push(await pullSingleMediaToR2(env, actor, jobId, c));
				}
				tried.push(["edge-x", `${x.note} (${elapsed()})`]);
				return {
					handled: true,
					title: x.title,
					tried,
					chosen: {
						source: "edge-x",
						kind: saved[0]?.mime.startsWith("image/") ? "image" : "video",
						note: "R2 siphon-vault",
					},
					items: saved,
				};
			}
			tried.push(["edge-x", `no public media (${elapsed()})`]);
		} catch (e) {
			tried.push(["edge-x", `${e instanceof Error ? e.message : "failed"} (${elapsed()})`]);
		}
		return { handled: false, tried };
	}

	// 2. Direct binary/media URL probe & stream into R2
	try {
		const headResp = await fetch(assertSafeHttpUrl(url).toString(), {
			method: "HEAD",
			redirect: "follow",
			headers: { "user-agent": "Mozilla/5.0 (compatible; SiphonEdge/1.0)" },
			signal: AbortSignal.timeout(7000),
		});
		if (headResp.ok) {
			const ct = (headResp.headers.get("content-type") || "").split(";")[0].toLowerCase();
			const cl = Number(headResp.headers.get("content-length") || "0");
			const looksHtml = !ct || ct.includes("text/html") || ct.includes("application/xhtml");
			const isPlaylist = ct.includes("mpegurl") || ct.includes("dash+xml");
			if (!looksHtml && !isPlaylist && (!cl || cl <= MAX_EDGE_STREAM_BYTES)) {
				const name = inferNameFromResponse(headResp.url || url, headResp.headers);
				const saved = await pullSingleMediaToR2(env, actor, jobId, {
					url: headResp.url || url,
					name,
					mime: ct,
					kind: ct.startsWith("video/") ? "video" : ct.startsWith("audio/") ? "audio" : "file",
					title: name,
				});
				tried.push(["edge-direct", `${ct} (${elapsed()})`]);
				return {
					handled: true,
					title: saved.name,
					tried,
					chosen: {
						source: "edge-direct",
						kind: ct.startsWith("video/") ? "video" : "file",
						note: "R2 siphon-vault",
					},
					items: [saved],
				};
			}
			tried.push(["edge-direct", `${looksHtml ? "HTML page" : ct || "not direct"} (${elapsed()})`]);
		} else {
			tried.push(["edge-direct", `HTTP ${headResp.status} (${elapsed()})`]);
		}
	} catch (e) {
		tried.push(["edge-direct", `${e instanceof Error ? e.message : "probe error"} (${elapsed()})`]);
	}

	return { handled: false, tried };
}
