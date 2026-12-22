# siphon-hub

Your own Siphon on the web: paste a link in a browser and it is on every device you own. One Cloudflare Worker with R2 and D1, and a container for the hard links. Ours runs at `https://siphon.antharmaya.com`; the page itself is `src/ui.ts`, `src/page.css.ts` and `src/page.js.ts`.

## Resources

- **R2 bucket**: `siphon-vault` (with CORS configured for `ETag` and presigned multipart uploads/downloads)
- **D1 database**: `siphon-db` (`migrations/0001_init.sql`)
- **Cloudflare Access**: protects `/` and pairing/device admin endpoints; `/api/pair`, `/api/v1/*`, `/api/vault/*`, `/api/relay/*`, and `/health` accept paired device Bearer tokens, pairing cookies, or `X-Siphon-Relay`.
- **Relay (container, default)**: hard jobs run in a Cloudflare Container (`RelayContainer`, `src/container.ts`, image in `container/`). It starts when a job is queued, claims and downloads with the repo's own siphon (yt-dlp, ffmpeg), uploads straight to `siphon-vault`, and sleeps 5 minutes after the work runs out. One instance, `basic` size. Set `RELAY_MODE` to `tunnel` to go back to the laptop.
- **Daily maintenance** (cron 03:17 UTC): aborts vault uploads left unfinished for a day and deletes their rows, fails relay jobs with no progress for 2 hours, and drops old pairing-limit rows.
- **Pairing limits**: wrong codes are limited per network (5 per 10 minutes, 30 a day), so nobody else can lock out pairing.
- **Path A relay (laptop, fallback)**: `siphon serve --hub` runs locally behind the named Cloudflare Tunnel `siphon-box` (`box-relay.antharmaya.com`). Any hard job queued on `siphon-hub` is claimed by the Box, downloaded with full `yt-dlp` / Chrome `blob:` support, uploaded directly into `siphon-vault` via `/api/vault/uploads`, and cleaned up from local disk.

## Local checks & deploy

```sh
npm install
npm run check
npm test                                   # no Docker needed; the container is not started
# once: apply migrations/0002_pair_limits.sql to siphon-db the same way 0001 was applied
npx cf deploy --secrets-file .dev.vars     # builds container/Dockerfile from the repo root (needs Docker)
```

Try the relay image on its own before deploying:

```sh
docker build -f workers/siphon-hub/container/Dockerfile -t siphon-relay .   # from the repo root
docker run --rm -p 8080:8080 -e SIPHON_HUB_URL=https://siphon.antharmaya.com \
  -e SIPHON_RELAY_SECRET=... siphon-relay
curl localhost:8080/health
```
