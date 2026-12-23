"""Draws every Siphon logo, icon and state from one set of numbers: the four streams.

Run: uv run --with shapely python assets/make.py   (PNG files also need rsvg-convert)

The mark is four streams that go round a ring, over an inner bend and out, downhill; the bend passes
in front of the ring with a thin gap, all inside one circle. The app draws the same numbers live
(android/.../ui/engine/Streams.kt). The word is Outfit SemiBold (SIL Open Font License), kept as outlines.
"""

from __future__ import annotations

import math
import re
import shutil
import subprocess
from pathlib import Path

from shapely.affinity import rotate
from shapely.geometry import LineString, Point
from shapely.ops import unary_union

HERE = Path(__file__).parent
ROOT = HERE.parent
WEB = ROOT / "src/siphon/web"
RES = ROOT / "android/app/src/main/res/drawable"

LAGOON = ("#DCF763", "#35DBA6", "#1A9FE8", "#4338E8")
CORAL = ("#FFC3B4", "#FF8A70", "#E9543F", "#A32C22")
INK, PAPER, TILE, MINT, WARM = "#0B0F14", "#F1F3F5", "#05070C", "#35DBA6", "#FF8A70"
C, OUTER, THICK, TILT, GAP = 32.0, 28.0, 16.4, -70.0, 1.5
R, Q = OUTER - THICK / 2, (OUTER - THICK / 2) / 2
WORD_W, WORD = (HERE / "wordmark.path").read_text().split("\n", 1)
WORD_W, WORD = float(WORD_W), WORD.strip()


def arc(cx, cy, r, a0, a1, n=90):
    return [(cx + r * math.cos(math.radians(a0 + (a1 - a0) * i / n)), cy + r * math.sin(math.radians(a0 + (a1 - a0) * i / n))) for i in range(n + 1)]


def parts(count=4, hair=0.0):
    """Each stream as (ring, bend), already cut and tilted."""
    band = THICK / count
    disc = Point(C, C).buffer(OUTER, 128)
    corridor = LineString(arc(C + R - Q, C, Q, 0, -180) + [(C, 70)]).buffer(THICK / 2 + GAP, cap_style="flat", quad_segs=64)
    out = []
    for i in range(count):
        d = THICK / 2 - band * (i + 0.5)
        half = band / 2 - hair / 2 + (0.03 if not hair else 0)
        ring = LineString(arc(C, C, R + d, -62, -360, 160)).buffer(half, cap_style="flat", quad_segs=64).difference(corridor)
        bend = LineString(arc(C, C, R + d, 6, 0, 6) + arc(C + R - Q, C, Q + d, 0, -180)[1:] + [(C - d, 70)]).buffer(half, cap_style="flat", quad_segs=64)
        out.append(tuple(rotate(x.intersection(disc), TILT, origin=(C, C)).simplify(0.012) for x in (ring, bend)))
    return out


def streams(count=4, hair=0.0):
    return [unary_union(p) for p in parts(count, hair)]


def path(shape):
    d = ""
    for p in getattr(shape, "geoms", [shape]):
        if p.geom_type != "Polygon" or p.area < 0.05:
            continue
        for ring in (p.exterior, *p.interiors):
            d += "M" + "L".join(f"{x:.2f},{y:.2f}" for x, y in list(ring.coords)[:-1]) + "Z"
    return d


def fills(shapes, colours, extra=""):
    return "".join(f'<path fill-rule="evenodd" fill="{c}" d="{path(s)}"{extra}/>' for s, c in zip(shapes, colours))


def svg(w, h, body, css="", title="Siphon", scale=4):
    style = f"<style>{css}@media (prefers-reduced-motion:reduce){{*{{animation:none!important}}}}</style>" if css else ""
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w:g} {h:g}" width="{w * scale:.0f}" height="{h * scale:.0f}" role="img" aria-label="{title}">'
            f"<title>{title}</title>{style}{body}</svg>\n")


def word(x, base, size, colour):
    return f'<path fill="{colour}" transform="translate({x:g} {base:g}) scale({size / 1000:g})" d="{WORD}"/>'


# ---- the opening, for the top of the README: four lines come in, wind into the mark, and stay

