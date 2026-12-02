"""Generate the Starfish launcher icons, TV banner and in-app mark as Android vector drawables.

Usage: python3 scripts/brand/starfish_logo.py OUT_DIR [--preview]
Writes app_icon.xml, tv_banner.xml and ic_starfish.xml to OUT_DIR. With --preview it also writes matching
SVGs (with gradients) for review in a browser.
Needs fontTools and Ubuntu Sans (Ubuntu Font Licence 1.0) for the banner wordmark outlines.

Design: an organic five-armed starfish with a gentle swirl, lit by an iridescent coral → violet → cyan
gradient (light through water). Its centre is a cut-out play button, so the mark reads as both the
creature and "play". It floats on a deep-ocean tile with a soft glow behind it.
"""
import math, sys
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen

CANVAS = "0B0B0D"
BRAND = "A78BFA"
STOPS = [(0, "FF8A80"), (0.5, BRAND), (1, "5AC8FA")]


def body(cx, cy, R, ratio=0.52, tension=0.62, swirl=9.0, tilt=-6.0):
    """Smooth closed curve through alternating tips and valleys; the valley offset gives the arms a swirl."""
    pts = []
    for k in range(10):
        tip = k % 2 == 0
        a = math.radians(-90 + tilt + k * 36 + (0 if tip else swirl))
        r = R if tip else R * ratio
        pts.append((cx + r * math.cos(a), cy + r * math.sin(a)))
    n = len(pts); d = f"M{pts[0][0]:.2f},{pts[0][1]:.2f}"
    for i in range(n):
        p0, p1, p2, p3 = pts[i - 1], pts[i], pts[(i + 1) % n], pts[(i + 2) % n]
        c1 = (p1[0] + (p2[0] - p0[0]) * tension / 3, p1[1] + (p2[1] - p0[1]) * tension / 3)
        c2 = (p2[0] - (p3[0] - p1[0]) * tension / 3, p2[1] - (p3[1] - p1[1]) * tension / 3)
        d += f"C{c1[0]:.2f},{c1[1]:.2f} {c2[0]:.2f},{c2[1]:.2f} {p2[0]:.2f},{p2[1]:.2f}"
    return d + "Z"


def play(cx, cy, size, corner):
    """Right-pointing triangle with rounded corners, optically centred (nudged right of the centroid)."""
    pts = [(cx - size * 0.42, cy - size * 0.5), (cx + size * 0.58, cy), (cx - size * 0.42, cy + size * 0.5)]
    segs = []
    for i in range(3):
        p0, p1, p2 = pts[i - 1], pts[i], pts[(i + 1) % 3]
        v1 = (p0[0] - p1[0], p0[1] - p1[1]); v2 = (p2[0] - p1[0], p2[1] - p1[1])
        l1, l2 = math.hypot(*v1), math.hypot(*v2)
        u1 = (v1[0] / l1, v1[1] / l1); u2 = (v2[0] / l2, v2[1] / l2)
        theta = math.acos(max(-1, min(1, u1[0] * u2[0] + u1[1] * u2[1])))
        dist = corner / math.tan(theta / 2)
        a = (p1[0] + u1[0] * dist, p1[1] + u1[1] * dist); b = (p1[0] + u2[0] * dist, p1[1] + u2[1] * dist)
        sweep = 1 if u1[0] * u2[1] - u1[1] * u2[0] < 0 else 0
        segs.append((a, b, sweep))
    d = f"M{segs[0][0][0]:.2f},{segs[0][0][1]:.2f}"
    for i, (a, b, sweep) in enumerate(segs):
        if i: d += f"L{a[0]:.2f},{a[1]:.2f}"
        d += f"A{corner:.2f},{corner:.2f} 0 0,{sweep} {b[0]:.2f},{b[1]:.2f}"
    return d + "Z"


def wordmark(text, x, baseline, size, path="/usr/share/fonts/truetype/ubuntu/UbuntuSans[wdth,wght].ttf"):
    font = instancer.instantiateVariableFont(TTFont(path), {"wght": 560, "wdth": 100})
    glyphs = font.getGlyphSet(); cmap = font.getBestCmap(); scale = size / font["head"].unitsPerEm
    out, cursor = "", x
    for ch in text:
        g = cmap[ord(ch)]; pen = SVGPathPen(glyphs)
        glyphs[g].draw(TransformPen(pen, (scale, 0, 0, -scale, cursor, baseline)))
        out += pen.getCommands(); cursor += font["hmtx"][g][0] * scale - size * 0.01
    return out, cursor - x


