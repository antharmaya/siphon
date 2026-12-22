"""Siphon's mark as plain filled shapes, for places that can't mask (Android drawables, SVG icons).

Run: python assets/mark_shapes.py   (needs shapely)

Four streams go round a ring, over an inner bend and out, downhill. The bend passes in front of
the ring with a thin gap, and everything sits inside one circle. The app draws the same geometry
live in android/.../ui/engine/Streams.kt; keep the numbers below equal to the ones there.
"""

from __future__ import annotations

import math
from pathlib import Path

from shapely.affinity import rotate
from shapely.geometry import LineString, Point
from shapely.ops import unary_union

LIME, MINT, SKY, INDIGO, TILE = "#DCF763", "#35DBA6", "#1A9FE8", "#4338E8", "#05070C"
CX = CY = 32.0
OUTER, THICK, TILT, GAP = 28.0, 16.4, -70.0, 1.5
R = OUTER - THICK / 2
Q = R / 2
RES = Path(__file__).parent.parent / "android/app/src/main/res"


def arc(cx: float, cy: float, r: float, a0: float, a1: float, n: int = 90) -> list[tuple[float, float]]:
    return [(cx + r * math.cos(math.radians(a0 + (a1 - a0) * i / n)), cy + r * math.sin(math.radians(a0 + (a1 - a0) * i / n)))
            for i in range(n + 1)]


def streams(count: int = 4, hair: float = 0.0):
    band = THICK / count
    disc = Point(CX, CY).buffer(OUTER, 128)
    mid = LineString(arc(CX + R - Q, CY, Q, 0, -180) + [(CX, 70)])
    corridor = mid.buffer(THICK / 2 + GAP, cap_style="flat", quad_segs=64)
    out = []
    for i in range(count):
        d = THICK / 2 - band * (i + 0.5)
        half = band / 2 - hair / 2 + (0.03 if not hair else 0)
        ring = LineString(arc(CX, CY, R + d, -62, -360, 160)).buffer(half, cap_style="flat", quad_segs=64).difference(corridor)
        bend = LineString(arc(CX, CY, R + d, 6, 0, 6) + arc(CX + R - Q, CY, Q + d, 0, -180)[1:] + [(CX - d, 70)])
        bend = bend.buffer(half, cap_style="flat", quad_segs=64)
        out.append(rotate(unary_union([ring, bend]).intersection(disc), TILT, origin=(CX, CY)).simplify(0.012))
    return out


def path(shape) -> str:
    polys = shape.geoms if hasattr(shape, "geoms") else [shape]
    d = ""
    for p in polys:
        if p.area < 0.05:
            continue
        for ring in (p.exterior, *p.interiors):
            pts = list(ring.coords)[:-1]
            d += "M" + "L".join(f"{x:.2f},{y:.2f}" for x, y in pts) + "Z"
    return d


def vector(shapes, colours, dp: int, scale: float = 1.0) -> str:
    t = 32 * (1 - scale)
    body = "".join(f'        <path android:fillType="evenOdd" android:fillColor="{c}" android:pathData="{path(s)}" />\n'
                   for s, c in zip(shapes, colours))
    return (f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="{dp}dp"\n    android:height="{dp}dp"\n'
            f'    android:viewportWidth="64"\n    android:viewportHeight="64">\n    <group android:scaleX="{scale}" android:scaleY="{scale}" '
            f'android:translateX="{t:.2f}" android:translateY="{t:.2f}">\n{body}    </group>\n</vector>\n')


if __name__ == "__main__":
    d = RES / "drawable"
    (d / "ic_launcher_foreground.xml").write_text(vector(streams(), (LIME, MINT, SKY, INDIGO), 108, 0.70))
    (d / "ic_launcher_monochrome.xml").write_text(vector(streams(3, 1.3), ("#FFFFFF",) * 3, 108, 0.70))
    (d / "ic_notification.xml").write_text(vector(streams(3, 1.5), ("#FFFFFF",) * 3, 24, 1.0))
    (d / "ic_launcher_background.xml").write_text(
        '<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">\n'
        f'    <solid android:color="{TILE}" />\n</shape>\n')
    (d / "ic_splash_blank.xml").write_text(
        '<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">\n'
        '    <solid android:color="@android:color/transparent" />\n    <size android:width="108dp" android:height="108dp" />\n</shape>\n')
    svg = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">' + "".join(
        f'<path fill-rule="evenodd" fill="{c}" d="{path(s)}"/>' for s, c in zip(streams(), (LIME, MINT, SKY, INDIGO))) + "</svg>"
    (Path(__file__).parent / "mark-streams.svg").write_text(svg)
    print({p.name: p.stat().st_size for p in d.glob("ic_*.xml")})