def tilt(x, y):
    a = math.radians(TILT)
    return C + (x - C) * math.cos(a) - (y - C) * math.sin(a), C + (x - C) * math.sin(a) + (y - C) * math.cos(a)


def run_in(i, far):
    """Stream i's whole way in mark units: from [far] outside, onto its ring, round it, and over the bend."""
    d = THICK / 2 - THICK / 4 * (i + 0.5)
    ring = [tilt(*p) for p in arc(C, C, R + d, -62, -360, 160)]
    # The bend begins a little back along the ring, so no seam shows where they meet.
    bend = [tilt(*p) for p in arc(C, C, R + d, 6, 0, 6)[:-1] + arc(C + R - Q, C, Q + d, 0, -180, 80) + [(C - d, C + n * 1.2) for n in range(1, 27)]]
    (x0, y0), (x1, y1) = ring[0], ring[1]
    n = math.hypot(x1 - x0, y1 - y0)
    tx, ty = (x1 - x0) / n, (y1 - y0) / n
    (fx, fy), lead = far, []
    reach = math.hypot(fx - x0, fy - y0) * 0.5
    for k in range(60):  # a smooth way from outside to where the ring begins, meeting it in its own direction
        u = k / 60
        ax, ay = fx + (32 - fx) * 0.35, fy
        bx, by = x0 - tx * reach, y0 - ty * reach
        lead.append(tuple((1 - u) ** 3 * p + 3 * (1 - u) ** 2 * u * q + 3 * (1 - u) * u * u * r + u ** 3 * s for p, q, r, s in ((fx, ax, bx, x0), (fy, ay, by, y0))))
    return lead + ring, bend


def length(pts):
    return sum(math.dist(a, b) for a, b in zip(pts, pts[1:]))


def hero():
    w, h, k = 1280, 460, 4.1
    ox, oy = 640 - 32 * k, 40
    css, under, over = "", "", ""
    corridor = rotate(LineString(arc(C + R - Q, C, Q, 0, -180) + [(C, 70)]).buffer(THICK / 2 + GAP, cap_style="flat", quad_segs=64), TILT, origin=(C, C))
    for i, far in enumerate(((-150, -14), (214, 6), (-150, 62), (214, 78))):
        a, b = run_in(i, far)
        la, lb = length(a), length(b)
        lap = math.radians(6) * (R + THICK / 2 - THICK / 4 * (i + 0.5))
        body = la - length(a[:60]) + lb  # how much of a stream is on show once it is home
        start, dur, steps = 0.15 + i * 0.16, 1.75, 26
        ka = kb = ""
        for s in range(steps + 1):
            u = s / steps
            head = (la + lb - lap) * (1 - (1 - u) ** 2.6)
            ka += f"{u * 100:.1f}%{{stroke-dashoffset:{body - head:.1f}}}"
            kb += f"{u * 100:.1f}%{{stroke-dashoffset:{lb - max(0.0, head - la + lap):.1f}}}"
        css += (f"@keyframes a{i}{{{ka}}}@keyframes b{i}{{{kb}}}"
                f".a{i}{{stroke-dasharray:{body:.1f} 9999;stroke-dashoffset:{body - la - lb:.1f};animation:a{i} {dur}s {start:.2f}s linear both}}"
                f".b{i}{{stroke-dasharray:{lb:.1f} 9999;stroke-dashoffset:0;animation:b{i} {dur}s {start:.2f}s linear both}}")
        line = lambda pts: "M" + "L".join(f"{x:.2f},{y:.2f}" for x, y in pts)  # noqa: E731
        common = f'fill="none" stroke="{LAGOON[i]}" stroke-width="{THICK / 4 + .12:.2f}" stroke-linejoin="round"'
        under += f'<path class="a{i}" {common} d="{line(a)}"/>'
        over += f'<path class="b{i}" {common} d="{line(b)}"/>'
    css += (".t{animation:up .7s 2.05s cubic-bezier(.2,.7,.2,1) both}.u{animation:up .7s 2.2s cubic-bezier(.2,.7,.2,1) both}"
            "@keyframes up{from{opacity:0;transform:translateY(14px)}to{opacity:1;transform:none}}text{font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif}")
    size = 88
    body = (f'<defs><mask id="m" maskUnits="userSpaceOnUse" x="-200" y="-60" width="460" height="200"><rect x="-200" y="-60" width="460" height="200" fill="#fff"/>'
            f'<path fill="#000" d="{path(corridor.intersection(Point(C, C).buffer(OUTER + 0.2, 64)))}"/></mask><clipPath id="c"><circle cx="32" cy="32" r="{OUTER}"/></clipPath>'
            f'<clipPath id="p"><rect width="{w}" height="{h}" rx="36"/></clipPath></defs>'
            f'<g clip-path="url(#p)"><rect width="{w}" height="{h}" fill="#000"/><g transform="translate({ox:g} {oy}) scale({k})"><g mask="url(#m)">{under}</g><g clip-path="url(#c)">{over}</g></g>'
            f'<g class="t">{word(640 - WORD_W * size / 2000, 388, size, PAPER)}</g></g>')
    return svg(w, h, body, css, "Siphon", 1)


