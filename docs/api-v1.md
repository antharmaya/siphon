# siphon engine API, v1

The one interface between the siphon engine (the daemon, today `siphon serve`) and everything
that drives it: the desktop app, the CLI, the browser extension's host, the phone page, scripts.
Clients never touch the job database or spawn downloads themselves. This file is the contract;
`tests/test_api_contract.py` checks the engine against it.

Status: **draft**, being built 2026-10. Items marked *(planned)* are not served yet.

## Rules that never change within v1

1. **Additive only.** v1 may gain endpoints, fields, event kinds and job states. It never
   removes or renames one, or changes a field's type or meaning. Clients ignore what they don't
   know. Anything that breaks this is v2, served alongside v1 until old clients are gone.
2. **Ask, don't assume.** A client reads `GET /api/v1/status` first and uses `features` to decide
   what to offer. It never infers support from `version`. (A host that assumed its CLI knew a flag
   broke every browser click on 2026-10-17.)
3. **Intent, not flags.** Clients describe what they want (URL, preset, destination). The engine
   turns that into its own arguments from an allowlist. No endpoint accepts raw CLI flags or paths.
4. **The engine owns state.** Every change goes through the API, so every change produces an event.

## Transport and access

- HTTP/1.1 on `127.0.0.1:8765` by default. Remote reach (Tailscale, a tunnel) is opt-in and
  requires the same token or a paired session.
- **Token** (`Authorization: Bearer <token>`): local clients read it from
  `$SIPHON_STATE/serve.json` (mode 0600, owner only); a browser extension or phone gets it once
  from `siphon serve token`.
- **Paired session cookie**: the phone page after pairing. Non-GET requests with a cookie must send
  `X-Siphon: 1` and a same-origin `Origin` (blocks cross-site requests).
- **Host check**: requests whose `Host` isn't loopback or an `--allow-host` name are refused
  (blocks DNS rebinding).
- `/api/*` (unversioned) stays as an alias of `/api/v1/*` for clients already in the stores.

## Resources

### Status
`GET /api/v1/status` →
```json
{"version": "0.4.0", "api": 1, "tools": {"yt-dlp": "2026.08.19", "gallery-dl": "1.30.2"}, "host": "fed", "downloads": "/home/u/Downloads",
 "features": ["jobs", "events.resume", "jobs.priority", "jobs.category", "jobs.tags", "jobs.pause", "jobs.edit"],
 "destinations": ["device", "box"], "clouds": [...], "capabilities": [...]}
```

### Jobs
A job is one thing the user asked for (a URL); it may produce many files.

| field | type | notes |
|---|---|---|
| `id` | string | 8 hex chars, stable forever |
| `url` | string | what was asked for |
| `status` | string | `held`, `pending`, `active`, `paused`, `done`, `error` (more may be added) |
| `stage` | string | finer detail: `queued`, `resolving`, `downloading`, `uploading`, `saved`; for `held`: `inspecting`, `ready`, `failed` |
| `title` | string or null | the page's title, once known |
| `found` | object[] | for `held` jobs: what the link offers (`kind`, `source`, `title`, `note`, `details` with `duration`, `formats[]`: `id`, `height`, `video`, `audio`, `size`, `approx`) |
| `link` | object or null | for `held` jobs, once `ready`: `kind` (`file`, `video`, `playlist`, `gallery`, `other`), `live`, `truncated` |
| `priority` | int | higher runs first; default 0 |
| `category` | string or null | user's label, e.g. `movies` |
| `tags` | string[] | |
| `added`, `started`, `finished` | string | local ISO time, `YYYY-MM-DDTHH:MM:SS` |
| `files` | string[] | saved paths on the engine's machine |
| `size` | int or null | total bytes of `files`, once done |
| `tried` | [name, outcome][] | what each resolver said, e.g. `["ytdlp", "Twitter extractor (0.7s)"]` |
| `chosen` | object or null | what was picked: `source`, `kind`, `note` |
| `remote` | string[] | cloud copies |
| `error` | string or null | last error, human-readable |
| `progress` | object or null | live only: `percent`, `speed`, `done`, `total` |

