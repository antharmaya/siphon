# Handoff — 2026-12-21

State of Siphon at the end of the laptop session, for whoever picks it up next (a Claude Duet
session or the laptop). Rules and checks: `AGENTS.md`. Direction: the owner's private notes.

## Not released yet (branch feat/reading): a shelf for things to read

- `LibraryItem.Kind.READ`: pdf, epub, doc(x), odt, rtf, ppt(x), odp, md, txt, html, mhtml, and `text/*` (subtitles, csv and json stay files). `Kind.plain` is READ or FILE: shown by its ending, opened by another app. `kindOf` in `data/LibraryStore.kt` is the one place that decides.
- The Library has a Reading tab between Photos and Files. Things to read are lines, not tiles (`ReadLine` in `LibraryScreen.kt`): name, where from and when, two lines of first words. In All they stand under each day's pictures. A tap opens the phone's own app through Android's chooser (`SiphonRepository.openToRead`).
- Six tabs: `SegBar(flowing = true)` gives each word the room it needs; when that is too wide the bar scrolls, the words keep their size.
- Shared text without a link (or long writing with a link in it) is a note: `data/Notes.kt` saves `Downloads/Siphon/Notes/<first line>.md` through `MediaStoreSaver`, from `GetActivity` (the share sheet) and `MainActivity`. "Kept as a note".
- `data/TextIndex.kt`: words inside kept things, FTS4 in Android's SQLite. `put(uri, title, text)`, `remove(uri)`, `search(query)`, `excerpts(uris)`. Notes go in when saved; md, txt and html files are read in the background when the Library loads (`SiphonRepository.readWords`). Library search matches title, source or words inside. Kept pages and PDF text go in through `put` too.
- `engine/Sizes.kt`: a size over 250 Mbit/s for its length, or over 50 GB with no length, is not shown (captures, found formats, album cards). The cause was an album card read off a page of shared writing: `wall.js` let a lone card grow to the whole page, so any "100 GB" and "12:16" in the text, with a sign-in button's logo as its picture, became one video. Now a card stops growing past 300 letters of text, and one card alone counts only when it names its file (also checked in `Wall.read`); an icon-sized picture is no card's picture.
- Pages of words are pages, not pictures (`PageContents`): a preview picture named only in the page's head tags is not "shown" (a share page's brand card was saved as its picture); pictures in the page's own header, menu or footer, behind a sign-in link, or drawn icon-sized (`data-siphon-box`, written by `PageEye`) are left out; one lone picture that leads elsewhere is a way out, not the page's. Such a page ends as `LinkLook.Empty`, the page-only answer the sheet offers as a page.
- **Keep this page** (`engine/page/`). `KeepPage.keep` renders the page with `PageEye` (`study`: settle, scroll through, back to the top) and runs `assets/page/keep.js` in it: Readability for the article, Turndown and its tables plugin for text, all inside one function so nothing stays on the page. Fewer than 40 words (or 200 letters in scripts without spaces) and the page's visible text is kept instead (`Article.of`). The title rule is `Readable.title`: a title that is only the site's name (og:site_name, the address's main name, or no shared word with a first heading that names something) gives way to the heading.
- Three files. The readable copy, `filesDir/pages/<id>.html`: one file, no scripts (a CSP meta and `Readable.sanitize` behind the script's own cleaning), reader CSS (system fonts, 66ch, line-height 1.6, light and dark through `prefers-color-scheme` or `data-look`), a header with title, host and the day kept; pictures fetched through `NetGuard` with the page's cookies and put inside, 2 MB each and 20 MB a page, larger ones keep their link (`Readable.inline`). The PDF, `Downloads/Siphon/Pages/<title>.pdf`, is the copy printed by an off-screen WebView (`Paper`): `android/print/PrintCalls.kt` answers the print adapter's two calls (their constructors are hidden, hence the package), `PrintRun` keeps their order; if the calls fail it draws the page into `PdfDocument` instead (text then is not selectable). A4, Letter where that is the paper. Text is `Pages/<title>.md`; Picture is PNG cut every 20,000 px (`Tiles`, `PngRows`: row by row, never the whole picture in memory).
- The queue knows it: `Picks.KEEP` / `KEEP_SIGNED` ("keep-page:1", 1 PDF, 2 Text, 3 Picture), run by `LocalDownloader.keepPage`; the job card says "Opening the page", "Keeping it", "Kept" (`JobWords`, `steps`, the notification). The library item carries `Kept.page` (the readable copy) and the source; forgetting the item deletes the copy. Its words go into `TextIndex`.
- Where it is offered: the share sheet and its full screen for a page-only link (`LinkLook.Empty`): "Keep this page", then PDF · Text · Picture, then "Open the page". In the browser, "Keep this page" beside "Take this page" (a round button when the page has media), and "Save a copy as" in its menu; it reads the live page with the person's sign-in and hands that to the job as a draft (`pages/drafts/<id>.json`), so nothing is fetched twice (Picture still renders again).
- `ReaderScreen.kt`: a tap on something to read opens Siphon's reader when it can (`Reader.opens`): kept pages as their copy, md through `Markdown.kt` (our own: headings, lists, tasks, code, quotes, tables, links; no raw HTML), txt as lines, html with scripts off, PDFs with `PdfRenderer` (pages one under the other, two fingers or a second tap bring them closer, up to 4x). Letters in three sizes; each thing opens where it was left (`Reading`, 300 places). "Save a copy as" and Share in sight. EPUB, Word and slides still open in the phone's own app.
- Credits: Readability (Apache-2.0), Turndown and turndown-plugin-gfm (MIT) in `android/NOTICE`. Readability's list of video players kept in an article is left empty.
- Not yet seen on a phone: the print calls on a real WebView, margins (print attributes and CSS both set them), PDF text selection, pictures above 20,000 px, the reader's scroll memory.

## 0.8.7 (2026-12-24): pages that would rather have you in their app

- `DeskPage.kt`: a page as a computer gets it. In the browser's menu, and offered on the page itself when it tries to hand the person to its own app (`leavesForApp`). The site is remembered (`prefs.deskSites`) and opens that way from then on. On such a page `canPlayType` says no to stream lists, as on a computer, so the page brings its own player.
- `Self.kt`: what the browser says it is, the same in the line and in the newer client hints. Before, the hints went on naming a view inside an app.
- Streams are known by what is in them, whatever the address says: `listen.js` tells the address of any answer that starts as an HLS or DASH list, and it counts only if this page was seen asking for it.
- `WebView.fills()`: the view has a said height. Without it Android gave anything "as tall as the screen" no height, on any page.
- The sheet of found things: repeats gone, the longest first, page titles without a file's ending, no HLS or DASH. A player and its stream count as one.
- Not done: the engine that looks at a shared link by itself (`PageEye`) still goes only as a phone, and knows streams only by their ending.
- Client hints could not be read on the laptop's emulator (WebView 113); to be checked on a current phone.

## 0.8.6 (2026-12-24): songs as in a music app

- `Deck.kt`: the player as the phone sees it. It adds next and previous to what the lock screen, headphones and watches can ask for; the viewer or `Playback` does the turning. `Covers` makes every cover a square without black bars and draws Siphon's own bars when a song has none (`Streams.bar`, `Streams.hue`, the same as in the app).
- `LibraryItem.by` and `called`: who made it, from the file's own tags (Android 11 and later) or its download. The card never shows a site's address. The song's screen has previous and next too.
- Android 11 refuses subtitles and playlists in Downloads; they are saved as plain files there (`MediaStoreSaver`). Before, one subtitle file made a whole download fail.
- Seen on an Android 14 emulator: the card, its picture, next from outside the app. The walk now plays two songs that way and checks that a torrent was saved.
- After the 0.8.6 build: `CoverInside` shows a cover that is only inside the song's file in the app too, cut to the same square as on the card. The Library opens on the tab used last, which the walk has to mind.
- An emulator can crash by itself ("device offline"): on the laptop, 0.8.6 with a 4 GB cap, the emulator program ended with a segmentation fault.

## 0.8.5 (2026-12-24): patience, parts of streams, and no invisible pictures

- **"Not so fast" is not "no"** (`engine/Patience.kt`, under every request of the downloader): a site's own waiting time is kept, up to 30 s, with a little room between requests for a minute after. When it wants minutes, `rests(host)` says so: `downloadPagePictures` keeps what came, rests (25 min in all) and goes on by itself. Some places give originals to one address only so fast: two requests a second end in a ten-minute rest there, for anyone.
- **A part of a stream** ("1:20-2:05") is taken by Siphon's own reader (`stream/Cut.kt`): only the pieces it lies in. Before, the phone's FFmpeg was handed a DASH list it can't read. 12 s of a one-hour stream: 2 s on a laptop. It begins at the whole picture before the asked second. `RealStreamsTest.parts` with SIPHON_LIVE=1.
- **A page that is only a fault** (5xx, and it stays there) is not read for pictures, and a picture under 120 bytes is a counting dot. A missing file used to end as "Saved", with 35 bytes.
- The public list: two live links had died and were replaced.
- **The water moves only while something lands**, a lesson from the pattern book.
- Numbers on the Android 17 emulator, one run each: 0.8.0 to 0.8.4, right 21 of 26 both times; middle download 12.5 to 9.4 s, first byte 3.8 to 3.2 s. 0.8.5 on Android 17 (16 KB pages): right 24 of 26, middle download 7.4 s, first byte 1.3 s; the same phone with 0.8.4 had 21 and 13.4 s. The many-pictures link rests ten minutes there, longer than the measuring waits.

## 0.8.4 (2026-12-24): a whole browser underneath

- **What pages may expect** (`ui/app/WebPowers.kt`): a video that fills the screen, files handed to a page, a small window that can answer the page it came from (sign-ins wait for that), pages behind a name and password, protected video plays. Camera, microphone and place are never given. None of it shows until a page needs it.
- **A page's own files.** What exists only in a page's memory (`blob:`, `data:`) is passed over after a tap, piece by piece, with a key, and saved as it is: `PageGift`, `listen.js` (`siphon-give`). `PageGiftTest`, `tests/js/listen.test.mjs`.
- **Nothing is offered on protected pages**: the save bar isn't there.
- **Each visit of the browser is its own** (`Screen.Browser`): a page sent to Siphon while its browser was open used to leave the old page standing.
- The walk tries all of it on `scripts/powers.py`, a small site of our own. In such pages keep code out of `onclick`: `close`, `open` and `URL` mean the document's there.
- Not possible: passkeys for every site, which Google allows known browsers only. The engine is the phone's own Chromium; another one would add far more to the app than it brings.

## 0.8.3 (2026-12-24): choosing without leaving the app you are in

- **The sheet holds the choice.** A song's link shows its places as rows in `GetSheet`, with Video or Just the sound above them (`chooses`, `film`); known by its address to need a choice, it shows no "Download" that would only lead to a question, also when "take at once" is on. Other links with several things (a project, a page) open theirs in the same sheet from "More choices". Android lets a sheet come up only from a tap, so a choice found later is told in a notification, and that tap brings the same sheet (`GetActivity.ACTION_CHOOSE`), not the whole app.
- **A picked place is taken as picked.** With its video when that is wanted (`LocalJobRecord.takeVideo`), without searching again, and the screens name the place it really comes from (`UnifiedJob.source`).
- **Skip sponsors cuts sponsors only.** It also took openings and endings off: a 4:19 song came as 3:58. The other engines never did.
- **A song goes on when its screen is closed**: `Playback.keep`, shown by `NowBar` on Home and in the library, taken up again by its own screen at the same moment (`Playback.take`), the next song after it. `PlaybackTest`.
- **Names people use.** `SiphonFormatters.shownTitle`: a release name shows as "Film (2026)" or "Show S02E05". Only for showing; files keep theirs. `ShownTitleTest`.

## 0.8.2 (2026-12-24): tried by hand on a phone, and put right

- **The picture never moves for the controls**, here and on the hub's page. Controls fade over it; `Subtitles` steps up only when the controls would cover it (`covered`). `ViewerTest.aVideoNeverMovesForTheControls`.
- **A jump in a film that is still being downloaded.** Every place a dragged finger passed stayed urgent, since the window was compared by the wrong number, so the place it stopped at came last: 16 to 18 s at 1.7 MB/s. `WatchLiveTest.aJump` measures it: now about 4 to 5 s to the first second of film. Right after a jump only four pieces are urgent (`FIRST`), then the full 4 MB: 11 s of film are there 17 % sooner. After a drag the player also starts at the nearest whole picture (`SeekParameters.CLOSEST_SYNC`), which spares up to ten seconds of film.
- **One slow person no longer stops a film.** It stood still for up to 50 s with 15 of 16 blocks of a piece there and the last one held by someone slow; the library waits 60 s before asking another. While someone watches it is 3 s (`SLOW_S`): longest wait 8 s instead of 52, no standing still in three runs. A start asked for at 3 % of the download can still take up to about 10 s.
- **Leaving while it plays.** `Playback.kt`: a media session and `PlayService` (media3-session); a sound goes on, headphones and the lock screen control it, `BackToPlay` brings the right screen back. A video goes on in the phone's small window (`floating`), by itself from Android 12, on leaving before that. Closing the viewer ends both.
- **Subtitle files** beside a film, or in the same download, are offered with the ones inside it (`beside`, `tongueOf`); in the library they show under Files only.
- **A box of files.** A finished download with several unlike files opens as its list, the film first (`UnifiedJob.isBox`, `lead`).
- **A film's own picture.** `BrightFrame`: a black or empty frame is passed over for a later one.
- **Found where it is looked for.** The library offers the phone's gallery once (`GalleryOffer`); its switch moved from Look to Files; Library and Browser on Home carry their names.
- Plain words: English said "arrives" in fifteen places; it says "downloads".
- One sound after another, also with the app closed (`goOn` in the viewer).
- Not there yet: subtitle files while a torrent is still downloading.

## 0.8.1 (2026-12-24): a player and gallery, and torrents you can watch while they arrive

- **Torrent files.** `JobScreen` shows a torrent's files right away, also when there is only one (`FileRow`); `InsideScreen` has the Files tab for one file too. Per file: First, In turn, Leave out.
- **Played while it arrives.** `engine/Arriving.kt`: `ArrivingSource` is what the player reads through. Where a part isn't here yet it waits, and `ITorrents.reach` (the one call that is waited for) gives that part a deadline in `TorrentEngine.reach`. Start and end of every film or sound come first (`endsFirst`). When the file is moved to Downloads mid-play, reading goes on from there. `PlayedWhileArrivingTest` does it with two real torrent sessions: a jump to the middle costs about 1.3 MB; without the deadlines, 10 MB. `WatchLiveTest` (SIPHON_LIVE=1) watches the first minute of an open film from real people: with 24 MB urgent at once it stood still for about 8 s, with 4 MB and shorter request queues for 0 s in seven runs. Measure there before changing `AHEAD`, `PACE_MS` or the queue.
- **Names.** A magnet link without a name was called "magnet:" on screen and in the notification. Its real name is told as soon as it is known (`JobProgress.name`), until then "A torrent" (`SiphonFormatters.nameless`). People named in a link (`x.pe`) are asked.
- **The wall.** `model/Mosaic.kt`: every picture and video in its own shape, locked together without gaps or cropping, in order. For each handful it tries every way of cutting them into rows and columns; one band is one lazy grid item. 20,000 pictures take about a second, beside the screen.
- **Play with Siphon, the phone's folders (off until turned on in Settings, Look), subtitles and their size, goes on where it was left, the picture while dragging.** `PlayActivity`, `data/PhoneGallery.kt`, `ui/app/PhoneFolders.kt`, `ui/app/Watching.kt`.

## 2026-12-23: 0.8.0, Siphon in 21 languages

- English and Hindi, Telugu, Tamil, Bengali, Marathi, Urdu, Indonesian, Vietnamese, Thai, Arabic, Persian, Turkish, Spanish, Portuguese, French, German, Russian, Swahili, Japanese, Simplified Chinese. It follows the phone, or Settings, Look, Language (`Words.pick`; Android 13 and newer also list it per app).
- **Every sentence lives in `res/values*/strings.xml`**, whole. In code: `say(R.string.x, ...)`, `sayMany` for how many, `sayThings("files", n)`, `list.row()` for facts side by side. These work without a screen, so engines use them too. Never glue sentences from pieces and never compare a finished sentence: `FailureReason` compares the cause.
- Still English on purpose: the log, folder names on disk, and messages `FailureReason` recognises (they are translated when shown).
- Tone: how people talk on their phones today, with the English words they really use. Not line by line from English.
- Checks: `tests/test_words.py` (nothing missing, values in place, right plural forms) and `LanguagesTest` (16 screens in every language on a 360 dp phone; cut-off words fail it; look at `build/screens/words/`). `SIPHON_TONGUES=te,ar` runs a few. `scripts/phone-walk.sh` switches to Telugu and Arabic on a phone.
- Right to left: arrows, lines, the tab bar and fades mirror; the player's timeline doesn't.
- Sizes, speeds and lengths are written the same on every phone (`Locale.ROOT`), because they are read back. `OtherPhonesTest`; `-Ptongue=fa-IR` runs any test as on such a phone.
- Not done: native readers for each language except Telugu's first lines; hub page, extension and desktop app are English.

## 2026-12-23: measured on phones, and what it found (0.7.9)

- **How to measure.** `scripts/phone_bench.py` puts a list of links on a phone and prints numbers: did the right thing come,
  how long until something showed, where the screen said what wasn't so, did the app stay open. It needs the test app
  (`./gradlew assembleDebug`, sits beside Siphon, has its own page: paste links, start, share). `--against` compares two
  runs. Change one thing at a time, and measure before and after. The code is in `android/app/src/debug`: none of it ships.
- The Phones workflow walks the app, then measures it. There the engines' files are told where their libraries are
  (patchelf), so yt-dlp runs on emulators too.
- **Found by it:** a second tap on Download put the same job in the list twice; no list could be drawn any more and the app
  closed each time it was opened. Now the second tap is nothing, a damaged list heals on opening, and lists are distinct by key.
- Also found and mended: "Downloading, 0%" before anyone had answered; a list of files standing at 100%; pictures taken from
  a site's "not found" page; "nothing to download" for an address that doesn't exist.
- Found, still open: many pictures at once get a 429; a cut of a DASH stream ends in FFmpeg 183 on the emulator.

## 2026-12-23: 0.7.8, what is happening, in words that are true

- **Words.** "Downloading", "Getting the details", "Putting video and sound together", "Saving to Downloads". Never
  "arriving", "bring it here" or "find it": people didn't know what they meant. `JobWords.detail` is the line under a step:
  whom it waits for, how much of how much, how fast, how long yet. The hub's page and the button use the same words.
- **States are said when they are so.** The phone said "downloading" while it still asked the site; now with the first byte.
  "Saving" is a state of its own: moving a large torrent into Downloads takes a while.
- **A robot check is not a sign-in** (`FailureReason.isRobotCheck`). It also meets signed-out browsers, comes and goes, and
  mostly passes on another try. `Doors` asks the usual way, over the phone's own IPv6 address and over IPv4, then once more
  after 8, 20, 40, 60 and 90 s. A person's sign-in is not sent to video sites unless the site asks for it or nothing helped.
  Looked into and left out, as nothing showed that it helps: carrying the browser's visitor cookies, and proof tokens.
- A page Siphon's browser can't reach says so in Siphon's words, with one button.

## 2026-12-23: 0.7.6, videos inside articles, and pages with nothing to take

- A player in a frame of the finished page is found (`embed.frames`, `EmbedFinder.frames`) and asked for with the page as
  its referer. The computer takes only frames an extractor knows, and stops watching the page after about 6 s when there
  is one. The phone opens the page out of sight and keeps what an engine knows by name.
- `LinkLook.Empty`: the page was read whole and holds nothing. The app says so before the tap and offers to open the page.
- A player on another site never hears the page's sign-in (`EmbedFinder.tells`). Before 0.7.6 the phone sent the page's
  cookies along when it tried an embedded player.
- Next: keep the page itself, as a PDF.
- **The app closing by itself with a torrent.** libtorrent's memory-mapped files bring down Android's own file service
  (`providers.media.module`, "Check failed: active_nodes_.find(node)") in the shared folder unfinished files are kept in.
  Android then sends every app with a file open there an interrupt (`vold: Sending Interrupt to pid …`). Seen on the
  Android 15, 16 and 17 images with the old setting, on none with `TorrentEngine.quiet`, which picks the plain way with
  files. Never call `setDefaultDiskIO`, and don't use `TorrentBuilder` inside the app: it maps files too. The old way also
  takes over SIGSEGV and SIGBUS for the process; `TorrentKeepsOffSignalsTest` ends its own process if it comes back.
- **Torrents run in a process of their own** (`TorrentService`, `:torrents`). The app talks to it through `Torrents`; when
  it goes down the app stays and the torrent starts again from what `remember` wrote down. `SiphonApp.onCreate` sets up
  nothing there. `TorrentEngine` must not be used from the app's own process. Exit reasons are read for the app's own
  process only: pages and torrents have theirs.
- Every web view must answer `onRenderProcessGone`: one that doesn't takes the app with it. `DownloadService` calls
  `startForeground` on every start and ends with `stopSelfResult`.
- `WhyClosed` keeps why the app closed, on the phone; `LocalJobRecord.falls` stops a download that took it down twice.
- `scripts/phone-walk.sh FOLDER_WITH_APK OUT` walks the real app on whatever adb sees; the Phones workflow does it on
  Android 11 to 17 (the Android 14 image hangs on GitHub, so 12 stands in). The Python engine can't start on those emulators (they run a phone's code translated), so there it
  tests the app, torrents and the browser, not yt-dlp.

## 2026-12-23: 0.7.5, where downloads go, and choices in step

- **One question, one answer.** `paths.choose_downloads` writes `downloads` in `~/.local/share/siphon/config.json`. The CLI
  (`cli._outdir`), the engine (`queue.default_outdir`), the desktop app (`app/folder.py`) and the native host
  (`siphon_host.py`, which can't import the package and so reads the same entry itself) all use it.
- The extension holds a click in `chrome.storage.session` while `welcome.html` asks, then lets it go on (`askWhere`,
  `release`). A folder that is gone is said; no code path falls back to another one.
- The phone asks on its first open (`WhereSheet`): all together, by kind or by site, inside Downloads/Siphon. A folder
  outside that needs Android's folder picker and changes in the library: not built.
- **In step:** `model/InStep.kt` on the phone, `shared` in the hub's settings, `follow` on the hub's page. The later change
  stays. Not yet in step: the desktop app and `siphon serve`.

## Live now

| Piece | State |
|---|---|
| Hub `siphon.antharmaya.com` | Worker version `96479385` (2026-12-22). D1 migrations 0001–0003 applied, none pending. `RELAY_MODE=container` |
| Cloud relay (Cloudflare Container) | Runs jobs; reports as `container:cloud`. Has Chromium, deno and curl_cffi (deployed 2026-12-22) |
| Laptop relay `siphon-serve.service` | Stopped, still enabled. Retire (disable it, the `siphon-box` tunnel, the `box-relay.antharmaya.com` route) once the cloud relay passes the phone test |
| Android app | 0.4.0 at master `2a343f1` (PRs 4–9 merged), release-signed; APK sent to the owner 2026-12-22 for the phone test |

## Done this session (all on `master`)

- Release builds signed with a dedicated release key, never the debug key; one APK per ABI
  (arm64 58 MB) plus universal.
- Android 14+: downloads run as user-initiated data-transfer jobs (no 6 h `dataSync` cap);
  below 14 the foreground service handles `onTimeout` by re-queueing. `engine/DownloadPump.kt`.
- Android: polls the box every 2 s when its SSE stream can't get through (quick tunnels).
- Hub: one heartbeat row per relay (`relays` table) and `jobs.claimed_by`.
- Cloud relay image: Chromium (`SIPHON_CHROME_FLAGS="--no-sandbox --disable-dev-shm-usage"`), deno,
  curl_cffi. Sniff verified in the image at 1 GB / 0.5 CPU.
- **Embed-player fallback** (engine `resolve/embed.py`, phone `engine/EmbedFinder.kt`): when a known
  site's page refuses, find its official embed player (oEmbed link, og:video, player cards,
  extractor-claimed iframes, oembed.com registry) and retry yt-dlp with the page as Referer.
  Verified on the engine: a video whose page needs a sign-in downloads via the player.

## Verified vs not

| Claim | Evidence |
|---|---|
| Engine embed fallback works on a real site | Laptop download, ffprobe (video+audio), frame looked at |
| Python checks | ruff clean; unit 50, e2e/serve/api 61, validation+relay+queue green |
| Android JVM tests | 30/30 incl. `EmbedFinderTest` (local server, full discovery) |
| Hub tests | 9/9 Vitest, `npm run check` clean |
| **Phone: UIDT long downloads, SSE polling, embed fallback** | **Not yet run on the device.** Build and test over adb |
| **Big video sites from the cloud container** | Many turn servers away; the hub then points, and the person's own device fetches |

## Known bugs, ranked

1. ~~A section clip (`--section`) of an HLS source is written as MP4 bytes with an `.mkv` name.~~
   Fixed by one rule, "the name follows the bytes" (`validate.name_follows_bytes`, phone
   `engine/ContainerNames.kt`): yt-dlp's ffmpeg downloader always writes MP4 for HLS, whatever the
   merged extension. Reproduced and tested with a local two-rendition HLS fixture.
2. ~~`validate.py` is not wired in yet.~~ Wired: the CLI runs `validate.check_outputs()` after every
   download (bytes, then audio-only/compat intent with ffprobe) and moves failures to
   `.siphon-rejected/` (`--no-validate` keeps them); the hub relay re-checks bytes before upload;
   the phone checks every file with `engine/OutputCheck.kt` before saving. `serve` and the relay
   run the CLI, so they inherit the gate.
3. The hub job record keeps `container:<hash>` for jobs claimed before the `cloud` name.
   **Won't fix:** no client reads `claimedBy`, and only a few days of rows have the old value.
   Don't edit live rows for it; if a screen ever shows "ran on", map the label there.
4. ~~Debian Chromium lacks H.264/AAC.~~ **Not a bug:** Debian builds Chromium with
   `proprietary_codecs=true` and `ffmpeg_branding="Chrome"`. The warning came from `siphon doctor`
   guessing by the binary's name; it now asks the browser (`MediaSource.isTypeSupported` for
   avc1/mp4a). Don't bundle Google Chrome: Google's terms bar redistributing it, and its H.264
   notice covers personal use only. To confirm in the container: `siphon doctor` should show
   `/usr/bin/chromium (H.264/AAC)`.

