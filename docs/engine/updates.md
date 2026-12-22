# Engine updates: only what yt-dlp's authors signed

Sites change, so the phone fetches a newer yt-dlp by itself, between app releases. It is a program, so before it is
unpacked the phone makes sure who made it.

## Plan

1. Fetch the release's list of checksums and the signature published beside it.
2. Check that signature against yt-dlp's public signing key, which the app carries.
3. Check the file against its line in that list, and refuse one older than what is here.
4. Anything else stops the update. The engine that works today stays.

Files: new `engine/Signed.kt` and its test; `engine/Runner.kt`, `updateYtDlp` only.
