# Page video: saving what a page builds in memory

Some players never give their video an address: the page fetches pieces and hands them to the browser from
memory (Media Source Extensions). The engine records those on a computer already. This brings it to the phone's
in-app browser, where the person is looking at the page anyway.

## Plan

1. **Listen:** a small script in the page hears each piece the player is given (`SourceBuffer.appendBuffer`), and
   whole files held as a `Blob`. It only passes bytes on while the person has asked to save.
2. **Write:** each track goes to its own file, in the order it came, with a limit on size and on free space.
3. **Put in order:** siphon reads the pieces' own clocks (MP4 fragments, WebM clusters), drops what came twice,
   and knows exactly which seconds are missing. A video with a hole in it is never called whole.
4. **Join:** picture and sound into one file with FFmpeg, nothing encoded again, then the same check every
   download gets.
5. **Say why not:** a copy-protected video is named as one, and nothing of it is kept.

## Rules

- Nothing is decrypted. The moment a page asks for a key, recording stops and what came is deleted.
- What the page says is data. It can't name the address a download is for: the browser's own address is used.

## Files

New: `android/.../engine/page/`, `android/app/src/main/assets/page/listen.js`, tests beside them.
Changed: `WebViewSniffer.kt`, `SnifferSheet.kt`, `CaptureSheet.kt`, `SiphonShell.kt`, `Picks.kt`,
`LocalDownloader.kt`, `Runner.kt`.