## Base test set (vision §9, first slice)

`scripts/eval_corpus.py` runs real public links from `eval/public-corpus.toml` (21 links over
7 kinds, free-licence or public-domain files and published test streams, short clips only),
checks every saved file by bytes and ffprobe, and reports pass or a named reason per kind.
Run it where sites are reachable (the laptop or the container, not the cloud agent):

    uv run python scripts/eval_corpus.py --report eval/reports/$(date +%F).json

**2026-12-22 on the laptop: 13/21, then 17/21** after plain files (`4b920aa`, phone `51ebfb9`).
Video platforms 3/3, embeds and streaming masters 3/3, audio 3/3, media inside pages 3/3,
documents 4/4, images 1/2. Still failing, ranked:

1. **Live** 0/3: one test stream is dead (404, replace the link); an Akamai test stream gives "no
   media found"; a DASH live stream makes ffmpeg exit 183. Live needs its own look.
2. `Category:Big_Buck_Bunny` passes the 200 MB cap: give the corpus entry a limit (not an engine bug).
3. The Wikimedia file page passed on the second run; the first run's failure was
   labelled `auth_required` although the page is public. Fix the label: "wrote no files" is not
   "needs sign-in".

Social posts, ad-heavy players and file-host links go in a private corpus outside git
(`--corpus ~/siphon-corpus.toml` or `SIPHON_CORPUS`). Grow toward 200 once the 21 stop
teaching anything new. Not in CI: live sites change and would make CI flaky.

