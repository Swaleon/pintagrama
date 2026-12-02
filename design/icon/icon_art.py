"""The artwork of the Pintagrama icon: a melody on the staff, a gold slur being drawn over it and the quill that draws it.

Everything is described once as strokes and polygons on the 108x108 canvas of an Android adaptive icon (the central 66x66
is always visible). make_icon.py turns it into SVG, Android vector drawables and previews. Colours are the midnight blue
of the app with warm gold and ivory; the quill is held the way a right-handed writer holds it, nib down on the left.
"""
import math

SIZE = 108.0


class Stroke:
    def __init__(self, pts, width, color):
        self.pts, self.width, self.color = pts, width, color


class Poly:
    def __init__(self, pts, fill, outline=None, outline_width=0.0):
        self.pts, self.fill, self.outline, self.outline_width = pts, fill, outline, outline_width


def disc(cx, cy, r):
    return [(cx + r * math.cos(2 * math.pi * i / 48), cy + r * math.sin(2 * math.pi * i / 48)) for i in range(48)]


# --------------------------------------------------------------------------- geometry
def quad(p0, p1, p2, n=48):
    return [((1 - t) ** 2 * p0[0] + 2 * (1 - t) * t * p1[0] + t * t * p2[0],
             (1 - t) ** 2 * p0[1] + 2 * (1 - t) * t * p1[1] + t * t * p2[1]) for t in (i / n for i in range(n + 1))]


def cubic(p0, p1, p2, p3, n=60):
    out = []
    for i in range(n + 1):
        t = i / n
        a, b, c, d = (1 - t) ** 3, 3 * (1 - t) ** 2 * t, 3 * (1 - t) * t * t, t ** 3
        out.append((a * p0[0] + b * p1[0] + c * p2[0] + d * p3[0], a * p0[1] + b * p1[1] + c * p2[1] + d * p3[1]))
    return out


def normals(pts):
    out = []
    for i, p in enumerate(pts):
        a, b = pts[max(0, i - 1)], pts[min(len(pts) - 1, i + 1)]
        dx, dy = b[0] - a[0], b[1] - a[1]
        n = math.hypot(dx, dy) or 1.0
        out.append(((dx / n, dy / n), (-dy / n, dx / n)))
    return out


def tapered(pts, w0, w1, color):
    """A polyline whose width goes from w0 to w1, drawn as short round-capped segments."""
    return [Stroke([pts[i], pts[i + 1]], w0 + (w1 - w0) * i / max(1, len(pts) - 2), color) for i in range(len(pts) - 1)]


def ellipse(cx, cy, rx, ry, tilt, n=32):
    pts = []
    for i in range(n):
        a = 2 * math.pi * i / n
        x, y = rx * math.cos(a), ry * math.sin(a)
        pts.append((cx + x * math.cos(tilt) - y * math.sin(tilt), cy + x * math.sin(tilt) + y * math.cos(tilt)))
    return pts


# --------------------------------------------------------------------------- the quill
def quill(tip, end, bow, width, vane, vane_edge, barb, shaft, nib, barbs=True, glow=None, highlight=None, ragged=True, controls=None):
    """A feather quill: a bowed shaft from the nib at [tip] to the feather end at [end].

    [bow] bends the shaft sideways, [width] is the widest half-vane. The vane is wider on the outer side of the curve, rises
    quickly and tapers into a long point; barbs slant towards the end of the feather and a slit is cut in its edge.
    """
    mid = ((tip[0] + end[0]) / 2, (tip[1] + end[1]) / 2)
    dx, dy = end[0] - tip[0], end[1] - tip[1]
    length = math.hypot(dx, dy)
    ctrl = (mid[0] - dy / length * bow, mid[1] + dx / length * bow)
    axis = cubic(tip, controls[0], controls[1], end, 80) if controls else quad(tip, ctrl, end, 80)
    nrm = normals(axis)
    n = len(axis)
    left, right, inner = [], [], []
    for i, (p, (t, nv)) in enumerate(zip(axis, nrm)):
        u = i / (n - 1)
        q = max(0.0, (u - 0.14) / 0.86)
        profile = (q ** 0.55) * ((1 - q) ** 0.85) * 2.45 if q > 0 else 0.0
        w = width * profile
        wl, wr = w * 1.0, w * 0.62
        # A tiny ragged bite along the edge makes it read as barbs, not as a smooth leaf.
        wob = 1.0 - 0.05 * (1 + math.sin(i * 1.9)) if ragged and 0.25 < u < 0.92 else 1.0
        left.append((p[0] + nv[0] * wl * wob, p[1] + nv[1] * wl * wob))
        right.append((p[0] - nv[0] * wr * wob, p[1] - nv[1] * wr * wob))
        inner.append((p[0] + nv[0] * wl * 0.45, p[1] + nv[1] * wl * 0.45))
    items = []
    if glow:
        items.append(Poly([(x, y + 1.5) for x, y in left + right[::-1]], glow))
    items.append(Poly(left + right[::-1], vane))
    items.append(Poly(axis + right[::-1], vane_edge))                       # the narrower side is in shade
    if highlight:
        items.append(Poly(axis[8:] + inner[8:][::-1], highlight))           # a soft light band along the shaft
    if barbs:
        for i in range(12, n - 6, 2):
            p = axis[i]
            items.append(Stroke([p, left[min(n - 1, i + 5)]], 0.36, barb))
            items.append(Stroke([p, right[min(n - 1, i + 5)]], 0.36, barb))
    # The slit of a real quill, cut into the edge.
    k = int(n * 0.46)
    items.append(Stroke([left[k], (axis[k + 4][0] + (left[k][0] - axis[k][0]) * 0.22, axis[k + 4][1] + (left[k][1] - axis[k][1]) * 0.22)], 0.9, nib))
    items += tapered(axis[:int(n * 0.985)], 2.0, 0.55, shaft)
    # Nib: a slim dark point.
    a, b = axis[0], axis[10]
    t0, nv0 = nrm[5]
    items.append(Poly([a, (axis[4][0] + nv0[0] * 1.5, axis[4][1] + nv0[1] * 1.5), (b[0] + nv0[0] * 1.7, b[1] + nv0[1] * 1.7),
                       (b[0] - nv0[0] * 1.7, b[1] - nv0[1] * 1.7), (axis[4][0] - nv0[0] * 1.5, axis[4][1] - nv0[1] * 1.5)], nib))
    return items, axis


