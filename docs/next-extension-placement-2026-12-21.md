# Next: the in-page button (placement, interaction, motion)

Status: done 2026-12-21 (implemented and verified in headless Chromium; circular icon button with SVG progress ring).

## What happened

On x.com, with the Drafts dialog open over the home feed, a click meant for a draft's text landed on
siphon's "Download" button instead. The button belonged to a video in the feed *behind* the dialog. It
started a job; the button grew into the stacked state (36 px "finding the stream…" art, then 3 %, 4 %)
on top of the dialog's text. Harsha's verdict: the placement, the interaction and the animation are bad
and the motion feels dizzy.

## Causes found in the code

1. **It sits above everything, even modals.** `content.css:1-4`: the holder is `position: absolute` on
   `document.body` with `z-index: 2147483646`. It never checks whether its video is covered by a dialog,
   a menu or another layer, so it floats over the page's own modals and steals their clicks.
   Fix: before showing, `document.elementFromPoint()` at the button's centre (and the video's centre)
   must return the video or something inside its player; if not, hide the button. Also hide when any
   `[role=dialog]`/`[aria-modal=true]` is open and does not contain the video.
2. **It is placed by hand and chases scroll.** `content.js:59-64,68-77`: `place()` recomputes
   `top/left` from `getBoundingClientRect()` on every scroll and resize event. The button trails the
   video by a frame while scrolling: that is the swim/dizzy feeling. Fix: mount the holder *inside* the
   player's own positioned ancestor (`position: absolute; top: 10px; right: 10px`) so it scrolls with
   the video for free, and drop the scroll listeners. Where the player's DOM can't take a child, use
   CSS anchor positioning with the current code as the fallback.
3. **A fixed 150 px offset.** `content.js:76`: `left = r.right - 150` assumes a button width. When
   the label or the stacked state changes width, the button shifts sideways or overhangs the video.
   Anchoring to `right` (point 2) removes this.
4. **The working state grows the button in place.** `content.css:35-36` + `content.js:338`: any
   non-idle state switches to `.siphon-stack` (column, 36 px art, min-width 78 px). The button jumps
   in size under the cursor, mid-click, and covers whatever is near. Fix: keep the idle footprint;
   show progress as a thin ring or bar inside the same box, or in a small toast in a page corner.
5. **The art keeps moving.** The state SVGs (`extension/states/*.svg`) animate continuously. Over a
   playing video that is two motions at once. Keep one short motion on a state change, then hold
   still; the reduced-motion `.still` variant is a good default for the in-page button.
6. **Hover/press motion.** `content.css:21,29`: `translateY(-1px)` on hover plus the opacity fade.
   Small, but on a moving feed it adds to the wobble. Opacity alone is enough.

## Definition of done

- With a dialog open over a feed (X Drafts, a lightbox), no siphon button shows over the dialog and no
  click on the dialog reaches siphon.
- Scrolling a feed quickly: the button stays locked to its video corner, with no trailing frame
  (record a screen capture at 60 fps and step through it).
- Starting a download does not change the button's size.
- Check on x.com, youtube.com and one generic site at 1440 px and on a narrow window.