## What the owner asked for (product requirements, in force)

1. **The phone app is the core product.** It must be fully capable on its own: no box, hub or
   laptop required. Every resolver step the engine has (direct, yt-dlp, embed fallback, gallery,
   in-app browser sniff) belongs on the phone too. Box, hub and cloud are optional extras.
2. **A world-class one-off downloader, not a pile of site hacks.** A failing site is a sample of a
   delivery pattern. Fix the pattern, test it with fixtures, and measure it with the 200-slot
   corpus (vision §9).
3. **Five ways to run, user's choice, any combination:** phone only · phone + devices on the same
   Wi-Fi · own computer anywhere (Tailscale or Cloudflare Tunnel) · own server/NAS via Docker ·
   Cloudflare only (Worker + R2 + Container). The app must work with any of them, or none.
4. **Pristine onboarding:** one-line installer for the engine; a first-run flow on the phone that
   picks the run mode; pairing by QR or short code.
5. **Docker image = the full engine** for anyone who wants to run everything themselves (resolve,
   download, serve the API, act as a relay), no Cloudflare account needed.
6. **Connectors, ES File Explorer style:** use what people already have (Google Drive, SMB/NAS,
   FTP/SFTP, WebDAV, S3/R2, local folders) as places to save to and browse, from the phone.
