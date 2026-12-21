# Siphon vault on Cloudflare (Phase B design)

Status: built and live by the laptop session (`workers/siphon-hub`, master 27bd4f2). The live
contract is in the code; the section "Live contract vs this design" lists where it differs.

## What it is

One private place where every finished download lands, whichever device made it: the phone,
the laptop Box, or the browser extension. It is a **personal vault**, not a public download
service: only the owner's signed-in browser and the owner's paired devices can use it. It
does not fetch links for anyone else.

## Pieces

| Piece | Cloudflare product | Name |
|---|---|---|
| API + web library | Worker with static assets | `siphon-hub` at `siphon.antharmaya.com` |
| Files | R2 bucket (no egress fees) | `siphon-vault` |
| Library rows | D1 | `siphon-db` |
| Web sign-in | Cloudflare Access (same team as yaana) | app `siphon.antharmaya.com/*` except the device paths below |
| Hard jobs | not in the Worker | the existing `siphon serve` Box, reached through a Cloudflare Tunnel (Path A) |

Same shape as yaana's tower: Worker + Assets + D1 + R2, Access in front of the web UI, and a
device-token side door for the app. Free plan covers it (R2 10 GB, D1, Workers 100k req/day,
Access up to 50 users). A Container (paid) is not needed for this design.

## Auth (copy yaana's model)

- **Browser**: Cloudflare Access on `siphon.antharmaya.com/*`. The Worker also checks the
  `Cf-Access-Jwt-Assertion` header against the team's certs, so a request that skips Access
  (e.g. a `workers.dev` URL, which should be disabled) is refused.
- **Devices** (phone, Box, extension): Access bypass only for `/api/device/*`, `/api/vault/*`
  and `/api/v1/*`. These need `Authorization: Bearer <device token>`.
- **Pairing**: the signed-in web UI shows an 8-digit code valid for 5 minutes
  (`POST /api/pair/start`). The device sends it once (`POST /api/device/pair` with
  `{code, name, kind}`) and gets a random 32-byte token. D1 stores only `sha256(token)`, the
  device name and kind, created and last-seen times. Revoking a device deletes its row.
- Rate-limit `/api/device/pair` (e.g. 5 tries per IP per 10 minutes) so codes can't be guessed.

## Upload: device to R2 without Worker CPU

