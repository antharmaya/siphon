# The living mark

The app's new logo, moved into the bottom bar, where it shows what the app is doing.

## Finished when

- The ribbon mark is drawn from one geometry file and used everywhere in the app: bottom bar, empty
  screen, launcher icon, notification icon.
- The bar at the bottom holds the mark, one main button and the saved files. Its mark and words
  follow the queue: ready, link copied, looking, arriving with the real percentage, needs you,
  didn't work, saved.
- Colors are the Lagoon set on black, with a light theme that stays readable.
- With animations off on the phone, every state still reads: nothing loops, and words carry the state.
- What the bar should say is plain Kotlin with JVM tests.

## Files

| File | Change |
|---|---|
| `ui/components/RibbonGeometry.kt` (new) | The mark's paths, in one place |
| `ui/components/SiphonMark.kt` | The new mark and its states |
| `ui/theme/Motion.kt` (new) | Whether the phone asks for less motion |
| `ui/CopiedLink.kt` (new) | Notices a copied link without reading it |
| `ui/components/DownloadDock.kt` (new) | The bottom bar |
| `model/DockState.kt` (new) and its test | Queue in, bar state out |
| `ui/theme/Theme.kt`, `res/values/themes.xml` | Lagoon colors |
| `ui/screens/QueueScreen.kt` | Uses the bar in place of the + button |
| `res/drawable/ic_*.xml`, `res/mipmap-anydpi-v26/` | Launcher and notification icons |
| `docs/design.md` | "The mark" |

## Not in this change

Sheets and settings (open pull requests 11 and 12 edit those), a library or player screen, fonts,
the web page, the browser extension and the desktop icons.

## How it was checked

The build machine for this branch had no Android SDK. The screen, the bar and the mark were compiled
from these files against Compose for desktop 1.6.2 with small stand-ins for the Android classes, and
drawn at 390 and 360 dp, in the dark and light themes. The mark was laid over a frame of the design
video: 0.5% of pixels differ, all on the edges. The `model/` tests ran the same way.

Still to do on a machine with the SDK: `./gradlew testDebugUnitTest lintDebug assembleDebug`, then a
look on a phone, at the copied-link label, the vibration, and frame times while files arrive.

## For later

- `MainActivity` could pass the copied link straight to the paste sheet. This change sends it as a
  share to the app itself, so `MainActivity` stays as open pull request 12 has it.
- The full launch, where the ribbons fly in from the edges and land in the bar. For now the mark draws
  itself in.
- The box's "uploading" and the wait for Wi-Fi have a look in the design, but no state in the app yet.