7. **A download hub and center:** one place for every job, file and destination across devices.
8. **Logs as good as Claude Code's:** scrollable live engine logs per job (follow-tail, jump to
   latest, step headers, search, secrets redacted), a sticky line count, and an environment block
   for where the job ran (device or relay, versions, network). Engine-level logs and a "doctor" view.
9. **Look and feel:** calm and polished; Phosphor icons. **Before choosing any visual style, icon
   weight or font, show the owner sample sheets to pick from.**
10. **Browser extension:** download everything possible everywhere; the Chrome Web Store build
    alone leaves some hosts out (store policy) and the README says why.
11. **Peer-to-peer:** evaluate iroh (Apache-2.0, has Kotlin/Android and Python bindings) for direct
    phone↔box transfer and pairing without a hub; prototype before adopting.

## Link intake: identify anything, then let the user choose (owner, 2026-12-22)

The owner's direction for the next big piece.
The plain-file failures in the base test are the first slice of it.

1. **Identify any link** with one cheap look (HEAD, then a ranged GET and a byte sniff): a file of
   any type (PDF, zip, APK, ISO, image) · a media file or stream manifest · a page with media
   (extractor, embed player, browser) · a playlist, channel or album (yt-dlp flat extraction:
   entries in about a second, nothing downloaded) · a post or gallery · a plain page
   (saved as a page). `Content-Disposition: attachment` or any non-HTML type means "this is the file".
