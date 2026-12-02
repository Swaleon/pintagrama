"""Three icon proposals: a melody on the staff and a stylish quill pen writing over it.

Previews only (design/icon/options/option-*.png); nothing in the app is touched. Run: python options.py
The chosen design is later folded into make_icon.py, which generates the real Android resources.
"""
import math
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from PIL import Image  # noqa: E402

from icon_art import Poly, Stroke, disc  # noqa: E402
from make_icon import render  # noqa: E402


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


def option_a():
    """Classic gold: midnight blue, thin gold staff, an ivory melody and a long ivory quill arching over from the upper right."""
    bg = background_bands("#0B1633", ["#0E1D44", "#102250", "#13295E", "#0E1D44"], [(48, "#14295A"), (36, "#183168"), (24, "#1D3A78")])
    gold, gold_hi, gold_lo = "#E9B949", "#F7DC8A", "#B98A22"
    ink = Ink("#F6F0DF", "#0F2150")
    st = Staff(16, 92, 72, 6.4)
    fg = st.lines([(gold_lo, 2.0, 0.6), (gold, 1.5, 0.0), (gold_hi, 0.5, -0.4)])
    notes = []
    notes += beamed(st, ink, [(27, 2), (37, 4), (47, 5)], beams=2)
    notes += single(st, ink, 59, 3, "quarter")
    notes += beamed(st, ink, [(71, 6), (81, 4)], beams=1)
    nib = (84.0, 52.0)
    q, axis = quill(tip=nib, end=(52, 8), bow=-13, width=7.8, vane="#F4F0E3", vane_edge="#C5CDE8", barb="#9FAAD0",
                    shaft="#E9B949", nib="#0B1633", glow="#050C1E", highlight="#FFFFFF")
    trail = tapered(quad(nib, (92, 59), (98, 53), 20), 1.5, 0.3, gold_hi)
    fg += drop_shadow(notes, "#061024") + notes + trail + q
    return bg, fg


def option_b():
    """Ink and light: teal field, silver staff, gold melody and a broad cream feather writing from the left with a flourish."""
    bg = background_bands("#081C2E", ["#0A2338", "#0C2B45", "#0F3556", "#0A2338"], [(50, "#0E2F4C"), (38, "#123A5C"), (26, "#17466B")])
    silver, silver_hi, gold, gold_hi = "#B9C6D8", "#EAF0F8", "#F2C14E", "#FFE59A"
    ink = Ink(gold, "#0F3556")
    st = Staff(16, 94, 70, 6.4)
    fg = st.lines([("#5E7391", 1.9, 0.5), (silver, 1.3, 0.0), (silver_hi, 0.4, -0.35)])
    notes = []
    notes += beamed(st, ink, [(42, 3), (52, 5)], beams=2)
    notes += single(st, ink, 65, 4, "half")
    notes += beamed(st, ink, [(77, 6), (87, 4)], beams=1)
    nib = (31.0, 55.0)
    q, axis = quill(tip=nib, end=(13, 10), bow=BOW_B, width=9.0, vane="#FFF6E0", vane_edge="#E6CB92", barb="#C9A862",
                    shaft="#8A5A1C", nib="#0A1C2E", glow="#030B14", highlight="#FFFFFF")
    flourish = cubic(nib, (40, 62), (42, 86), (26, 86), 40) + cubic((26, 86), (16, 86), (14, 78), (24, 76), 20)
    fg += drop_shadow(notes, "#04101C") + notes + tapered(flourish, 1.8, 0.4, gold_hi) + q
    return bg, fg


def option_c():
    """Modern flat: indigo, white staff, bold notes, a two-tone golden feather and a trail of ink dots."""
    bg = [Poly([(-2, -2), (110, -2), (110, 110), (-2, 110)], "#1B1F5B")]
    for r, color in [(58, "#222770"), (42, "#2A318E")]:
        bg.append(Poly(disc(54, 56, r), color))
    white, gold, gold_dk = "#F4F6FF", "#F4B63A", "#C98615"
    ink = Ink(white, "#2A318E", rx=4.0, ry=2.9, stem=15.5, stem_w=1.6)
    st = Staff(14, 90, 72, 6.6)
    fg = st.lines([(white, 1.5, 0.0)])
    notes = []
    notes += beamed(st, ink, [(25, 3), (36, 5)], beams=2)
    notes += single(st, ink, 48, 4, "quarter")
    notes += beamed(st, ink, [(59, 6), (69, 3)], beams=1)
    nib = (84.0, 56.0)
    q, axis = quill(tip=nib, end=(70, 6), bow=BOW_C, width=9.0, vane=gold, vane_edge=gold_dk, barb=gold_dk, shaft="#FFFFFF",
                    nib="#1B1F5B", barbs=False, glow="#0E1140", highlight="#FFD27A", ragged=False)
    dots = [Poly(ellipse(88.5 + 1.8 * i, 62 + 3.2 * i, 1.5 - 0.35 * i, 1.5 - 0.35 * i, 0.0), gold) for i in range(3)]
    fg += drop_shadow(notes, "#10144A") + notes + q + dots
    return bg, fg


# --------------------------------------------------------------------------- right-handed poses (second round)
def pose(nib, angle_deg, length):
    """Where a pen held by a right-handed writer ends: leaning back up and to the right of the nib."""
    a = math.radians(angle_deg)
    return (nib[0] + length * math.cos(a), nib[1] - length * math.sin(a))


