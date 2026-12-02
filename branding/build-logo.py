#!/usr/bin/env python3
"""Builds traveler-logo.svg (mark + the word "Traveler" as paths) from the variable
Lexend Deca font. Usage: build-logo.py LexendDeca[wght].ttf   (needs fontTools)."""
import sys
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen

PRIMARY, ACCENT = "#3F3170", "#6550A3"
MARK = (
    f'<rect x="8" y="6" width="48" height="12" rx="1" fill="{PRIMARY}"/>'
    f'<rect x="26" y="18" width="12" height="40" fill="{PRIMARY}"/>'
    f'<rect x="44" y="46" width="12" height="12" rx="1" fill="{ACCENT}"/>'
)

font = instantiateVariableFont(TTFont(sys.argv[1]), {"wght": 600})
gs, cmap, upm = font.getGlyphSet(), font.getBestCmap(), font["head"].unitsPerEm
size, x0 = 44, 80.0
scale = size / upm
cap = font["OS/2"].sCapHeight * scale
base = 32 + cap / 2  # centre the capitals on the mark
x, parts = x0, []
for ch in "Traveler":
    name = cmap[ord(ch)]
    pen = SVGPathPen(gs, ntos=lambda v: f"{v:.1f}".rstrip("0").rstrip("."))
    gs[name].draw(TransformPen(pen, (scale, 0, 0, -scale, x, base)))
    parts.append(pen.getCommands())
    x += gs[name].width * scale
d = " ".join(parts)
width = round(x + 4)
print(f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {width} 64" width="{width*2}" height="128" role="img" aria-label="Traveler">
  <title>Traveler</title>
  <g>{MARK}</g>
  <path fill="{PRIMARY}" d="{d}"/>
</svg>''')