2. **"What's here" sheet before downloading:** title, source, total size; every item with a
   checkbox, size and quality; select all / none / invert; filter; where to save (folder or
   connector) and a name pattern; start now, queue, or hold.
3. **Smart defaults, user in control:** one obvious file starts at once; playlists, galleries and
   anything ambiguous open the sheet. Settings: "always ask", or remember per kind of link.
4. **The picked items become a group** in the job list: pause, retry or cancel the group or any item.
5. **Same everywhere, phone first:** the phone does it on its own; the box and the hub expose the
   same thing as an inspect call that returns the items, then one job per pick with a group id
   (extend `/api/v1` and `docs/api-v1.md`).

Reuse what exists: held jobs and review-first, the box's inspect (`jobs.py`), PR 8's capture sheet
(select all, qualities), PR 6's base test (add playlist, file and gallery links to measure it).

Engineering notes for it:
- **Root cause of the plain-file failures:** `src/siphon/media.py:65` calls a response a file only
  for `video/*`, `audio/*` or a media extension, and `resolve/direct.py` returns `None` otherwise,
  ignoring `Content-Disposition`. The phone's direct probe does the same. Rule: HTML is a page (go
  on to extractors); anything else, or `Content-Disposition: attachment`, is the file.
- **File name:** `Content-Disposition` `filename*=` is RFC 5987 (percent-decode as UTF-8, `+` stays
  `+`), then `filename=`, then the URL's last segment; then "the name follows the bytes".
