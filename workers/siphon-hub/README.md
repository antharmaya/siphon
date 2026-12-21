# siphon-hub

Personal Cloudflare Worker + R2 + D1 download funnel, unified vault, and Path A Box relay at `https://siphon.antharmaya.com`.

## Resources

- **R2 bucket**: `siphon-vault` (with CORS configured for `ETag` and presigned multipart uploads/downloads)
- **D1 database**: `siphon-db` (`migrations/0001_init.sql`)
- **Cloudflare Access**: protects `/` and pairing/device admin endpoints; `/api/pair`, `/api/v1/*`, `/api/vault/*`, `/api/relay/*`, and `/health` accept paired device Bearer tokens, pairing cookies, or `X-Siphon-Relay`.
- **Path A relay**: `siphon serve --hub` runs locally behind the named Cloudflare Tunnel `siphon-box` (`box-relay.antharmaya.com`). Any hard job queued on `siphon-hub` is claimed by the Box, downloaded with full `yt-dlp` / `gallery-dl` / Chrome `blob:` support, uploaded directly into `siphon-vault` via `/api/vault/uploads`, and cleaned up from local disk.

## Local checks & deploy

```sh
npm install
npm run check
npm test
npx cf deploy --secrets-file .dev.vars
```
