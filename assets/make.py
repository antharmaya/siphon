"""Build siphon's logo, lockups, app icons, and UI state marks from one geometry.

Run: python assets/make.py

The mark is a clean geometric siphon conduit — an open circular intake channel of
radius R that curves smoothly along a G1 inner arch (radius R/2) straight into a
centered downward drop arrow.
"""

from __future__ import annotations

import math
import shutil
import subprocess
from pathlib import Path

HERE = Path(__file__).parent
ROOT = HERE.parent
WEB = ROOT / "src/siphon/web"

PAPER, INK, BLUE, BLUE_DARK, FG_DARK, DRENCH = (
    "#f9f7f4",
    "#241c17",
    "#1256b2",
    "#6da5f8",
    "#eeece9",
    "#0c172a",
)
OK, OK_DARK = "#1f6f43", "#81c995"
BAD, BAD_DARK = "#a2362c", "#f08a7e"

WORD_D = (HERE / "wordmark.path").read_text().strip()
WORD_ADVANCE, WORD_XHEIGHT = 2968, 525
WORD_SCALE = 22 / WORD_XHEIGHT  # x-height spans y 24 -> 46


def theme(mode: str = "auto") -> str:
    if mode == "light":
        return f"""
  .conduit {{ stroke: {BLUE}; }}
  .tip {{ stroke: {INK}; }}
  .word {{ fill: {INK}; }}
  .ok {{ stroke: {OK}; }}
  .bad {{ stroke: {BAD}; }}
  .rip {{ stroke: {OK}; }}"""
    if mode == "dark":
        return f"""
  .conduit {{ stroke: {BLUE_DARK}; }}
  .tip {{ stroke: {FG_DARK}; }}
  .word {{ fill: {FG_DARK}; }}
  .ok {{ stroke: {OK_DARK}; }}
  .bad {{ stroke: {BAD_DARK}; }}
  .rip {{ stroke: {OK_DARK}; }}"""
    return theme("light") + f"""
  @media (prefers-color-scheme: dark) {{{theme('dark')}
  }}"""


REDUCED_CSS = """
  @media (prefers-reduced-motion: reduce) { * { animation: none !important; } }"""


def conduit_path(cx: float = 32.0, cy: float = 33.0, r: float = 19.2, start_deg: float = -66.0) -> str:
    a0 = math.radians(start_deg)
    x0 = cx + r * math.cos(a0)
    y0 = cy + r * math.sin(a0)
    return (
        f"M {x0:.2f} {y0:.2f} "
        f"A {r:.2f} {r:.2f} 0 1 0 {cx + r:.2f} {cy:.2f} "
        f"A {r / 2:.2f} {r / 2:.2f} 0 0 0 {cx:.2f} {cy:.2f} "
        f"V {cy + 8.5:.2f}"
    )


def mark_body(stroke: float = 5.6, tip_cls: str = "tip", conduit_cls: str = "conduit") -> str:
    return (
        f'<path class="{conduit_cls}" d="{conduit_path()}" fill="none" stroke-width="{stroke}" '
        f'stroke-linecap="round" stroke-linejoin="round"/>'
        f'<path class="{tip_cls}" d="M 24.5 34.5 L 32 42 L 39.5 34.5" fill="none" stroke-width="{stroke}" '
        f'stroke-linecap="round" stroke-linejoin="round"/>'
    )


def svg(w: float, h: int, body: str, css: str, title: str = "siphon") -> str:
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w:.0f} {h}" '
        f'width="{w * 4:.0f}" height="{h * 4}" role="img" aria-label="{title}">'
        f"<title>{title}</title><style>{css}\n</style>{body}</svg>\n"
    )


def word(x: float) -> str:
    return f'<path class="word" transform="translate({x:.2f} 46) scale({WORD_SCALE:.6f})" d="{WORD_D}"/>'