- **Resume:** trust it only on a 206 with a `Content-Range` total.
- **Contract:** inspect returns `{id, title, size, items:[{name, size, kind, qualities}]}` and is
  cancellable; create takes `{inspectId, pick:[indexes], options}`; an empty pick means all.
- **Playlist sheet controls:** select all, invert, reverse order, a from–to range, drag to select,
  and a live "N selected · size" count.
- **Fast listing:** for a channel or playlist, a public feed, where there is one, gives the latest 15 at once;
  yt-dlp `--flat-playlist` gives the full list. Show the feed first, fill in the rest.
- **Folders by kind:** Videos, Music, Pictures, Documents, Compressed, Programs, chosen by
  extension, each changeable.
- **Licences:** Siphon is MIT. Adapt code only from MIT or Apache-2.0 projects, keeping their
  notice; read GPL and AGPL projects for ideas only.

## The phone app since 0.5.0 (2026-12-22)

One stack of full screens in `ui/app/` (`SiphonShell.kt` holds the stack), all on black:
Home, Link (what's at this link), Choose (playlist), Job, Group, Connections, Pair, Library, Viewer,
Yours (Make it yours). The old sheets are gone, except the in-app browser, its capture sheet and the
quality review sheet.

- **The mark is the engine.** `ui/engine/Streams.kt` draws every state from one geometry (pure
  Kotlin); `StreamMark` shows it; `JobWords` maps a job to its words, colour and state. States play
  for a real event only: live ones loop while work runs, the rest play once and hold still. The logo
  never spins, has no arrow and is not a letter. `assets/make.py` draws every icon, state and lockup from the
  same numbers, for the web page, hub, extension, desktop app and store. Change a logo there, nowhere else.
- **Pictures are progress.** `Picture(fill = ...)` is grey above a moving surface and full colour
  below, fed by real bytes. `PagePeek` reads a page's own title and picture in under a second.
- **Every link has a face.** `data/Faces.kt` remembers titles and pictures per link, fetches what a
  listing left out, and keeps a copy beside each saved file. A machine's
  job list has neither, so the app fills them in. `Picture` tries its sources in order and runs light
  along the drawn streams while one is on its way.
- **Say where it runs.** A new link always starts on "This phone"; anything else is named on the
  button and the card ("Get it on siphon-hub", "Storing it on siphon-hub").
- **0.6.2: looking and choosing.** `ui/app/Zoom.kt` holds the zoom (size and place change together, tested without a phone);
  photos and videos share it. In the viewer a tap only ever shows or hides the controls; the outer edge turns the page, a double
  tap on a video's side jumps 10 s, pinching small puts it away. Holding a video plays it at 2x, and sliding meanwhile changes
  that. Speed is a wheel (`Speed.kt`), in exact tenths, not a slider: his wish. Settings: every page scrolls whole under the tabs; corners go
  through `rounded()` everywhere (never `RoundedCornerShape` with a number); a choice made for one download no longer changes the
  default; names and the speed limit hold for posts and for yt-dlp's parallel pieces too.
- **0.6.1 and 0.6.2: the browser.** `BrowserScreen` reads the page as it stands after its scripts have run (`PageContents` on the live
  DOM), so script-made galleries give their pictures; `GrabOptions.links` keeps exactly what was shown. `Blocker` keeps whole hosts from
  EasyList and EasyPrivacy, fetched by the phone. Windows open only on a tap and never to an ad; a page can't start other apps.
  `assets/page/listen.js` runs from the first moment in every frame; `engine/page/` (Duet, #16) saves a video that a page builds in
  memory while it plays, see `docs/engine/page-video.md`, and stops at copy protection. The address always comes from the browser,
  never from the page. Not seen on a real phone yet.
  Settings, Engines has the licences in full. Links that need it are read in full while the person decides (`Ahead`).
- **0.6.0: the phone sends, too.** `send/`: `DavCarrier` (Nextcloud, NAS; large files in chunks that survive a lost
  connection), `S3Carrier` (R2, S3, B2, MinIO; signed on the phone, large files in parts), `FolderCarrier` (card, USB). A send is
  a `LocalJobRecord` with `sending` files, run by `Sender` in the same queue as downloads. Passwords are locked with a key in Android's
  key store (`Secrets`). Checked against a real R2 bucket and a real WebDAV server: `SendTest` with `SIPHON_S3`, `SIPHON_DAV`.
  Holding a picture in the library picks it, dragging on picks a run; holding a download on Home shows what it can do.
  `engine/open/` reads posts through open formats (Duet, #15). Requests carry Siphon's own name (`named()`): Wikimedia and
  others refuse a library's default one. App data stays out of cloud backups.
- **0.5.9: a link offers what it holds.** `engine/sites/` has one small reader per place (`Site`): GitHub, GitLab, Codeberg,
  shared cloud folders and archives. `look` says what is there,
  `address` finds the file at the moment it is needed (some addresses last minutes). `LinkLook.Offer` lists several things
  and one is taken. `PageContents` reads any other page: its pictures at their largest, the files it links to, never a card made
  only for previews. `TorrentEngine` (libtorrent, BSD) lists a magnet's files first and stops sharing when they are here; a
  .torrent file becomes the magnet that stands for it. Checked against the real sites with `SIPHON_LIVE=1` (`LiveLinksTest`):
  those for which a public link was at hand.
- **0.5.7: our own engines, no outside Android library for them.** `android/native/build.sh` makes them (python.org's Android Python, FFmpeg as
  LGPL, QuickJS, yt-dlp, a small starter) into `native/out`, which Gradle's `placeEngines` puts in the app; run it once before
  building. `Runner` unpacks, starts, stops and updates them. arm64 only. Nothing in it is GPL since 0.6.3.
  Downloads run side by side (`Choices.atOnce`). `PhoneFit` is the default quality: nothing finer than the screen, nothing the chip
  can't decode (a 4K AV1 film came down for a 1080p phone that couldn't play it). A look tries the site's embed player before it says
  a sign-in is needed, and reads big video sites without their puzzle. Settings (`SettingsScreen`) shows each choice live. Known: joining and
  copying a big file into Downloads still takes a minute or two on Android 10; 11+ moves it.
- **0.7.4:** *a link goes straight to the person's own phone.* Many sites turn a server away and serve a phone at home, so the phone does the fetching.
  - Hub: `dest: "phone"` keeps a job `held`/`phone`; no relay claims it. `POST /jobs/:id/take` (a paired device; the first one gets it) and `/report` (`takeOnPhone`, `reportFromPhone`
    in `relay.ts`). Tried again, it waits for a phone again. The file stays on the phone; the hub learns its name and size.
  - Page: "On my phone" beside the qualities, and on every row or failure our server can't get. In an Android browser the same button opens Siphon's sheet at once
    (`siphon://get?u=…`, through an `intent:` address); nothing starts until it is tapped.
  - Phone: taken at once from the live stream while Siphon is open (`takeSent`), else `SentLinks` looks about every 15 minutes (JobScheduler, no push service). When Android doesn't let
    it start by itself, a notification says a link waits. Not seen on a real phone yet.
  - The cloud image carries the LGPL FFmpeg now; Debian's own is built with GPL parts. The build fails if one with them gets in.
- **0.7.3:** no site is named in Siphon's own words, in the app, the hub, the command line or the documents: a row shows the address it leads to, and results are told by kind of link.
  A table of results by site and the store planning left the repo.
- **0.7.2** (albums and pasted item pages seen working on the owner's phone, 2026-12-23)**:**
  - *Point, don't fetch.* When a link can't give its file (a song of a music service, a video that only plays on its own site) Siphon says why in a line and where the same thing is
    (`FoundElsewhere`, `Elsewhere`, `LocalJobRecord.elsewhere`/`takeFrom`); nothing comes from another place until the person taps it. Rows and buttons show the address they lead to.
    Desktop: `--from ADDRESS|best`, event `elsewhere`. Hub: the relay's `found`; where the server isn't given the file it only links there.
  - *Items of an album, and pasted item pages.* On a phone, 0.7.1 knew the videos of an album but didn't get them. Now an empty player is waited for, may play (muted) out of sight,
    its file is asked for under the browser's name with its cookies, and when one address turns out wrong the next way is tried. The log says what each one answered.
- **0.7.1:**
  - *Albums.* `assets/page/wall.js` (the same file as `src/siphon/resolve/wall.js`) finds the cards of an album page while it stands in the browser: what each leads to, its name,
    size, length, and whether it is a video. `sites/Wall.kt` reads it; `ChooseScreen` shows it. It only counts when the cards say they are files, so blogs and "watch next" don't.
  - *One thing from its own page.* `assets/page/item.js` + `PageEye.find`: what the player plays, else what the download button gives, up to a few pages in. Windows stay shut.
    Tested in real Chrome through the desktop twin (`tests/test_wall.py`); `PageEye.find` itself has not run on a phone yet.
  - *Songs:* the recording its label published comes first (`Songs.isIt`: length, name and artist agree), then open copies. Albums and playlists too, as many songs as the service's
    page shows without an account. m4a is asked for, so nothing is encoded twice. Desktop: `resolve/songs.py`.
  - *The hub's viewer* is the app's own, and `scripts/check-page.mjs` reads the page's script as a program before a deploy.
- **0.7.0:**
  - *Downloads go on when Siphon is closed.* `DownloadPump` owns its loop; `DownloadService` (all phones, sticky) and `DownloadJobService` (Android 14+) are two
    holds on the app, and it stops only when both are gone. If the phone still ends one, or something long is started, Siphon asks once to be let run (`Allow`).
  - *Inside* (`model/Inside.kt`, `ui/app/InsideScreen.kt`): one screen for what goes on in any download: a map, files, people, steering, numbers. Engines fill in what
    they know (`Insides.show`), the rest get a plain map. Worked out only while someone looks.
  - *Torrents* remember people and pieces (`<id>.resume`), what was steered (`<id>.reins`) and the network (`network`); the connection stays 90 s after use.
    Nothing of the library may be named in a field or companion of `TorrentEngine`: it would load as the app starts.
  - *Streams* (HLS, DASH, live) are Siphon's own (`engine/stream/`, #17). Real ones: `RealStreamsTest` with SIPHON_LIVE=1. Don't run live torrent tests and `WalkTest` in one process.
- **0.6.3:**
  - *Our own picture engine.* `engine/PageEye.kt` opens a post in the phone's browser on a display that only exists in memory, waits until real
    pictures have shown, scrolls, and hands the page to `sites/PageContents.kt`, which tells the post's own pictures from the ones around it
    (links that lead away, later `<article>`s, sizes). `sites/Largest.kt` names the larger copies to try, the shown one last. Desktop twin:
    `resolve/pagepost.py`. A site needs at most one line in each. A sign-in page or a robot check is told apart (`PagePeek.isWall`).
  - *Nothing GPL is left,* on the phone or the desktop: no picture engine from elsewhere, no mutagen, and `siphon setup ffmpeg` fetches the LGPL build.
  - *A video is read once, in two or three seconds.* `QUICK` leaves JavaScript out, so yt-dlp picks the player that answers without the puzzle; the
    answer has every quality and is kept (`Ahead.keep`) for the download. Never name a player: which one works changes every few months.
  - *The engine mends itself:* a failure that looks like a changed site fetches a newer yt-dlp (at most every 6 h) and tries once more.
  - *Songs* (`sites/Songs.kt`), *speed as film or wheel*, tracking parts taken off shared links, ways forward instead of dead ends.
  - *The sheet.* `GetActivity` + `ui/app/GetSheet.kt`: a shared or tapped link, selected text, the Quick Settings tile or a hold on the icon raise a
    sheet over the app someone is in. One button (`model/Quick.kt` says what it takes), usable before the look is done; then the picture goes up
    into the status bar. The finished notification opens the file, shares it, or tries again. Settings can skip the sheet.
  - *Versions a site doesn't describe are measured* (`src/siphon/measure.py`, shipped word for word in the app and run inside yt-dlp): the first bytes
    say size, length and codecs, and at the same size the one that clearly holds more wins. VP9 and AV1 with AAC are joined into MP4.
  - *Posts with several slides* come whole, every slide, signed out: `sites/Slides.kt`, `pagepost.slides`. Share links are followed first
    (`engine/Follow.kt`, `resolve/follow.py`).
  - *A video that only plays on its own site* is looked for elsewhere: the same name and the same length, or nothing (`Songs.same`, `resolve/elsewhere.py`).
  - *The hub's page* is new (`workers/siphon-hub/src/ui.ts`, `page.css.ts`, `page.js.ts`): a wall, not a table. Not deployed yet.
- **0.5.6 to 0.6.2 carried another project's picture engine; 0.6.3 replaced it with our own** (see 0.6.3 below).
- **0.5.5: first build checked on a live Android 10 phone (Xiaomi, MIUI 12).** Found there and nowhere else: MIUI's own
  dark mode repaints dark text (opted out in the themes and `MainActivity`); a relative `m` after `z` in a vector path is
  drawn wrong on old Android (`DrawablesTest` guards it). A first look lists 50 entries and the choosing screen brings
  the rest. An embeddable card counts as a video only when its oEmbed says so. The look screen is `Rings` with the
  picture or file type in the middle. Play Protect refused the first by-hand install until it was turned off.
- **0.5.4: the look screen assumes nothing.** `LinkLook` now also knows a `Post` (pictures and videos of one post),
  sound-only pages and live streams; the video choices show only once a video is found. Where a site has no embed
  endpoint any more, `XPostResolver` asks as a signed-out visitor (guest token, the
  request yt-dlp makes). A page where yt-dlp knows of no video offers its document, else the pictures it declares
  (`LocalDownloader.lookAtPage`, format id `page-pictures`). Some declare none to a signed-out phone:
  those are read in the browser out of sight (0.6.3).
  Run `SIPHON_LIVE=1 ./gradlew testDebugUnitTest --tests '*LiveLinksTest'` when a site may have changed.
- **One moving thing at a time** (owner's rule): never put the animated mark on a background that is itself moving.
- **Places' icons are our own drawings** (`assets/place_icons.py` writes `place_*.xml`; `ui/app/Places.kt` picks one).
- Every screen has a sideways layout (`sideways()` in `Parts.kt`) and is drawn with 1.6x text in `ScreenshotTest`.
- **The opening is one path** (`ui/engine/OpeningOverlay.kt`, `Journey`): each stream in from its own edge,
  the big mark, out of the outlet as one, back as one straight down from the top, wound into the
  header's mark. The squeeze is one smooth rate, on the screen and off. Nothing fades or swaps.
- **Never contradict the live state.** Headlines come from `HomeFeed.headline` and `Machine.headline`.
- **Look before shipping.** `ScreenshotTest` draws the real screens to
  `android/app/build/screens/` without a phone; `WalkTest` drives the real app through them.
- Seen on the owner's phone (0.5.1): the opening, Home, choosing, the library. Not yet: the video player,
  pull-down to close, pinch, haptics. The cloud relay ran three jobs from the phone on 2026-12-22.
- Not built: subtitles in the player, picture-in-picture, casting to a TV, Drive from the phone.

## Next, in order

1. **Phone test** (owner's phone, APK from 2026-12-22): share a video whose page needs a sign-in
   on-device → expect `embed` in `tried` and a playable file; a >10 min download with the phone
   locked; two video links to the hub → both jobs `container:cloud`, files in the
   vault. When the hub part passes, retire the laptop relay (disable `siphon-serve.service`, the
   `siphon-box` tunnel and the `box-relay.antharmaya.com` route).
2. **Link intake** (section above). Done: plain files, declared documents and playlists, on the engine
   (`--entries`, `--items`) and the phone. Next: the inspect API for the box and hub, then live.
3. Re-run the base test after each fix; grow the corpus where it stops teaching anything new.
4. Vision phases 2–6 (connectors, Docker self-host compose, auth bridge, organizer, release).

## Gotchas

- `cf` CLI: use its own login; a stray `CLOUDFLARE_API_TOKEN` for another account gives 403 on D1.
- D1 queries: `npx cf d1 query <db-id> --sql "..."`. Pair codes: 10 chars from
  `23456789ABCDEFGHJKMNPQRSTUVWXYZ`, stored as sha256 hex, minted via Access at `/api/pair/code`.
- Gradle on the laptop: cap memory (`systemd-run --user --scope -p MemoryMax=6G`),
  `--max-workers=1`, and build releases with `./gradlew --stop` first and `--no-daemon`: a daemon
  left from the test run got the release build killed twice.
- Hub deploy from the laptop needs a temporary `DOCKER_CONFIG` holding `{"auths":{}}` (plus the
  `cli-plugins` and `buildx` folders linked in): Docker's `desktop` credential store fails there.
