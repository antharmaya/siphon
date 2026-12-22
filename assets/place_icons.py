"""Siphon's own drawings of the places files can go: nested bands, like the mark, in each place's colours.

Run: uv run --with shapely python assets/place_icons.py
Writes android/app/src/main/res/drawable/place_*.xml and prints nothing. Original drawings, not the owners' logos.
"""
from math import cos, pi, sin
from pathlib import Path

from shapely import affinity
from shapely.geometry import LineString, Point, Polygon, box
from shapely.ops import unary_union

OUT = Path(__file__).resolve().parents[1] / "android/app/src/main/res/drawable"
GAP = 3.4


def round_(s, r):
    return s.buffer(-r).buffer(r, 24) if r else s


def bands(shape, colours, width, hole=False):
    """The shape filled as nested bands, outside in. With hole, what is left inside stays empty."""
    out, at = [], shape
    for i, c in enumerate(colours):
        inner = at.buffer(-width, 24)
        out.append((c, at if i == len(colours) - 1 and not hole else at.difference(inner)))
        at = inner
        if at.is_empty:
            break
    return out


def poly(n, r, turn, x=32, y=32):
    return Polygon([(x + r * cos(turn + 2 * pi * i / n), y + r * sin(turn + 2 * pi * i / n)) for i in range(n)])


def drive():
    tri = poly(3, 32, -pi / 2, 32, 36).buffer(4, 24)
    tri = round_(tri, 4)
    corners = [(32 + 70 * cos(-pi / 2 + 2 * pi * i / 3), 36 + 70 * sin(-pi / 2 + 2 * pi * i / 3)) for i in range(3)]
    out = []
    for i, cs in enumerate((["#FFD84D", "#F2A900"], ["#5B9DFF", "#2563EB"], ["#4ADE80", "#12A150"])):
        part = Polygon([(32, 36), corners[i], corners[(i + 1) % 3]]).buffer(-GAP / 4)
        out += [(c, s.intersection(part)) for c, s in bands(tri, cs, 7.6, hole=True)]
    return out


def photos():
    # Each petal's bands follow its round side and end flat, so the four read as one pinwheel.
    out = []
    for i, cs in enumerate((["#FF9B8A", "#E5483A"], ["#FFD84D", "#F2A900"], ["#4ADE80", "#12A150"], ["#7FB5FF", "#2563EB"])):
        keep = box(32 + GAP / 3, 0, 64, 32 - GAP / 3)
        for c, r in zip(cs, (15.4, 8.4)):
            half = Point(32 + GAP / 3, 16.5).buffer(r, 48).intersection(keep)
            if c == cs[0]:
                half = half.difference(Point(32 + GAP / 3, 16.5).buffer(8.4, 48))
            out.append((c, affinity.rotate(half, 90 * i, origin=(32, 32))))
    return out


def dropbox():
    def rhomb(y):
        return round_(Polygon([(32, y - 17), (60, y), (32, y + 17), (4, y)]), 2.2)

    top = rhomb(21)
    low = rhomb(43).difference(top.buffer(GAP))
    return bands(top, ["#8AB8FF", "#3B82F6", "#1D4ED8"], 5.2) + bands(low, ["#5B9DFF", "#1D4ED8"], 5.4)


def cloud():
    c = unary_union([Point(20, 38).buffer(16, 32), Point(35, 28).buffer(18, 32), Point(48, 40).buffer(14, 32), box(20, 38, 48, 54)])
    return round_(c.buffer(3).buffer(-3), 2)


def onedrive():
    return bands(cloud(), ["#7FD3FF", "#38A9F0", "#1677D2", "#0F4FA8"], 5.6)


def cloudflare():
    # A sun coming up behind a cloud.
    front = affinity.scale(cloud(), .88, .8, origin=(4, 58))
    sun = Point(43, 24).buffer(17, 48).difference(front.buffer(GAP))
    rings = [(c, r.difference(front.buffer(GAP))) for c, r in bands(Point(43, 24).buffer(17, 48), ["#FFE08A", "#FFC24B"], 6)]
    return ([] if sun.is_empty else rings) + bands(front, ["#FFB36B", "#F6821F", "#C9540A"], 5.4)


def s3():
    pail = round_(Polygon([(8, 21), (56, 21), (49, 60), (15, 60)]), 4)
    rim = affinity.scale(Point(32, 12).buffer(1, 48), 27, 7.6)
    return [("#C6F27A", rim)] + bands(pail, ["#9BD94A", "#6CB52D", "#3F8A1E"], 6)


def backblaze():
    drop = unary_union([Point(32, 41).buffer(20, 48), Polygon([(33, 2), (50.5, 31), (13.5, 33)])])
    drop = drop.buffer(4, 24).buffer(-4, 24)
    return bands(drop, ["#FF9B8A", "#F4533F", "#D21F2B", "#96111F"], 5.4)


def box_():
    b = round_(box(5, 5, 59, 59), 13)
    lid = LineString([(0, 24), (64, 24)]).buffer(GAP / 2)
    return [(c, s.difference(lid)) for c, s in bands(b, ["#8CC4FF", "#3E93F7", "#0F63D6"], 7)]


def mega():
    d = Point(32, 32).buffer(29, 48)
    v = LineString([(17, 48), (17, 19), (32, 36), (47, 19), (47, 48)]).buffer(3.6, join_style=1)
    return [(c, s.difference(v)) for c, s in bands(d, ["#FF8A8A", "#EF4444", "#C81E1E", "#8F1414"], 6)]


def nextcloud():
    out = []
    for x, r, cs in ((11.5, 9.5, ["#7FD3FF", "#1E8FE0"]), (52.5, 9.5, ["#7FD3FF", "#1E8FE0"]), (32, 16.5, ["#9BE0FF", "#38A9F0", "#0F6CC0"])):
        ring = Point(x, 32).buffer(r, 48)
        if r < 12:
            ring = ring.difference(Point(32, 32).buffer(16.5 + GAP * .7, 48))
        out += bands(ring, cs, 3.6, hole=True)
    return out


def path(shape):
    out = []
    for g in getattr(shape, "geoms", [shape]):
        if g.geom_type != "Polygon" or g.area < 0.3:
            continue
        g = g.simplify(0.05)
        for ring in [g.exterior, *g.interiors]:
            pts = list(ring.coords)[:-1]
            out.append("M" + "L".join(f"{x:.2f},{y:.2f}" for x, y in pts) + "Z")
    return "".join(out)


def main():
    for name, draw in dict(drive=drive, photos=photos, dropbox=dropbox, onedrive=onedrive, cloudflare=cloudflare, s3=s3,
                           backblaze=backblaze, box=box_, mega=mega, nextcloud=nextcloud).items():
        body = "".join(f'    <path android:fillColor="{c}" android:fillType="evenOdd" android:pathData="{path(s)}" />\n' for c, s in draw() if path(s))
        (OUT / f"place_{name}.xml").write_text(
            '<!-- Generated by assets/place_icons.py -->\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="24dp" android:height="24dp" android:viewportWidth="64" android:viewportHeight="64">\n' + body + "</vector>\n")


if __name__ == "__main__":
    main()