class Art:
    """Builds the same picture as an Android vector drawable and as an SVG preview."""
    def __init__(self, w, h):
        self.w, self.h, self.xml, self.svg, self.defs, self.n = w, h, [], [], [], 0

    def linear(self, d, x1, y1, x2, y2, stops, even_odd=False):
        items = "".join(f'<item android:offset="{o}" android:color="#FF{c}"/>' for o, c in stops)
        rule = ' android:fillType="evenOdd"' if even_odd else ""
        self.xml.append(f'<path android:pathData="{d}"{rule}><aapt:attr name="android:fillColor"><gradient android:type="linear" '
                        f'android:startX="{x1:.1f}" android:startY="{y1:.1f}" android:endX="{x2:.1f}" android:endY="{y2:.1f}">{items}</gradient></aapt:attr></path>')
        self.n += 1; gid = f"g{self.n}"
        self.defs.append(f'<linearGradient id="{gid}" gradientUnits="userSpaceOnUse" x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}">' +
                         "".join(f'<stop offset="{o}" stop-color="#{c}"/>' for o, c in stops) + "</linearGradient>")
        self.svg.append(f'<path d="{d}" fill="url(#{gid})"{" fill-rule=\"evenodd\"" if even_odd else ""}/>')

    def glow(self, cx, cy, r, color, alpha):
        a = f"{int(alpha * 255):02X}"
        d = f"M{cx - r:.2f},{cy:.2f}a{r:.2f},{r:.2f} 0 1,0 {2 * r:.2f},0a{r:.2f},{r:.2f} 0 1,0 {-2 * r:.2f},0Z"
        self.xml.append(f'<path android:pathData="{d}"><aapt:attr name="android:fillColor"><gradient android:type="radial" '
                        f'android:centerX="{cx:.1f}" android:centerY="{cy:.1f}" android:gradientRadius="{r:.1f}">'
                        f'<item android:offset="0" android:color="#{a}{color}"/><item android:offset="1" android:color="#00{color}"/></gradient></aapt:attr></path>')
        self.n += 1; gid = f"g{self.n}"
        self.defs.append(f'<radialGradient id="{gid}" gradientUnits="userSpaceOnUse" cx="{cx}" cy="{cy}" r="{r}">'
                         f'<stop offset="0" stop-color="#{color}" stop-opacity="{alpha}"/><stop offset="1" stop-color="#{color}" stop-opacity="0"/></radialGradient>')
        self.svg.append(f'<path d="{d}" fill="url(#{gid})"/>')

    def solid(self, d, color):
        self.xml.append(f'<path android:fillColor="#FF{color}" android:pathData="{d}"/>')
        self.svg.append(f'<path d="{d}" fill="#{color}"/>')

    def tile(self):
        self.xml.append(f'<path android:fillColor="#{CANVAS}" android:pathData="M0,0h{self.w}v{self.h}h-{self.w}z"/>')
        self.svg.append(f'<rect width="{self.w}" height="{self.h}" fill="#{CANVAS}"/>')
        self.linear(f"M0,0h{self.w}v{self.h}h-{self.w}z", 0, 0, 0, self.h, [(0, "142042"), (0.55, "0B1024"), (1, CANVAS)])

    def mark(self, cx, cy, R, glow=True):
        if glow: self.glow(cx, cy, R * 1.45, BRAND, 0.32)
        shape = body(cx, cy, R) + play(cx + R * 0.03, cy + R * 0.02, R * 0.44, R * 0.06)
        self.linear(shape, cx - R, cy - R, cx + R, cy + R, STOPS, even_odd=True)

    def write(self, out, name, preview):
        head = (f'<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt" '
                f'android:width="{self.w}dp" android:height="{self.h}dp" android:viewportWidth="{self.w}" android:viewportHeight="{self.h}">')
        open(f"{out}/{name}.xml", "w").write(head + "".join(self.xml) + "</vector>\n")
        if preview:
            open(f"{out}/{name}.svg", "w").write(f'<svg xmlns="http://www.w3.org/2000/svg" width="{self.w * 4}" height="{self.h * 4}" '
                f'viewBox="0 0 {self.w} {self.h}"><defs>{"".join(self.defs)}</defs>{"".join(self.svg)}</svg>\n')


def main(out, preview):
    icon = Art(108, 108); icon.tile(); icon.mark(54, 55, 31); icon.write(out, "app_icon", preview)
    R, size, gap = 40, 40, 18
    _, width = wordmark("starfish", 0, 0, size)
    left = (320 - (2 * R + gap + width)) / 2
    banner = Art(320, 180); banner.tile(); banner.mark(left + R, 90, R)
    words, _ = wordmark("starfish", left + 2 * R + gap, 90 + size * 0.36, size)
    banner.solid(words, "F5F5F7"); banner.write(out, "tv_banner", preview)
    mark = Art(48, 48); mark.mark(24, 24, 22, glow=False); mark.write(out, "ic_starfish", preview)


if __name__ == "__main__":
    main(sys.argv[1], "--preview" in sys.argv)