# ---- what the browser button and the web page show while something happens

def states():
    p = parts()
    rings, bends = [a for a, _ in p], [b for _, b in p]
    ring_mid = [tilt(*q) for q in arc(C, C, R, -62, -366, 160)]
    bend_mid = [tilt(*q) for q in arc(C + R - Q, C, Q, 8, -180, 80) + [(C, C + 40)]]
    line = lambda pts: "M" + "L".join(f"{x:.2f},{y:.2f}" for x, y in pts)  # noqa: E731
    la, lb = length(ring_mid), length(bend_mid)
    masks = (f'<defs><mask id="r" maskUnits="userSpaceOnUse" x="0" y="0" width="64" height="64"><path class="r" fill="none" stroke="#fff" stroke-width="18" d="{line(ring_mid)}"/></mask>'
             f'<mask id="b" maskUnits="userSpaceOnUse" x="0" y="0" width="64" height="64"><path class="b" fill="none" stroke="#fff" stroke-width="18" d="{line(bend_mid)}"/></mask></defs>')
    dim = f'<g opacity=".26">{fills(streams(), LAGOON)}</g>'
    lit = f'<g mask="url(#r)">{fills(rings, LAGOON)}</g><g mask="url(#b)">{fills(bends, LAGOON)}</g>'

    def flow(seen, secs):
        """A lit stretch, [seen] long, running the whole track again and again."""
        total, a, b = la + lb + seen, "", ""
        for s in range(25):
            head = total * s / 24
            a += f"{s / 24 * 100:.1f}%{{stroke-dashoffset:{seen - head:.1f}}}"
            b += f"{s / 24 * 100:.1f}%{{stroke-dashoffset:{seen - head + la:.1f}}}"
        return (f"@keyframes r{{{a}}}@keyframes b{{{b}}}.r,.b{{stroke-dasharray:{seen:.1f} 9999}}.r{{animation:r {secs}s linear infinite}}.b{{animation:b {secs}s linear infinite}}"
                f"@media (prefers-reduced-motion:reduce){{.r,.b{{stroke-dasharray:none}}}}")

    tick = f'<circle cx="32" cy="32" r="25" fill="{MINT}"/><path d="M21.5 32.8 28.8 40 43 25.6" fill="none" stroke="{INK}" stroke-width="5.4" stroke-linecap="round" stroke-linejoin="round"/>'
    cross = f'<circle cx="32" cy="32" r="25" fill="{WARM}"/><path d="M24.5 24.5l15 15M39.5 24.5l-15 15" fill="none" stroke="{INK}" stroke-width="5.4" stroke-linecap="round"/>'
    pop = "svg>g{transform-origin:32px 32px;animation:pop .36s cubic-bezier(.2,1.3,.4,1)}@keyframes pop{from{transform:scale(.7);opacity:0}}"
    return {
        "idle": svg(64, 64, fills(streams(), LAGOON)),
        "resolving": svg(64, 64, masks + dim + lit, flow(46, 1.5), "Getting the details"),
        "downloading": svg(64, 64, masks + dim + lit, flow((la + lb) * 0.9, 2.4), "Downloading"),
        "done": svg(64, 64, f"<g>{tick}</g>", pop, "Saved"),
        "error": svg(64, 64, f"<g>{cross}</g>", pop, "Couldn't download"),
    }