# --------------------------------------------------------------------------- notes on a staff
class Staff:
    def __init__(self, left, right, bottom, gap):
        self.left, self.right, self.bottom, self.gap = left, right, bottom, gap

    def y(self, pos):             # pos 0 = bottom line, 1 = first space ...
        return self.bottom - pos * self.gap / 2.0

    def lines(self, colors):
        items = []
        for i in range(5):
            y = self.bottom - i * self.gap
            for color, w, dy in colors:
                items.append(Stroke([(self.left, y + dy), (self.right, y + dy)], w, color))
        return items


class Ink:
    """Colours and sizes shared by the notes of one design."""

    def __init__(self, color, hollow, rx=3.7, ry=2.7, tilt=-0.36, stem=15.0, stem_w=1.3):
        self.color, self.hollow, self.rx, self.ry, self.tilt, self.stem, self.stem_w = color, hollow, rx, ry, tilt, stem, stem_w


def head(ink, x, y, hollow=False):
    items = [Poly(ellipse(x, y, ink.rx, ink.ry, ink.tilt), ink.color)]
    if hollow:
        items.append(Poly(ellipse(x, y, ink.rx * 0.58, ink.ry * 0.5, ink.tilt - 0.35), ink.hollow))
    return items


def stem_of(ink, x, y, up, length=None):
    length = length or ink.stem
    sx = x + (ink.rx - ink.stem_w / 2 - 0.2 if up else -ink.rx + ink.stem_w / 2 + 0.2)
    tip = y - length if up else y + length
    return sx, tip, Poly([(sx - ink.stem_w / 2, y), (sx + ink.stem_w / 2, y), (sx + ink.stem_w / 2, tip), (sx - ink.stem_w / 2, tip)], ink.color)


def single(staff, ink, x, pos, kind):
    y = staff.y(pos)
    up = pos < 4
    sx, tip, stem = stem_of(ink, x, y, up)
    items = head(ink, x, y, hollow=(kind == "half"))
    items.append(stem)
    return items


def beamed(staff, ink, notes, beams=2):
    """Notes joined by [beams] beams, stems up; [notes] are (x, pos)."""
    items, stems = [], []
    for x, pos in notes:
        y = staff.y(pos)
        items += head(ink, x, y)
        sx, tip, stem = stem_of(ink, x, y, True, ink.stem + 1.5)
        items.append(stem)
        stems.append((sx, tip))
    (x1, t1), (x2, t2) = stems[0], stems[-1]
    for k in range(beams):
        off = k * 3.7
        items.append(Poly([(x1 - ink.stem_w / 2, t1 + off), (x2 + ink.stem_w / 2, t2 + off),
                           (x2 + ink.stem_w / 2, t2 + off + 2.3), (x1 - ink.stem_w / 2, t1 + off + 2.3)], ink.color))
    return items


def drop_shadow(items, color, dx=0.7, dy=1.1):
    return [Poly([(x + dx, y + dy) for x, y in it.pts], color) for it in items if isinstance(it, Poly)]