def base_a():
    bg = background_bands("#0B1633", ["#0E1D44", "#102250", "#13295E", "#0E1D44"], [(48, "#14295A"), (36, "#183168"), (24, "#1D3A78")])
    gold, gold_hi, gold_lo = "#E9B949", "#F7DC8A", "#B98A22"
    st = Staff(14, 92, 72, 6.4)
    fg = st.lines([(gold_lo, 2.0, 0.6), (gold, 1.5, 0.0), (gold_hi, 0.5, -0.4)])
    return bg, fg, st, Ink("#F6F0DF", "#0F2150"), gold_hi


def pen(nib, angle, length, bow, controls=None, width=8.2):
    return quill(tip=nib, end=pose(nib, angle, length), bow=bow, width=width, vane="#F4F0E3", vane_edge="#C5CDE8", barb="#9FAAD0",
                 shaft="#E9B949", nib="#0B1633", glow="#050C1E", highlight="#FFFFFF", controls=controls)[0]


def option_1():
    """The nib touches the head of the note being written (in wet gold ink); the pen leans back to the right."""
    bg, fg, st, ink, wet = base_a()
    notes = beamed(st, ink, [(24, 2), (33, 4), (42, 5)], beams=2) + single(st, ink, 53, 3, "quarter")
    last = Ink(wet, "#0F2150")
    y = st.y(4)
    fresh = head(last, 66, y)
    nib = (62.0, y - 1.5)
    trail = tapered(quad((47, 52), (55, 46), nib), 0.3, 1.4, wet)
    q = pen(nib, 64, 56, bow=-9)
    fg += drop_shadow(notes + fresh, "#061024") + notes + fresh + q
    return bg, fg


def option_2():
    """The pen draws the stem of the last note upwards: the stem is a line of gold ink that ends exactly at the nib."""
    bg, fg, st, ink, wet = base_a()
    notes = beamed(st, ink, [(22, 3), (31, 5)], beams=2) + single(st, ink, 43, 4, "quarter")
    notes += beamed(st, ink, [(55, 2), (64, 4)], beams=1)
    last = Ink(wet, "#0F2150")
    hx, hy = 76, st.y(3)
    sx = hx + last.rx - last.stem_w / 2 - 0.2
    tipy = hy - 10.5
    fresh = head(last, hx, hy) + [Poly([(sx - 0.7, hy), (sx + 0.7, hy), (sx + 0.7, tipy), (sx - 0.7, tipy)], wet)]
    nib = (sx, tipy - 0.5)
    q = pen(nib, 58, 58, bow=-10, controls=((nib[0] + 5, nib[1] - 18), (nib[0] + 9, nib[1] - 40)))
    fg += drop_shadow(notes + fresh, "#061024") + notes + fresh + q
    return bg, fg


def option_3():
    """A calligraphic gold slur is being drawn over the melody: the nib sits at its end, the plume sweeps back to the right."""
    bg, fg, st, ink, wet = base_a()
    notes = beamed(st, ink, [(24, 2), (33, 4), (42, 5)], beams=2)
    notes += beamed(st, ink, [(55, 3), (64, 5)], beams=1)
    notes += single(st, ink, 76, 4, "half")
    start = (22.0, 40.0)
    nib = (80.0, 38.0)
    slur = quad(start, (52, 14), nib, 40)
    q = pen(nib, 50, 50, bow=-12, controls=((nib[0] + 8, nib[1] - 14), (nib[0] + 6, nib[1] - 30)), width=7.6)
    fg += drop_shadow(notes, "#061024") + notes + tapered(slur, 0.3, 1.9, wet) + q
    return bg, fg


# --------------------------------------------------------------------------- output
def fit(items, k=0.88, cx=54.0, cy=54.0):
    """Shrinks the artwork towards the centre so that nothing, not even a feather tip, falls outside the always-visible area."""
    out = []
    for it in items:
        pts = [(cx + (x - cx) * k, cy + (y - cy) * k) for x, y in it.pts]
        out.append(Stroke(pts, it.width * k, it.color) if isinstance(it, Stroke) else Poly(pts, it.fill, it.outline, it.outline_width))
    return out


def sheet(name, bg, fg, folder):
    fg = fit(fg)
    render([bg, fg], 512, "squircle").save(os.path.join(folder, f"option-{name}.png"))
    cell = Image.new("RGBA", (640, 300), (236, 239, 246, 255))
    big = render([bg, fg], 256, "squircle")
    cell.paste(big, (20, 20), big)
    x = 300
    for px, mask in [(120, "circle"), (72, "circle"), (48, "squircle")]:
        im = render([bg, fg], px, mask)
        cell.paste(im, (x, 20 + (120 - px) // 2), im)
        x += px + 18
    cell.convert("RGB").save(os.path.join(folder, f"option-{name}-sizes.png"))


def main():
    folder = os.path.join(os.path.dirname(os.path.abspath(__file__)), "options")
    os.makedirs(folder, exist_ok=True)
    for name, fn in (("1", option_1), ("2", option_2), ("3", option_3)):
        bg, fg = fn()
        sheet(name, bg, fg, folder)
    print("ok")


if __name__ == "__main__":
    main()