def states(mode: str = "auto") -> dict[str, str]:
    """Clean, purposeful state icons derived from the same conduit geometry."""
    css_base = theme(mode) + REDUCED_CSS
    conduit = conduit_path()
    resolving_body = (
        f'<path class="conduit track" d="{conduit}" fill="none" stroke-width="5.6" '
        f'stroke-linecap="round" stroke-linejoin="round" opacity="0.28"/>'
        f'<circle class="conduit spin" cx="32" cy="33" r="19.2" fill="none" stroke-width="5.6" '
        f'stroke-linecap="round" stroke-dasharray="36 85"/>'
        f'<path class="tip" d="M 32 25 V 41 M 25.5 35 L 32 41.5 L 38.5 35" fill="none" stroke-width="5.2" '
        f'stroke-linecap="round" stroke-linejoin="round"/>'
    )
    resolving_css = css_base + """
  .spin { transform-origin: 32px 33px; animation: spin 1.15s linear infinite; }
  @keyframes spin { to { transform: rotate(360deg); } }"""

    downloading_body = (
        f'<path class="conduit" d="{conduit}" fill="none" stroke-width="5.6" '
        f'stroke-linecap="round" stroke-linejoin="round"/>'
        f'<path class="tip pour" d="M 24.5 34.5 L 32 42 L 39.5 34.5" fill="none" stroke-width="5.6" '
        f'stroke-linecap="round" stroke-linejoin="round"/>'
    )
    downloading_css = css_base + """
  .pour { animation: pour 1.25s cubic-bezier(.4, 0, .2, 1) infinite; }
  @keyframes pour { 0%, 100% { transform: translateY(-1px); opacity: .88; } 50% { transform: translateY(2px); opacity: 1; } }"""

    done_body = (
        '<circle class="conduit" cx="32" cy="32" r="19.2" fill="none" stroke-width="5.6" opacity="0.32"/>'
        '<circle class="rip" cx="32" cy="32" r="19.2" fill="none" stroke-width="3"/>'
        '<path class="ok check" d="M 22.5 32.5 L 29 39 L 42 25.5" fill="none" stroke-width="5.6" '
        'stroke-linecap="round" stroke-linejoin="round" pathLength="1"/>'
    )
    done_css = css_base + """
  .check { stroke-dasharray: 1; stroke-dashoffset: 0; animation: draw .38s cubic-bezier(.2, 0, 0, 1); }
  .rip { transform-origin: 32px 32px; opacity: 0; animation: rip .75s .1s cubic-bezier(.22, 1, .36, 1) forwards; }
  @keyframes draw { from { stroke-dashoffset: 1; } to { stroke-dashoffset: 0; } }
  @keyframes rip { 0% { opacity: .65; transform: scale(.92); } 100% { opacity: 0; transform: scale(1.22); } }"""

    error_body = (
        '<circle class="bad" cx="32" cy="32" r="19.2" fill="none" stroke-width="5.6" opacity="0.34"/>'
        '<path class="bad" d="M 24.5 24.5 L 39.5 39.5 M 39.5 24.5 L 24.5 39.5" fill="none" stroke-width="5.6" '
        'stroke-linecap="round"/>'
    )
    return {
        "resolving": svg(64, 64, resolving_body, resolving_css, "finding"),
        "downloading": svg(64, 64, downloading_body, downloading_css, "downloading"),
        "done": svg(64, 64, done_body, done_css, "saved"),
        "error": svg(64, 64, error_body, css_base, "failed"),
    }


def icon(stroke: float, scale: float) -> str:
    """App / extension launcher icon with presentation attributes for rasterizers."""
    inner = (
        f'<path d="{conduit_path()}" fill="none" stroke="{BLUE_DARK}" stroke-width="{stroke}" '
        f'stroke-linecap="round" stroke-linejoin="round"/>'
        f'<path d="M 24.5 34.5 L 32 42 L 39.5 34.5" fill="none" stroke="{FG_DARK}" stroke-width="{stroke}" '
        f'stroke-linecap="round" stroke-linejoin="round"/>'
    )
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64" width="512" height="512" '
        f'role="img" aria-label="siphon">'
        f'<rect width="64" height="64" rx="14" fill="{DRENCH}"/>'
        f'<g transform="translate(32 32) scale({scale}) translate(-32 -33)">{inner}</g></svg>\n'
    )


def main() -> None:
    word_x = 74
    lock_w = word_x + WORD_ADVANCE * WORD_SCALE + 6
    static_mark = mark_body()
    out = {
        "mark.svg": svg(64, 64, static_mark, theme("auto")),
        "mark-animated.svg": svg(64, 64, static_mark, theme("auto")),
        "lockup.svg": svg(lock_w, 64, static_mark + word(word_x), theme("auto")),
        "icon.svg": icon(5.6, 0.94),
        "icon-small.svg": icon(6.8, 0.94),
    }
    for mode in ("light", "dark"):
        lock = svg(lock_w, 64, static_mark + word(word_x), theme(mode))
        out[f"lockup-{mode}.svg"] = lock
        out[f"lockup-animated-{mode}.svg"] = lock
    for name, text in out.items():
        (HERE / name).write_text(text)

    (HERE / "states").mkdir(exist_ok=True)
    (WEB / "states").mkdir(parents=True, exist_ok=True)
    auto_states = states("auto")
    for name, text in auto_states.items():
        (HERE / "states" / f"{name}.svg").write_text(text)
        (WEB / "states" / f"{name}.svg").write_text(text)
    (WEB / "mark.svg").write_text(out["mark.svg"])
    (WEB / "lockup.svg").write_text(out["lockup.svg"])

    ext = ROOT / "extension/states"
    ext.mkdir(exist_ok=True)
    ext_states = states("dark")
    ext_states["idle"] = svg(64, 64, static_mark, theme("dark"))
    for name, text in ext_states.items():
        (ext / f"{name}.svg").write_text(text)

    if rsvg := shutil.which("rsvg-convert"):
        targets = {
            ROOT / "extension/icons/16.png": 16,
            ROOT / "extension/icons/48.png": 48,
            ROOT / "extension/icons/128.png": 128,
            ROOT / "store/icon-128.png": 128,
            HERE / "icon-192.png": 192,
            HERE / "icon-512.png": 512,
            WEB / "icon-192.png": 192,
            WEB / "icon-512.png": 512,
        }
        for png, size in targets.items():
            png.parent.mkdir(parents=True, exist_ok=True)
            src = HERE / ("icon-small.svg" if size <= 32 else "icon.svg")
            subprocess.run([rsvg, "-w", str(size), "-h", str(size), str(src), "-o", str(png)], check=True)


if __name__ == "__main__":
    main()
