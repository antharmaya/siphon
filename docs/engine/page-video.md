# Page video: saving what a page builds in memory

Some players never give their video an address: the page fetches pieces and hands them to the browser from
memory (Media Source Extensions). There is nothing to download, so siphon writes the pieces down while they
play. The engine does this on a computer (`resolve/capture.py`); this is the phone's in-app browser. It is
siphon's own code.

## How it works

1. **Listen** (`assets/page/listen.js`): hears each piece the player is given (`SourceBuffer.appendBuffer`), and
   whole files held as a `Blob`. Bytes are passed on only while the person has asked to save.
2. **Start over:** a player is handed each piece once, so the page loads again with someone listening. The video
   then plays from its beginning, without sound and eight times as fast.
3. **Write** (`PageRecording`): one file for each track, in the order it came. Stops at 8 GB, or when the phone is
   almost full.
4. **Put in order** (`TrackReader`, `Timeline`): the pieces' own clocks say where each belongs. What came twice is
   used once, a change of quality keeps every second, and missing seconds are counted.
5. **Join** (`PageJoin`): picture and sound into one file with FFmpeg, nothing encoded again. Then the check every
   download gets. A video with seconds missing has "(part)" in its name.

## Rules

- **Nothing is decrypted.** When a page asks for a key, writing stops, what came is deleted, and the person is told
  the video is copy-protected. A file that says it is encrypted is refused too, should the page never ask.
- **What a page says is data.** It can't name a file, an address or a place to save. The address a download is for
  comes from the browser. Sizes inside the bytes are checked against what is there.
- Leaving the browser keeps what has played. Cancel throws it away.

## Written from

Public specifications only. No other downloader's source was read for it.

| Part | Source |
|---|---|
| Listening | [Media Source Extensions](https://www.w3.org/TR/media-source-2/), [Encrypted Media Extensions](https://www.w3.org/TR/encrypted-media-2/) |
| MP4 pieces | ISO/IEC 14496-12, and the [ISO BMFF byte stream format](https://www.w3.org/TR/mse-byte-stream-format-isobmff/) |
| WebM pieces | [RFC 8794](https://www.rfc-editor.org/rfc/rfc8794), [RFC 9559](https://www.rfc-editor.org/rfc/rfc9559), and the [WebM byte stream format](https://www.w3.org/TR/mse-byte-stream-format-webm/) |
| Joining | FFmpeg's documentation |

## Limits

- A player inside a frame from another site isn't heard. Android can put the listener there only through
  `androidx.webkit`, which the app doesn't carry.
- A player that runs in a worker isn't heard.
- The page has to stay open while it plays.

## Not checked yet

The tests play the part of a page with small real tracks and count the pictures in the file that comes out. No
real site, no phone and no real browser has run it. Worth a look on a phone: that the listener is in before a fast
page's player starts, that eight times speed holds, and that a file whose quality changed plays in the gallery.
