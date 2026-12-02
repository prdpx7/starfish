"""Generate the Starfish launcher icons, TV banner and in-app mark as Android vector drawables.

Usage: python3 scripts/brand/starfish_logo.py OUT_DIR [--preview]
Writes app_icon.xml, tv_banner.xml and ic_starfish.xml to OUT_DIR. With --preview it also writes
flat-colour SVGs for review (ImageMagick cannot render the gradients).
Needs fontTools and Ubuntu Sans (Ubuntu Font Licence 1.0) for the banner wordmark outlines.

Design: a symmetric, upright five-armed starfish built from straight edges with circular tips and
filleted valleys (geometric, not hand-drawn), lit by a warm champagne → coral gradient, with five
hairline ridges for texture. It sits on a graphite tile with soft top light, like a tvOS icon.
"""
import math, sys
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen

CANVAS = "0B0B0D"
BRAND = "FF8A50"
STOPS = [(0, "FFD9A8"), (0.5, BRAND), (1, "F25C5C")]


def starfish(cx, cy, R, ratio=0.42, tip=0.13, valley=0.16):
    """Star polygon with each corner replaced by a tangent circular arc."""
    pts = []
    for k in range(10):
        a = math.radians(-90 + k * 36)
        r = R if k % 2 == 0 else R * ratio
        pts.append((cx + r * math.cos(a), cy + r * math.sin(a)))
    segs = []
    n = len(pts)
    for i in range(n):
        p0, p1, p2 = pts[i - 1], pts[i], pts[(i + 1) % n]
        v1 = (p0[0] - p1[0], p0[1] - p1[1]); v2 = (p2[0] - p1[0], p2[1] - p1[1])
        l1 = math.hypot(*v1); l2 = math.hypot(*v2)
        u1 = (v1[0] / l1, v1[1] / l1); u2 = (v2[0] / l2, v2[1] / l2)
        theta = math.acos(max(-1, min(1, u1[0] * u2[0] + u1[1] * u2[1])))
        rad = R * (tip if i % 2 == 0 else valley)
        d = rad / math.tan(theta / 2)
        a = (p1[0] + u1[0] * d, p1[1] + u1[1] * d); b = (p1[0] + u2[0] * d, p1[1] + u2[1] * d)
        cross = u1[0] * u2[1] - u1[1] * u2[0]
        # A fillet turns the same way the outline turns at that corner, convex or concave.
        sweep = 1 if cross < 0 else 0
        segs.append((a, b, rad, sweep))
    d = f"M{segs[0][0][0]:.2f},{segs[0][0][1]:.2f}"
    for i, (a, b, rad, sweep) in enumerate(segs):
        if i: d += f"L{a[0]:.2f},{a[1]:.2f}"
        d += f"A{rad:.2f},{rad:.2f} 0 0,{sweep} {b[0]:.2f},{b[1]:.2f}"
    return d + "Z"


def ridges(cx, cy, R, width):
    """Five hairlines from the centre toward each tip, as thin filled quads."""
    d = ""
    for k in range(5):
        a = math.radians(-90 + k * 72)
        ux, uy = math.cos(a), math.sin(a); px, py = -uy, ux
        s, e = R * 0.12, R * 0.68
        w0, w1 = width, width * 0.35
        q = [(cx + ux * s + px * w0, cy + uy * s + py * w0), (cx + ux * e + px * w1, cy + uy * e + py * w1),
             (cx + ux * e - px * w1, cy + uy * e - py * w1), (cx + ux * s - px * w0, cy + uy * s - py * w0)]
        d += "M" + "L".join(f"{x:.2f},{y:.2f}" for x, y in q) + "Z"
    return d


def wordmark(text, x, baseline, size, tracking=0.0,
             path="/usr/share/fonts/truetype/ubuntu/UbuntuSans[wdth,wght].ttf"):
    font = instancer.instantiateVariableFont(TTFont(path), {"wght": 560, "wdth": 100})
    glyphs = font.getGlyphSet(); cmap = font.getBestCmap(); scale = size / font["head"].unitsPerEm
    out, cursor = "", x
    for ch in text:
        g = cmap[ord(ch)]; pen = SVGPathPen(glyphs)
        glyphs[g].draw(TransformPen(pen, (scale, 0, 0, -scale, cursor, baseline)))
        out += pen.getCommands(); cursor += font["hmtx"][g][0] * scale + size * tracking
    return out, cursor - x - size * tracking