# --------------------------------------------------------------------------- the three options
def background_bands(base, bands, glow=None):
    items = [Poly([(-2, -2), (110, -2), (110, 110), (-2, 110)], base)]
    for k, color in enumerate(bands):
        y0 = -30 + k * 28
        items.append(Poly([(-4, y0 + 46), (112, y0 - 6), (112, y0 + 22), (-4, y0 + 74)], color))
    if glow:
        for r, color in glow:
            items.append(Poly(disc(54, 58, r), color))
    return items


BOW_B = 14.0
BOW_C = -12.0


# --------------------------------------------------------------------------- the chosen design
def background_bands(base, bands, glow=None):
    items = [Poly([(-2, -2), (110, -2), (110, 110), (-2, 110)], base)]
    for k, color in enumerate(bands):
        y0 = -30 + k * 28
        items.append(Poly([(-4, y0 + 46), (112, y0 - 6), (112, y0 + 22), (-4, y0 + 74)], color))
    if glow:
        for r, color in glow:
            items.append(Poly(disc(54, 58, r), color))
    return items


BOW_B = 14.0
BOW_C = -12.0



def pose(nib, angle_deg, length):
    """Where a pen held by a right-handed writer ends: leaning back up and to the right of the nib."""
    a = math.radians(angle_deg)
    return (nib[0] + length * math.cos(a), nib[1] - length * math.sin(a))


def base_a(bottom=72.0):
    bg = background_bands("#0B1633", ["#0E1D44", "#102250", "#13295E", "#0E1D44"], [(48, "#14295A"), (36, "#183168"), (24, "#1D3A78")])
    gold, gold_hi, gold_lo = "#E9B949", "#F7DC8A", "#B98A22"
    st = Staff(14, 92, bottom, 6.4)
    fg = st.lines([(gold_lo, 2.0, 0.6), (gold, 1.5, 0.0), (gold_hi, 0.5, -0.4)])
    return bg, fg, st, Ink("#F6F0DF", "#0F2150"), gold_hi


def pen(nib, angle, length, bow, controls=None, width=8.2, end=None):
    return quill(tip=nib, end=end or pose(nib, angle, length), bow=bow, width=width, vane="#F4F0E3", vane_edge="#C5CDE8", barb="#9FAAD0",
                 shaft="#E9B949", nib="#0B1633", glow="#050C1E", highlight="#FFFFFF", controls=controls)[0]


def option_3():
    """A calligraphic gold slur is being drawn over the melody: the nib sits at its end, the plume leans back to the right."""
    bg, fg, st, ink, wet = base_a(bottom=84.0)
    notes = beamed(st, ink, [(24, 2), (33, 4), (42, 5)], beams=2)
    notes += beamed(st, ink, [(55, 3), (64, 5)], beams=1)
    notes += single(st, ink, 76, 4, "half")
    nib = (68.0, 51.0)
    slur = quad((22.0, 55.0), (43, 27), nib, 40)
    q = pen(nib, 60, 46, bow=-8, end=(89.0, 12.0), width=8.4)
    fg += drop_shadow(notes, "#061024") + notes + tapered(slur, 0.3, 1.9, wet) + q
    return bg, fg


def fit(items, k=0.9, cx=54.0, cy=54.0):
    """Shrinks the artwork towards the centre so that nothing, not even a feather tip, falls outside the always-visible area."""
    out = []
    for it in items:
        pts = [(cx + (x - cx) * k, cy + (y - cy) * k) for x, y in it.pts]
        out.append(Stroke(pts, it.width * k, it.color) if isinstance(it, Stroke) else Poly(pts, it.fill, it.outline, it.outline_width))
    return out


def background():
    return option_3()[0]


def foreground():
    return fit(option_3()[1])


def monochrome():
    """The themed (single colour) icon: staff, melody, slur and the feather as one silhouette."""
    mono = "#000000"
    st = Staff(14, 92, 84.0, 6.4)
    items = st.lines([(mono, 1.5, 0.0)])
    ink = Ink(mono, mono)
    notes = beamed(st, ink, [(24, 2), (33, 4), (42, 5)], beams=2)
    notes += beamed(st, ink, [(55, 3), (64, 5)], beams=1)
    notes += single(st, ink, 76, 4, "half")
    nib = (68.0, 51.0)
    slur = tapered(quad((22.0, 55.0), (43, 27), nib, 40), 0.3, 1.9, mono)
    feather, _ = quill(tip=nib, end=(89.0, 12.0), bow=-8, width=8.4, vane=mono, vane_edge=mono, barb=mono, shaft=mono, nib=mono, barbs=False)
    return fit(items + notes + slur + feather)
