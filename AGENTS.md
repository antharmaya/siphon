# Working on Siphon

Read `docs/handoff/HANDOFF.md` first: what is live, what is verified, what is next.
Direction: the owner's private notes (ask).

## Layout

| Path | What |
|---|---|
| `src/siphon/` | Python engine and CLI: resolver chain (`resolve/`), yt-dlp wrapper (`ytdlp.py`), `serve` box API, hub relay (`hub_relay.py`), output checks (`validate.py`) |
| `android/` | The phone app (Kotlin/Compose). The core product: it must work fully on its own, no box or hub needed |
| `workers/siphon-hub/` | Cloudflare Worker hub (D1, R2 vault, pairing) + the relay container (`container/`) |
| `extension/` | Browser extension + native host |
| `tests/` | Python tests; `android/app/src/test/` JVM tests; `workers/siphon-hub/test/` Vitest |

## Checks (all must be green before a commit)

```sh
uv run ruff check src tests
uv run pytest -q tests/test_units.py tests/test_intent_validation.py tests/test_hub_relay.py tests/test_queue.py
uv run pytest -q tests/test_e2e.py tests/test_serve.py tests/test_api_contract.py   # ~5 min
cd android && ./gradlew testDebugUnitTest lintDebug
cd workers/siphon-hub && npm ci && npm run check && npm test
```

## Rules

- **Version:** `python3 scripts/set-version.py 0.6.0` writes it everywhere. Setting it only in the app fails the tests.
- **Commits:** author `varbees <harshavar968@gmail.com>`, Conventional Commits, no AI trailers,
  no `git add .` (add files by name).
- **Never commit secrets:** `.dev.vars`, keystores, `keystore.properties`, `cookies.txt`, tokens.
- **Release signing:** release APKs need the release key, which is not in the repo
  (`~/.config/siphon-release/keystore.properties` on the owner's laptop, or
  `SIPHON_RELEASE_KEYSTORE_PROPS`). Without it `assembleRelease` fails on purpose. Build
  `assembleDebug` elsewhere; release builds happen on the laptop.
- **Deploys and pushes to `master`** are the owner's call. Work on a branch and open a PR.
- **One fix for a class of sites, never one per site.** A site failing is a sample of a pattern
  (see the archetypes in the vision doc). Fix the pattern, add a test for it.
- **Verify by looking:** a green test is a claim. For downloads, open the file (ffprobe, a frame).
- **Public repo, product only:** no business plans, pricing, research or roadmaps here, and never the name of another
  downloader, in code, comments or docs. Say what Siphon does. Projects it is built on are credited; nobody is compared.
- **No GPL:** nothing GPL or AGPL is linked, imported, bundled or fetched. Ideas may be read about; code may not be copied.
