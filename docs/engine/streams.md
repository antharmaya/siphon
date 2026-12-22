# Streams: HLS and DASH links, live ones too

A stream link names a list of short pieces instead of a file. The phone reads such a link itself, brings the
pieces and puts them together. It is siphon's own code; a list it doesn't handle still goes to yt-dlp.

## How it works

1. **Read the list** (`Hls`, `Dash`): HLS playlists and DASH manifests, with every quality and the separate sound.
2. **Pick** (`Want`): the quality the person's settings or their tap ask for. What the phone plays comes before what
   is sharp, and anything comes before nothing.
3. **Bring the pieces** (`StreamFetch`): several at a time, each kept once it is whole, with a line about it beside
   it. A pause or a lost connection carries on with the ones still missing.
4. **Live:** from the third newest piece on, or from the start when the list says it keeps everything. It goes on
   until the stream ends, stands still for a minute, or the person taps "Stop and save". What passed while the
   phone was away is counted. A stream that is gone by then still becomes a file of what was saved.
5. **Join** (`StreamJoin`): MP4 and WebM pieces go by their own clocks, through the page video joiner. Transport
   streams and plain sound are laid end to end. FFmpeg makes one file of it, nothing encoded again, and the check
   every download gets follows.

A stream can start a new clock on the way, as around an advert. Each new clock is moved to where the last one ended.

## Rules

- **Nothing is decrypted.** A copy-protected stream is named as one, before a piece is asked for. A list whose pieces
  are scrambled in any other way is left to yt-dlp.
- **A list is data.** Sizes, counts and addresses are checked, and none may lead into a more local network than the
  link itself. A manifest that brings its own document type is refused.
- A sign-in goes only to the site it belongs to, wherever a list points.
- A stream with an end is saved whole or fails. Pieces its own list marks as missing put "(part)" in the name.

## Written from

Public specifications only. No other downloader's source was read for it.

| Part | Source |
|---|---|
| HLS | [RFC 8216](https://www.rfc-editor.org/rfc/rfc8216) and the [draft of its second edition](https://datatracker.ietf.org/doc/draft-pantos-hls-rfc8216bis/) |
| DASH | ISO/IEC 23009-1, and the DASH Industry Forum's [public guidelines](https://dashif.org/guidelines/) |
| Clocks in transport streams | ISO/IEC 13818-1 |
| Joining | FFmpeg's documentation |

## Left to yt-dlp

A part of a stream, subtitles, the "Everything" quality, a format picked by its yt-dlp name, scrambled pieces, lists
that skip pieces (`EXT-X-SKIP`), and manifests that are themselves in pieces (`xlink`).

## Tests

`StreamTest` runs a small server with real pieces: whole streams, live ones that move on, end, lose pieces or vanish,
pauses, adverts, protected lists and 600 damaged ones. Each file that comes out is opened by FFmpeg and its pictures
are counted. The tests that count pictures need `ffmpeg` and `ffprobe` on the computer, and are skipped without them.