def icon(scale=0.74):
    return svg(64, 64, f'<rect width="64" height="64" rx="15" fill="{TILE}"/><g transform="translate(32 32) scale({scale}) translate(-32 -32)">{fills(streams(), LAGOON)}</g>', scale=8)


def vector(shapes, colours, dp, scale=1.0):
    t = 32 * (1 - scale)
    body = "".join(f'        <path android:fillType="evenOdd" android:fillColor="{c}" android:pathData="{path(s)}" />\n' for s, c in zip(shapes, colours))
    return (f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="{dp}dp"\n    android:height="{dp}dp"\n'
            f'    android:viewportWidth="64"\n    android:viewportHeight="64">\n    <group android:scaleX="{scale}" android:scaleY="{scale}" '
            f'android:translateX="{t:.2f}" android:translateY="{t:.2f}">\n{body}    </group>\n</vector>\n')


def main():
    mark = svg(64, 64, fills(streams(), LAGOON))
    size, x = 50, 76
    w = x + WORD_W * size / 1000 + 4

    def lockup(colour):
        return svg(w, 64, fills(streams(), LAGOON) + word(x, 49.5, size, colour))

    auto = lockup("currentColor").replace("<title>", "<style>svg{color:" + INK + "}@media (prefers-color-scheme:dark){svg{color:" + PAPER + "}}</style><title>")
    (HERE / "mark.svg").write_text(mark)
    (HERE / "icon.svg").write_text(icon())
    (HERE / "hero.svg").write_text(hero())
    (HERE / "lockup-light.svg").write_text(lockup(INK))
    (HERE / "lockup-dark.svg").write_text(lockup(PAPER))
    (WEB / "mark.svg").write_text(mark)
    (WEB / "lockup.svg").write_text(auto)
    for folder, names in ((WEB / "states", ("resolving", "downloading", "done", "error")), (ROOT / "extension/states", ("idle", "resolving", "downloading", "done", "error"))):
        folder.mkdir(parents=True, exist_ok=True)
        for n in names:
            (folder / f"{n}.svg").write_text(states()[n])

    small_mark = re.sub(r' width="\d+" height="\d+"', ' width="28" height="28"', mark).strip()
    (ROOT / "workers/siphon-hub/src/mark.ts").write_text(
        "// Drawn by assets/make.py.\nexport const MARK =\n\t'" + small_mark + "';\nexport const LOCKUP =\n\t'" + lockup("currentColor").strip() + "';\nexport const ICON =\n\t'" + icon().strip() + "';\n")

    # The page button draws the mark itself: a page's own rules could block an image.
    rows = "".join(f'  ["{colour}", "{d}"],\n' for colour, d in re.findall(r'fill="(#\w+)" d="([^"]+)"', mark))
    (ROOT / "extension/mark.js").write_text("// Drawn by assets/make.py.\nvar SIPHON_MARK = [\n" + rows + "];\n")

    RES.mkdir(parents=True, exist_ok=True)
    (RES / "ic_launcher_foreground.xml").write_text(vector(streams(), LAGOON, 108, 0.70))
    (RES / "ic_launcher_monochrome.xml").write_text(vector(streams(3, 1.3), ("#FFFFFF",) * 3, 108, 0.70))
    (RES / "ic_notification.xml").write_text(vector(streams(3, 1.5), ("#FFFFFF",) * 3, 24))

    if rsvg := shutil.which("rsvg-convert"):
        small = HERE / "icon-small.tmp.svg"
        small.write_text(icon(0.92))  # fills the tile where there are few pixels
        for png, px in {ROOT / "extension/icons/16.png": 16, ROOT / "extension/icons/48.png": 48, ROOT / "extension/icons/128.png": 128, ROOT / "store/icon-128.png": 128,
                        WEB / "icon-192.png": 192, WEB / "icon-512.png": 512}.items():
            subprocess.run([rsvg, "-w", str(px), "-h", str(px), str(small if px <= 48 else HERE / "icon.svg"), "-o", str(png)], check=True)
        small.unlink()


if __name__ == "__main__":
    main()
