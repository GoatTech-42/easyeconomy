#!/usr/bin/env python3
"""Assets for the floating Java menu: Inter (OFL) subset, its advance widths,
and nine-slice rounded panels (one small texture per colour, one flat model per size)."""
import io, json, shutil, sys
from pathlib import Path
from PIL import Image, ImageDraw
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer
from fontTools import subset

ROOT = Path(__file__).resolve().parents[2] / 'src/main/resources'
PACK = ROOT / 'resourcepacks/gui'
NS = PACK / 'assets/easyeconomy'
src, ofl = sys.argv[1], sys.argv[2]
files = []

def write(rel, data):
    p = PACK / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_bytes(data.encode() if isinstance(data, str) else data)
    files.append(rel)

for old in ('items/world', 'models/item/world', 'textures/item/world'):
    shutil.rmtree(NS / old, ignore_errors=True)

for weight, suffix in [(500, ''), (700, '-bold')]:
    font = instancer.instantiateVariableFont(TTFont(src), {'wght': weight, 'opsz': 14})
    opts = subset.Options(); opts.layout_features = []; opts.hinting = False
    sub = subset.Subsetter(opts)
    sub.populate(unicodes=list(range(32, 127)) + list(range(160, 384)) + [0x2013, 0x2018, 0x2019, 0x201c, 0x201d, 0x2022, 0x2026, 0x2039, 0x203a, 0x2212])
    sub.subset(font)
    font.recalcTimestamp = False
    buf = io.BytesIO(); font.save(buf)
    write(f'assets/easyeconomy/font/inter{suffix}.ttf', buf.getvalue())
    write(f'assets/easyeconomy/font/world{suffix}.json', json.dumps({'providers': [
        {'type': 'ttf', 'file': f'easyeconomy:inter{suffix}.ttf', 'size': 10.0, 'oversample': 4.0},
        {'type': 'reference', 'id': 'minecraft:default'}]}))
    upm = font['head'].unitsPerEm
    widths = ''.join(f"{cp} {round(font['hmtx'][g][0] * 1000 / upm)}\n" for cp, g in sorted(font.getBestCmap().items()))
    (ROOT / f'easyeconomy-world-widths{suffix}.txt').write_text(widths)
write('assets/easyeconomy/font/inter-license.txt', Path(ofl).read_bytes())

COLORS = {'backplate': (17, 17, 19), 'tile': (28, 28, 31), 'selected': (48, 48, 53),
          'button': (35, 35, 38), 'primary': (244, 244, 246), 'detail': (28, 28, 31), 'bar': (62, 62, 68)}
for name, rgb in COLORS.items():
    big = Image.new('L', (256, 256), 0)
    ImageDraw.Draw(big).rounded_rectangle((0, 0, 255, 255), radius=64, fill=255)
    a = big.resize((64, 64), Image.LANCZOS)
    im = Image.new('RGBA', (64, 64), rgb + (0,)); im.putalpha(a)
    if name == 'selected':  # the chosen card keeps the mockup's light outline
        ring = Image.new('L', (256, 256), 0)
        ImageDraw.Draw(ring).rounded_rectangle((0, 0, 255, 255), radius=64, outline=255, width=10)
        im.paste((244, 244, 246, 255), (0, 0), ring.resize((64, 64), Image.LANCZOS))
    b = io.BytesIO(); im.save(b, 'PNG')
    write(f'assets/easyeconomy/textures/item/world/{name}.png', b.getvalue())

BUTTONS = """55x42 91x42 104x42 77x42 138x42 95x42 185x43 248x42 267x34 82x36 267x43 222x51 107x35 120x35 286x47 110x45
211x46 122x35 114x35 185x42 143x35 102x35 105x35 260x42 267x36 212x43 230x43 220x43 255x45 302x47 223x39 223x38 213x43
211x43 503x44 165x39 440x40 313x42 151x38 150x40 175x40 100x40 80x44 123x36 270x50 40x36 141x41 92x32 36x32 181x38 70x34 83x36 265x46 86x35 100x34 80x34 340x48 207x46 80x32 90x32 72x32 128x32 66x32 84x32"""
CARDS = "146x128 146x106 440x43 988x62 491x117 60x60 74x74 150x122 787x67 61x61 995x43"
SHEETS = "310x459 672x320 532x400 592x451 317x400 785x396 741x398 374x451 303x358 315x358 299x386 376x386 265x358 235x358"

