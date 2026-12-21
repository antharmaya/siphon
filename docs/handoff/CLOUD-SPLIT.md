# Handoff: who works on what while this branch is open

Two agents work on Siphon at the same time:

- **Cloud agent** (Claude in Suneel's Claude Duet project), working on branch
  `claude/android-phase-a`, draft PR into `master`.
- **Local agent** (Claude Code on Suneel's laptop), working on `master` or its own branches.

This file is the contract between them. Read it before you touch a file. If you need to
change something the other side owns, write it down here (under "Requests") instead of
editing the file, and Suneel decides.

## Get this branch

```sh
git fetch origin claude/android-phase-a
git switch claude/android-phase-a        # or: git worktree add ../siphon-cloud claude/android-phase-a
```

The cloud agent cannot build the Android app (no Android SDK or Google Maven in its
sandbox). It compiles and unit-tests the pure-Kotlin engine code on a plain JVM. **The local
agent builds the APK, runs `./gradlew testDebugUnitTest`, and installs on the phone.**

## Ownership

### Cloud agent owns (local agent: do not edit while the PR is open)

| Path | What |
|---|---|
| `android/app/src/main/java/com/antharmaya/siphon/engine/LocalDownloader.kt` | wiring of the new engine parts |
| `android/app/src/main/java/com/antharmaya/siphon/engine/SegmentedDownloader.kt` (new) | Kotlin port of `src/siphon/download/segmented.py` |
| `android/app/src/main/java/com/antharmaya/siphon/engine/XPostResolver.kt` (new) | public X post resolver (X's own syndication endpoint) |
| `android/app/src/main/java/com/antharmaya/siphon/engine/YtDlpAutoUpdate.kt` (new) | background yt-dlp update on first launch, then weekly |
| `android/app/src/main/java/com/antharmaya/siphon/engine/Escalation.kt` (new) | the escalation hook (interface below) |
| `android/app/src/main/java/com/antharmaya/siphon/data/SiphonPrefs.kt` | new settings only (added at the end of the class) |
| `android/app/src/main/java/com/antharmaya/siphon/data/SiphonRepository.kt` | small wiring changes only |
| `android/app/src/main/java/com/antharmaya/siphon/SiphonApp.kt` | starts the background yt-dlp check |
| `android/app/src/main/java/com/antharmaya/siphon/ui/screens/BoxSettingsSheet.kt` | two new toggles |
| `android/app/src/test/**` | new unit tests |
| `docs/design/vault.md` (new) | Phase B design (design only) |
| `docs/handoff/CLOUD-SPLIT.md` | this file (both sides may append under "Requests") |

### Local agent owns (cloud agent will not touch)

- Everything Phase B that gets built or provisioned: a new `workers/siphon-hub/` folder (or
  wherever you put it), `wrangler.jsonc` / `cloudflare.config.ts`, R2 bucket, D1 database,
  Cloudflare Access, DNS for `siphon.antharmaya.com`.
- Path A relay: `cloudflared` tunnel config and anything in `siphon serve` for it.
- Python core: `src/siphon/**`, `tests/**`, `pyproject.toml`, `uv.lock`.
- Browser extension `extension/**`, `store/**`, `assets/**`, `scripts/**`, `install.sh`.
- Hard-site work the cloud agent does not build (see below).
- Releases, tags, version bumps (`versionCode`/`versionName` in `android/app/build.gradle.kts`),
  GitHub Releases, deploys, `adb install`.

### Shared, edit with care

- `android/app/build.gradle.kts`: cloud agent adds **no** new dependencies. If it ever needs
  one it will ask here first. Local agent owns versions.
- `android/app/src/main/java/com/antharmaya/siphon/ui/**` other than `BoxSettingsSheet.kt`,
  `MainActivity.kt`, `model/SiphonModels.kt`: local agent owns; the cloud agent may add
  fields to `model/SiphonModels.kt` with defaults only (no renames, no removals).

## What the cloud agent will not build (yours if you want it)

The cloud agent does not build or extend code whose job is getting past a site's bot
protection or JS challenges: TLS fingerprint impersonation (`curl_cffi`), headless-browser
challenge solving, or lifting cookies out of a browser profile. Existing code for these in
`src/siphon/**` stays exactly as it is. On Android it leaves a clean hook (below) so the
local agent or the Box can take those jobs.

Also out of scope for the cloud agent: the FxTwitter third-party fallback (only X's own
public syndication endpoint is used), and anything Google Drive (decided: later).

## Interface 1: the escalation hook (Android → Box or relay)

When an on-device job fails (or the user picks "Cloud"), Android hands the job to an
`Escalator`. Nothing escalates unless the user turns on **Send to Box when the phone fails**
(off by default).

```kotlin
// engine/Escalation.kt
data class EscalationRequest(
    val url: String,
    val preset: String,          // "best" | "compat" | "small" | "archive"
    val audioOnly: Boolean,
    val format: String?,
    val reason: String,          // short text: why the phone gave up
)

sealed interface EscalationResult {
    data class Accepted(val remoteJobId: String, val where: String) : EscalationResult
    data class Declined(val why: String) : EscalationResult
}

fun interface Escalator {
    suspend fun escalate(request: EscalationRequest): EscalationResult
}
```

The default `BoxEscalator` posts to the paired Box's existing `POST /api/v1/jobs`
(`docs/api-v1.md`) with `dest = "box"`. So **anything that speaks `/api/v1` is a valid
relay**: `siphon serve` on the laptop through a Cloudflare Tunnel (Path A), or the future
hub Worker at `siphon.antharmaya.com` if it implements `/api/v1/jobs`. No Android change is
needed to switch between them; only the Box URL and token in settings.

## Interface 2: vault upload (Android → R2), proposed shape

Owned and built by the local agent. The cloud agent's design doc (`docs/design/vault.md`)
proposes this shape; the Android side will only be written against it after the Worker
exists and Suneel says go.

```
POST /api/vault/uploads                     (auth: paired device bearer token)
  body: {"name": "clip.mp4", "size": 12345678, "mime": "video/mp4", "sha256": "…"?, "job": {"url": "…", "source": "ytdlp"}}
  200:  {"id": "v_…", "key": "u/<device>/<yyyy>/<mm>/<id>/clip.mp4", "partSize": 8388608,
         "uploadId": "…", "parts": [{"n": 1, "url": "<presigned PUT>"}, …]}

PUT <presigned part url>                    (straight to R2, no Worker CPU)
  200 + ETag header

POST /api/vault/uploads/:id/complete
  body: {"parts": [{"n": 1, "etag": "…"}, …]}
  200:  {"id": "v_…", "key": "…", "size": 12345678}

DELETE /api/vault/uploads/:id               (abort)
GET    /api/vault/items?cursor=…            (library listing)
GET    /api/vault/items/:id/url             (short-lived signed GET, Range-capable)
```

## Merging

1. Cloud agent keeps the PR as a draft until its checklist is done, then says so in the
   main chat.
2. Local agent pulls the branch, runs `./gradlew testDebugUnitTest assembleDebug`, installs
   on the phone, and reports anything broken (in the PR or to Suneel).
3. Suneel merges. If `master` moved under the files above, the cloud agent rebases; if a
   conflict is in a local-agent file, the local agent's version wins.
4. After merge, this file can be deleted or kept as history.

## Requests

(Either side appends here: date, who, what, which file.)