- `GET /api/v1/jobs` → jobs, newest first.
- `POST /api/v1/jobs` `{"url", "preset"?, "audio"?, "format"?, "section"?, "sponsorblock"?,
  "playlist"?, "dest"?, "priority"?, "category"?, "tags"?, "video"?}` → 201 job.
  `video: true` means the user picked a video (not the post's images), so the engine skips the
  image-post check (feature `jobs.video`).
  `hold: true` (feature `jobs.hold`): don't download yet. The job is `held`, the engine inspects the
  link (stage `inspecting` → `ready` with `found`, or `failed` with `error`), and it waits.
  `hold: "auto"` (feature `jobs.hold.auto`): the same look, then the job starts by itself when the link
  is one obvious thing, or stays `held` and `ready` when the `intake` settings say to ask. A failed look
  stays `held`. Check the feature first: an older engine ignores `"auto"` and starts the job at once.
- `POST /api/v1/jobs/{id}/start` `{"preset"?, "audio"?, "format"?}` → job, now `pending` with that
  choice. 409 unless `held`.
- `POST /api/v1/jobs/{id}/inspect` → job; inspects a `held` job's link again (after `failed`).
- `GET /api/v1/jobs/{id}` → job.
- `PATCH /api/v1/jobs/{id}` `{"priority"?, "category"?, "tags"?}` → job. Labels only; `category: null` clears it.
- `POST /api/v1/jobs/{id}/pause` → job. A pending job leaves the queue; a running one is stopped.
  Plain-file (segmented) downloads continue from their checkpoint on resume. Whether a yt-dlp
  download continues or restarts is not yet verified; an HLS/DASH recording through ffmpeg starts
  over. 409 if the job is done or errored.
- `POST /api/v1/jobs/{id}/resume` → job, back to `pending`. 409 unless paused.
- `POST /api/v1/jobs/{id}/retry` → job.
- `DELETE /api/v1/jobs/{id}` → `{"ok": true}`. Removes the job; files stay on disk.
- `GET /api/v1/jobs/{id}/files/{n}` → the file's bytes.
- `GET /api/v1/jobs/{id}/log?lines=N` → `{"lines": [...]}`, the end of siphon's output for the job
  (N up to 2000, default 200). Feature `jobs.log`.

### Settings
Feature `settings`. Engine-wide, stored in the job database.

- `GET /api/v1/settings` → `{"concurrency": 2, "rate_limit": null, "intake": {"always_ask": false,
  "kinds": {"file": "start", "video": "start", "playlist": "ask", "gallery": "ask", "other": "ask"}}}`.
- `PATCH /api/v1/settings` `{"concurrency"?: 1-8, "rate_limit"?: bytes/s (at least 10240) or null}` → settings.
  A raised `concurrency` starts waiting jobs at once. `rate_limit` is shared evenly by the downloads
  allowed at once and applies to each download from when it starts (running ones keep their speed).

- `PATCH` also takes `"intake": {"always_ask"?: bool, "kinds"?: {kind: "start" | "ask"}}` (feature
  `settings.intake`); kinds you leave out keep their rule. A live stream, and a list too long to count,
  always ask. The rules apply to `hold: "auto"` jobs and to the `siphon` command on a terminal.

### Events
`GET /api/v1/events` is a server-sent event stream.

- Each **stored** change is an event with an `id:` (a number that only grows, kept in the job
  database, so it survives a restart):
  - `job` — a job was added or changed; data is the full job.
  - `removed` — `{"id": ...}`.
  - `settings` — the engine's settings after a change.
- **Live progress** (`progress` events) has no `id`: it is too frequent to store, and a fresh
  `snapshot` already carries current progress.
- On connect the engine sends `snapshot` (all jobs, with `id:` set to the latest event number).
- A reconnecting client sends `Last-Event-ID: <n>` (browsers do this automatically). The engine
  replays every stored event after `n`, or sends a fresh `snapshot` if `n` is too old to replay.
- A `: ping` comment every 15 s keeps proxies from closing the stream.

## Errors
Non-2xx responses are `{"error": "<human-readable message>"}` with a fitting status: 400 bad input,
401 not authorised, 403 refused (host, origin), 404 no such thing, 409 conflict, 413 too large.