Large files go straight from the device to R2 with presigned multipart URLs (R2's S3 API).
The Worker only signs and records.

```
POST /api/vault/uploads
  {"name","size","mime","sha256"?, "job": {"url","source","title"}}
  → {"id","key","uploadId","partSize": 8388608,
     "parts": [{"n":1,"url":"<presigned PUT, 1h>"}, …]}

PUT <part url>               → 200, ETag          (device → R2 directly)

POST /api/vault/uploads/:id/complete  {"parts":[{"n","etag"}]}
  → {"id","key","size"}       (Worker calls CompleteMultipartUpload, writes the D1 row)

DELETE /api/vault/uploads/:id          (abort; also a daily cron aborts uploads older than 24h)
```

Small files (under one part) use a single presigned PUT; same complete call.

Keys: `u/<device-id>/<yyyy>/<mm>/<item-id>/<safe-name>`. The S3 access key used for signing
lives in Worker secrets and is scoped to `siphon-vault` only.

## Reading

```
GET /api/vault/items?cursor=&q=&kind=      → library page (from D1)
GET /api/vault/items/:id/url               → presigned GET, 15 min, Range works (stream on phone)
DELETE /api/vault/items/:id                → R2 delete + D1 row delete
```

## D1 schema (first cut)

```sql
CREATE TABLE devices (
  id TEXT PRIMARY KEY, name TEXT NOT NULL, kind TEXT NOT NULL,      -- phone | box | extension
  token_sha256 TEXT NOT NULL UNIQUE, created_at INTEGER NOT NULL, last_seen_at INTEGER
);
CREATE TABLE items (
  id TEXT PRIMARY KEY, key TEXT NOT NULL UNIQUE, name TEXT NOT NULL, mime TEXT, size INTEGER,
  sha256 TEXT, device_id TEXT REFERENCES devices(id),
  source_url TEXT, source TEXT, title TEXT,                         -- provenance, like siphon.jsonl
  created_at INTEGER NOT NULL, deleted_at INTEGER
);
CREATE TABLE uploads (
  id TEXT PRIMARY KEY, item_id TEXT NOT NULL, upload_id TEXT NOT NULL, key TEXT NOT NULL,
  device_id TEXT NOT NULL, created_at INTEGER NOT NULL
);
CREATE INDEX items_created ON items(created_at DESC);
```

Offline-first sync (offgrid-sync style `sync_log` + seq cursor) can come later; the first
version only needs the library listing, so devices can just page `GET /api/vault/items`.

## Jobs the phone can't do (escalation)

The phone's escalation hook posts to `/api/v1/jobs` on whatever Box URL is set. Two options,
no Android change either way:

1. **Box URL = the laptop** behind a named Cloudflare Tunnel (`box.antharmaya.com`, also
   behind Access with a device-token bypass). Recommended first.
2. **Box URL = the hub Worker**, if it implements `/api/v1/jobs` by forwarding to the tunnel.
   Only worth it if one URL for everything matters.

The Box uploads finished files to the vault with the same upload API (it is just another
paired device), so the phone sees them in the library.

## Not in this design

- No fetching of arbitrary links inside the Worker for other people. The Worker never acts as
  an open proxy.
- Nothing that gets past sites' bot protection.
- Google Drive forwarding: decided later.

## Android side (after the Worker exists)

- Settings: "Vault" row (pair with code, like the Box).
- Optional per-job "Save to vault" and a "Back up downloads to vault" toggle (off by default).
- Library tab shows Device / Vault badges; "Stream" uses the 15-minute GET URL.

## Live contract vs this design

Checked against `workers/siphon-hub/src` at 27bd4f2. The Android client follows the live code.

| Topic | This design | Live hub | Android |
|---|---|---|---|
| Pair code | 8 digits, 5 min | 10 characters (2-9, A-Z without I/L/O), shown `ABCDE-23456`, 10 min, from `POST /api/pair/code` on the signed-in page | accepts both 8-digit Box codes and 10-character hub codes |
| Pair endpoint | `POST /api/device/pair` | `POST /api/pair` `{code, name}` → `{ok, token, device}` + `siphon` cookie | stores the token as a Bearer token (cookie only for a desktop Box) |
| Pair guessing limit | 5 per IP per 10 min | 20 failures per day for everyone, then 429 | none needed; note a stranger could use up the day's 20 tries and block pairing until tomorrow |
| Device paths | `/api/device/*` | none; `/api/devices` (list/revoke) is behind Access | not used |
| Upload part size | fixed 8 MiB | `max(8 MiB, size/250)`; one presigned URL per part in the create reply | uses the hub's part size; parts over 32 MiB are staged in the cache dir, not memory |
| Upload body field | `job: {url, source, title}` | same, plus optional `jobId` | sends `job` |
| Stale uploads | daily cron aborts uploads older than 24 h | no cron; an abandoned upload stays `uploading` in D1 and as an incomplete R2 multipart | client aborts on any failure; a cron is still worth adding on the hub |
| Signed GET | 15 min | 15 min, plus a Worker-streamed `/api/vault/items/:id/file` with Range | unchanged; job files pull through `/api/v1/jobs/:id/files/:n` |
| Event stream | n/a | `/api/v1/events` closes after ~20 s by design; clients reconnect with `Last-Event-ID` | reconnects quietly instead of showing "not connected" each time |
| Status | n/a | `/api/v1/status` features include `vault` and `relay` | "Back up to vault" is only offered when `vault` is listed |
