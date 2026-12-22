# Streams: HLS and DASH links, live ones too

A stream link names a list of short pieces instead of a file. Today the phone hands such a link to yt-dlp and
FFmpeg. This is siphon's own reader for links that are a stream themselves, or that its browser found.

## Plan

1. **Read the list:** HLS playlists and DASH manifests, with every quality and the separate sound.
2. **Pick** the quality the person's settings or their tap ask for.
3. **Bring the pieces**, several at a time, each kept when it is whole. A pause or a lost connection carries on with
   the ones still missing.
4. **Live:** from now on, or from the start when the stream still offers it, until it ends or the person says stop.
   What was missed is counted, never hidden.
5. **Join** without encoding again, then the check every download gets.

## Rules

- Nothing is decrypted here. A copy-protected stream is named as one. A list whose pieces are scrambled in any
  other way is left to the engines that handle it today.
- Everything in a list is data: sizes, counts and addresses are checked, and none may lead into a more local
  network than the link itself.

## Files

New: `android/.../engine/stream/` and its tests. Changed: `LocalDownloader.kt`, and the job screen's button for a
stream that is live.
