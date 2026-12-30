#!/usr/bin/env python3
"""Hover versions of the floating menu's panels: same shape and size as the panel
under the cursor, one shade lighter (the white buttons one shade darker). Run after gen_world.py."""
import json
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[2] / 'src/main/resources'
PACK = ROOT / 'resourcepacks/gui'
NS = PACK / 'assets/easyeconomy'
files = []
def write(rel):
    files.append(rel)
    p = PACK / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    return p

for name, source, rgb in [('hover', 'button', (58, 58, 65)), ('primaryhover', 'primary', (208, 208, 214))]:
    alpha = Image.open(NS / f'textures/item/world/{source}.png').convert('RGBA').getchannel('A')
    im = Image.new('RGBA', alpha.size, rgb + (0,)); im.putalpha(alpha)
    im.save(write(f'assets/easyeconomy/textures/item/world/{name}.png'))
done = set()
for model in sorted((NS / 'models/item/world').glob('*.json')):
    surface, _, size = model.stem.partition('_')
    name = {'button': 'hover', 'tile': 'hover', 'detail': 'hover', 'primary': 'primaryhover'}.get(surface)
    if not name or (name, size) in done:
        continue
    done.add((name, size))
    data = json.loads(model.read_text())
    data['textures'] = {k: f'easyeconomy:item/world/{name}' for k in data['textures']}
    write(f'assets/easyeconomy/models/item/world/{name}_{size}.json').write_text(json.dumps(data, separators=(',', ':')))
    write(f'assets/easyeconomy/items/world/{name}_{size}.json').write_text(
        json.dumps({'model': {'type': 'minecraft:model', 'model': f'easyeconomy:item/world/{name}_{size}'}}, separators=(',', ':')))

listing = ROOT / 'easyeconomy-world-pack.txt'
lines = [l for l in listing.read_text().split('\n') if l and l not in files]
listing.write_text('\n'.join(lines + files) + '\n')
print(len(files), 'hover files')