def model(surface, w, h, r):
    r = min(r, w / 2, h / 2)
    xs = [0, r * 16 / w, 16 - r * 16 / w, 16]
    ys = [0, r * 16 / h, 16 - r * 16 / h, 16]
    cut = [0, 4, 12, 16]
    elements = []
    for i in range(3):
        for j in range(3):
            if xs[i + 1] - xs[i] < 1e-6 or ys[j + 1] - ys[j] < 1e-6:
                continue
            # model y grows upward, texture v grows downward
            uv = [16 - cut[i + 1], 16 - cut[j + 1], 16 - cut[i], 16 - cut[j]]
            face = {'uv': uv, 'texture': '#t'}
            elements.append({'from': [round(xs[i], 4), round(ys[j], 4), 8], 'to': [round(xs[i + 1], 4), round(ys[j + 1], 4), 8],
                             'shade': False, 'light_emission': 15, 'faces': {'north': face}})
    key = f'{surface}_{w}x{h}'
    write(f'assets/easyeconomy/models/item/world/{key}.json', json.dumps({'gui_light': 'front', 'textures': {
        't': f'easyeconomy:item/world/{surface}', 'particle': f'easyeconomy:item/world/{surface}'}, 'elements': elements}, separators=(',', ':')))
    write(f'assets/easyeconomy/items/world/{key}.json', json.dumps({'model': {'type': 'minecraft:model', 'model': f'easyeconomy:item/world/{key}'}}, separators=(',', ':')))

def sizes(s): return [tuple(map(int, t.split('x'))) for t in s.split()]
model('backplate', 1040, 588, 18)
for w, h in sizes(BUTTONS):
    for c in ('button', 'primary'): model(c, w, h, 10)
for w, h in sizes(CARDS):
    for c in ('tile', 'selected', 'detail'): model(c, w, h, 10)
for w, h in sizes(SHEETS): model('detail', w, h, 14)
model('bar', 130, 6, 3)
for w in range(1, 131): model('primary', w, 6, 3)
# The paper sheet's triangle, with its own grey at each corner and a smooth
# blend between, so creases look soft. Digit 1 is the flat window colour.
# Seen from the front it covers model corners (0,0), (16,0) and (0,16).
GREYS = [7, 17, 28, 40, 53, 68]
for code in range(216):
    corner = [GREYS[code // 36], GREYS[code // 6 % 6], GREYS[code % 6]]
    key = f'paper_{code // 36}{code // 6 % 6}{code % 6}'
    im = Image.new('RGBA', (32, 32), (0, 0, 0, 0))
    for y in range(32):
        for x in range(32):
            w1, w2 = (31.5 - x) / 32, (31.5 - y) / 32
            w0 = 1 - w1 - w2
            if w0 >= -.04:
                g = max(0, round(corner[0] * w0 + corner[1] * w1 + corner[2] * w2))
                im.putpixel((x, y), (g, g, g + 2, 255))
    b = io.BytesIO(); im.save(b, 'PNG')
    write(f'assets/easyeconomy/textures/item/world/{key}.png', b.getvalue())
    element = {'from': [0, 0, 8], 'to': [16, 16, 8], 'shade': False, 'light_emission': 15, 'faces': {
        'north': {'uv': [0, 0, 16, 16], 'texture': '#t'}, 'south': {'uv': [16, 0, 0, 16], 'texture': '#t'}}}
    write(f'assets/easyeconomy/models/item/world/{key}.json', json.dumps({'gui_light': 'front', 'textures': {
        't': f'easyeconomy:item/world/{key}', 'particle': f'easyeconomy:item/world/{key}'}, 'elements': [element]}, separators=(',', ':')))
    write(f'assets/easyeconomy/items/world/{key}.json', json.dumps({'model': {'type': 'minecraft:model', 'model': f'easyeconomy:item/world/{key}'}}, separators=(',', ':')))
(ROOT / 'easyeconomy-world-pack.txt').write_text(''.join(f + '\n' for f in files))
print(len(files), 'files; font', len(buf.getvalue()), 'bytes')