def gradient(x1, y1, x2, y2, stops):
    items = "".join(f'<item android:offset="{o}" android:color="#FF{c}"/>' for o, c in stops)
    return (f'<aapt:attr name="android:fillColor"><gradient android:type="linear" android:startX="{x1:.1f}" '
            f'android:startY="{y1:.1f}" android:endX="{x2:.1f}" android:endY="{y2:.1f}">{items}</gradient></aapt:attr>')


def drawable(w, h, layers):
    head = (f'<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt" '
            f'android:width="{w}dp" android:height="{h}dp" android:viewportWidth="{w}" android:viewportHeight="{h}">')
    return head + "".join(layers) + "</vector>\n"


def tile(w, h):
    # Graphite with light from above: a quiet stage, never flat black.
    return [f'<path android:fillColor="#{CANVAS}" android:pathData="M0,0h{w}v{h}h-{w}z"/>',
            f'<path android:pathData="M0,0h{w}v{h}h-{w}z">{gradient(0, 0, 0, h, [(0, "26262C"), (0.6, "141417"), (1, CANVAS)])}</path>']


def mark(cx, cy, R):
    body = starfish(cx, cy, R)
    return [f'<path android:pathData="{body}">{gradient(cx - R * .6, cy - R, cx + R * .6, cy + R, STOPS)}</path>',
            f'<path android:fillColor="#33FFFFFF" android:pathData="{ridges(cx, cy, R, R * 0.022)}"/>'], body


def svg_preview(w, h, body, ridge, words=None, bg=True):
    s = f'<svg xmlns="http://www.w3.org/2000/svg" width="{w*4}" height="{h*4}" viewBox="0 0 {w} {h}">'
    if bg: s += f'<rect width="{w}" height="{h}" fill="#141417"/>'
    s += f'<path d="{body}" fill="#{BRAND}"/><path d="{ridge}" fill="#ffffff" fill-opacity="0.2"/>'
    if words: s += f'<path d="{words}" fill="#F5F5F7"/>'
    return s + "</svg>\n"


def main(out, preview):
    # Launcher icon: mark centred inside the adaptive-icon safe zone.
    layers, body = mark(54, 56, 30)
    open(f"{out}/app_icon.xml", "w").write(drawable(108, 108, tile(108, 108) + layers))
    if preview: open(f"{out}/app_icon.svg", "w").write(svg_preview(108, 108, body, ridges(54, 56, 30, 30 * .022)))
    # TV banner: mark and wordmark as one centred lockup.
    R, size, gap = 38, 40, 16
    words, width = wordmark("starfish", 0, 0, size, tracking=-0.01)
    total = 2 * R + gap + width; left = (320 - total) / 2
    cx = left + R; tx = left + 2 * R + gap
    words, _ = wordmark("starfish", tx, 90 + size * 0.36, size, tracking=-0.01)
    layers, body = mark(cx, 91, R)
    open(f"{out}/tv_banner.xml", "w").write(drawable(320, 180, tile(320, 180) + layers +
        [f'<path android:fillColor="#FFF5F5F7" android:pathData="{words}"/>']))
    if preview: open(f"{out}/tv_banner.svg", "w").write(svg_preview(320, 180, body, ridges(cx, 91, R, R * .022), words))
    # In-app mark: transparent, used beside the text wordmark.
    layers, body = mark(24, 25, 22)
    open(f"{out}/ic_starfish.xml", "w").write(drawable(48, 48, layers))
    if preview: open(f"{out}/ic_starfish.svg", "w").write(svg_preview(48, 48, body, ridges(24, 25, 22, 22 * .022)))


if __name__ == "__main__":
    main(sys.argv[1], "--preview" in sys.argv)
