# Engine updates: only what yt-dlp's authors signed

Sites change, so the phone fetches a newer yt-dlp by itself, between app releases. It is a program, so before it is
unpacked the phone makes sure who made it.

## How it works

1. `Runner.updateYtDlp` fetches the release's list of checksums and the signature published beside it.
2. `Signed` checks that yt-dlp's signing key signed exactly that list. The key came with the app: fingerprint
   `AC0C BBE6 848D 6A87 3464 AF4E 57CF 6593 3B5A 7581`, from `public.key` in yt-dlp's repository.
3. The file must have the checksum on its line in the list.
4. It must not be older than the one here: an old release is signed too.
5. It has to start on this phone before it takes over, as before.

Anything else stops the update, and the engine that works today stays. On screen that reads "That update didn't
check out, so Siphon keeps the one that works and looks again later." The exact reason goes to the log only
(`adb logcat -s Siphon`), and the next background check tries again.

**When yt-dlp changes its key,** updates stop until an app release carries the new one. Take it from their repository
and compare the fingerprint with what they announce.

## Written from

[RFC 9580](https://www.rfc-editor.org/rfc/rfc9580) (OpenPGP): packets in section 4.2, version 4 signatures in 5.2.
The arithmetic is Android's own (`java.security`). No new dependency.

## Tests

`SignedTest` uses the real lists and signatures of a release and a nightly, then a swapped checksum, another
release's signature, somebody else's key, and thousands of damaged ones.
