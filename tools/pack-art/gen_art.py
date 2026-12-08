#!/usr/bin/env python3
"""Generates the easyeconomy resource-pack art into src/main/resources/resourcepacks/gui/.

Everything is drawn pixel by pixel here so the pack ships real, crafted
textures instead of runtime-generated shapes. Re-run after edits; the
output is committed to the repo.

Skin direction (2026-11-29, design-agent redo of the whole pack at Luke's
ask): "the mint" - a black vault tray with an engraved silver keyline,
recessed coin-well slots and a nameplate for the hard-coded Inventory
label. Black-and-white house style; metal color appears only on money
itself (coins, the balance icon, the title emblem), which is the subject
of the mod.
"""
import math
import os

from PIL import Image

OUT = os.path.join(os.path.dirname(__file__), "..", "..", "src", "main", "resources", "resourcepacks", "gui", "assets")

# ---------------------------------------------------------------- palette
# black vault tray + engraved silver. gold/silver metal only on money.
BODY = (14, 14, 18)
TITLE_BG = (22, 22, 28)
FRAME_HI = (240, 240, 245)
FRAME_LO = (58, 58, 66)
FRAME_INNER = (6, 6, 8)
KEYLINE = (216, 216, 224)
KEYLINE_DIM = (74, 74, 84)
DIVIDER = (216, 216, 224)
DIVIDER_DIM = (74, 74, 84)
CELL_EDGE = (30, 30, 38)
CELL_FILL = (8, 8, 11)
CELL_SHADOW = (0, 0, 0)
CELL_HI = (50, 50, 60)
PLAQUE = (201, 201, 210)
PLAQUE_EDGE = (110, 110, 120)
PLAQUE_HI = (244, 244, 247)
GOLD = (216, 160, 60)
GOLD_DARK = (138, 100, 32)
GOLD_HI = (248, 217, 140)
SILVER = (201, 204, 212)
SILVER_DARK = (120, 124, 135)


def rgba(c, a=255):
    return (c[0], c[1], c[2], a)


# ---------------------------------------------------------------- shared ink
def frame(px, w, h):
    """Outer silver bevel (vanilla idiom) over a 1px black inner edge."""
    for x in range(2, w - 2):
        px[x, 0] = rgba(FRAME_HI)
        px[x, h - 1] = rgba(FRAME_LO)
        px[x, 1] = rgba(FRAME_INNER)
        px[x, h - 2] = rgba(FRAME_INNER)
    for y in range(2, h - 2):
        px[0, y] = rgba(FRAME_HI)
        px[w - 1, y] = rgba(FRAME_LO)
        px[1, y] = rgba(FRAME_INNER)
        px[w - 2, y] = rgba(FRAME_INNER)


def keyline(px, w, h, inset, color, chamfer=3):
    """One engraved keyline: a 1px hairline with chamfered corners."""
    x0, y0, x1, y1 = inset, inset, w - 1 - inset, h - 1 - inset
    for x in range(x0 + chamfer, x1 - chamfer + 1):
        px[x, y0] = rgba(color)
        px[x, y1] = rgba(color)
    for y in range(y0 + chamfer, y1 - chamfer + 1):
        px[x0, y] = rgba(color)
        px[x1, y] = rgba(color)
    for k in range(chamfer):
        px[x0 + k, y0 + chamfer - 1 - k] = rgba(color)          # top-left
        px[x1 - k, y0 + chamfer - 1 - k] = rgba(color)          # top-right
        px[x0 + k, y1 - chamfer + 1 + k] = rgba(color)          # bottom-left
        px[x1 - k, y1 - chamfer + 1 + k] = rgba(color)          # bottom-right


def divider(px, y, x0=6, x1=169, ornament=True):
    """Engraved rule. Ornamented (title bar): bright line, dim echo two
    rows above, small diamond straddling the gap between them - everything
    above the slot grid so the skin's cell cutouts never clip it. Plain
    (section rules): the bright line alone with end caps."""
    cx = (x0 + x1) // 2
    if ornament:
        for x in range(x0, x1 + 1):
            if cx - 3 <= x <= cx + 3:
                continue
            px[x, y] = rgba(DIVIDER)
            px[x, y - 2] = rgba(DIVIDER_DIM)
        for dx, dy in ((0, -1), (-1, 0), (0, 0), (1, 0), (0, 1)):
            px[cx + dx, y - 1 + dy] = rgba(KEYLINE)
    else:
        for x in range(x0, x1 + 1):
            px[x, y] = rgba(DIVIDER)
        px[x0, y - 1] = rgba(DIVIDER)
        px[x1, y + 1] = rgba(DIVIDER_DIM)


def plaque(px, x0, y0, w=48, h=11):
    """Light nameplate for the client's hard-coded dark 'Inventory' label,
    with a top glint. Width fits the label's real advance: the vanilla
    default font draws 'Inventory' at 41px (per-glyph ink widths, not a
    fixed 6px), starting at x8."""
    for y in range(y0, y0 + h):
        for x in range(x0, x0 + w):
            if x in (x0, x0 + w - 1) or y in (y0, y0 + h - 1):
                px[x, y] = rgba(PLAQUE_EDGE)
            else:
                px[x, y] = rgba(PLAQUE)
    for x in range(x0 + 1, x0 + w - 1):
        px[x, y0 + 1] = rgba(PLAQUE_HI)


def paint_cell(px, cx, cy):
    """A recessed coin well: dark inset, hard top-left shadow, faint
    bottom-right rim light."""
    for dy in range(18):
        for dx in range(18):
            if dx == 0 or dy == 0 or dx == 17 or dy == 17:
                px[cx + dx, cy + dy] = rgba(CELL_EDGE)
            else:
                px[cx + dx, cy + dy] = rgba(CELL_FILL)
    for i in range(1, 17):
        px[cx + i, cy + 1] = rgba(CELL_SHADOW)
        px[cx + 1, cy + i] = rgba(CELL_SHADOW)
        px[cx + i, cy + 16] = rgba(CELL_HI)
        px[cx + 16, cy + i] = rgba(CELL_HI)


def mint_emblem(px, cx, cy):
    """Title-bar emblem: a gold coin with a silver milled ring."""
    ring = [
        ".SSSSS.",
        "SGGGGGS",
        "SGHHGDS",
        "SGHXGDS",
        "SGGGDDS",
        ".SSSSS.",
    ]
    pal = {"S": SILVER_DARK, "G": GOLD, "H": GOLD_HI, "D": GOLD_DARK, "X": (255, 232, 170)}
    for dy, row in enumerate(ring):
        for dx, ch in enumerate(row):
            if ch in pal:
                px[cx + dx, cy + dy] = rgba(pal[ch])


# ---------------------------------------------------------------- gui skins
def slot_cells(rows):
    """Yields (x, y) of every 18x18 cell's top-left corner, item at +1,+1.

    Layout matches the vanilla generic container screen: chest grid at
    (7, 17), player inventory section starts at y = 18 + 18*rows.
    """
    cells = []
    for j in range(rows):
        for k in range(9):
            cells.append((7 + 18 * k, 17 + 18 * j))
    inv_y = 18 + 18 * rows + 14  # item top-left of first inventory row
    for j in range(3):
        for k in range(9):
            cells.append((7 + 18 * k, inv_y - 1 + 18 * j))
    hot_y = inv_y + 58
    for k in range(9):
        cells.append((7 + 18 * k, hot_y - 1))
    return cells


def gen_gui(rows):
    height = 114 + 18 * rows
    img = Image.new("RGBA", (176, height), (0, 0, 0, 0))
    px = img.load()

    for y in range(height):
        for x in range(176):
            px[x, y] = rgba(BODY)
    # rounded 2px corners
    for (x, y) in {(0, 0), (1, 0), (0, 1), (175, 0), (174, 0), (175, 1),
                   (0, height - 1), (1, height - 1), (0, height - 2),
                   (175, height - 1), (174, height - 1), (175, height - 2)}:
        px[x, y] = (0, 0, 0, 0)
    frame(px, 176, height)

    # title field: one tone step up, engraved rule under it
    for y in range(2, 16):
        for x in range(2, 174):
            px[x, y] = rgba(TITLE_BG)
    divider(px, 16)
    mint_emblem(px, 162, 7)

    # engraved double keyline around the whole tray
    keyline(px, 176, height, 3, KEYLINE)
    keyline(px, 176, height, 5, KEYLINE_DIM)

    # rule between the chest grid and the inventory section, then the
    # nameplate the dark client label sits on
    divider(px, 17 + 18 * rows, ornament=False)
    plaque(px, 5, 19 + 18 * rows)

    # slot cells stay fully transparent: the client draws menu titles over
    # items, so an opaque cell would hide them, and the pack's reskinned
    # generic_54.png provides the coin wells behind the cutouts
    for (cx, cy) in slot_cells(rows):
        for dy in range(18):
            for dx in range(18):
                px[cx + dx, cy + dy] = (0, 0, 0, 0)
    return img


def gen_vanilla_container():
    """Reskinned generic_54.png (256x256): the coin wells that show through
    the skin's slot cutouts, and the whole skin plain chests/barrels draw
    while the pack is on. Same coordinates as the vanilla texture."""
    img = Image.new("RGBA", (256, 256), (0, 0, 0, 0))
    px = img.load()
    for y in range(223):
        for x in range(176):
            px[x, y] = rgba(BODY)
    frame(px, 176, 223)
    keyline(px, 176, 223, 3, KEYLINE)
    keyline(px, 176, 223, 5, KEYLINE_DIM)
    for y in range(1, 16):
        for x in range(1, 175):
            px[x, y] = rgba(TITLE_BG)
    divider(px, 16, x0=6, x1=169)
    mint_emblem(px, 162, 7)
    for j in range(6):
        for k in range(9):
            paint_cell(px, 7 + 18 * k, 17 + 18 * j)
    divider(px, 125, x0=6, x1=169, ornament=False)
    plaque(px, 5, 127)
    for j in range(3):
        for k in range(9):
            paint_cell(px, 7 + 18 * k, 139 + 18 * j)
    for k in range(9):
        paint_cell(px, 7 + 18 * k, 197)
    return img


# ---------------------------------------------------------------- coins
def coin(px, size, face, rim, emboss, hi, outline, symbol=None, sym_color=None):
    c = (size - 1) / 2.0
    r_out = size / 2 - 0.6
    for y in range(size):
        for x in range(size):
            d = math.hypot(x - c, y - c)
            if d > r_out:
                continue
            ang = math.degrees(math.atan2(y - c, x - c))  # +y is down
            if d > r_out - 0.9:
                col = outline
            elif d > r_out - 2.0:
                # rim, lit top-left, shaded bottom-right
                if -170 < ang < -20:
                    col = hi
                elif 40 < ang < 160:
                    col = rim
                else:
                    col = face
            elif abs(d - (r_out - 3.1)) < 0.55:
                col = emboss
            else:
                col = face
            px[x, y] = rgba(col)
    if symbol:
        w = len(symbol[0])
        h = len(symbol)
        ox = int(round(c - w / 2 + 0.5))
        oy = int(round(c - h / 2 + 0.5))
        for dy, row in enumerate(symbol):
            for dx, ch in enumerate(row):
                if ch == "#":
                    px[ox + dx, oy + dy] = rgba(sym_color or emboss)
    # sparkle
    px[int(c) - 2, int(c) - 3] = rgba(hi)
    px[int(c) - 3, int(c) - 2] = rgba(hi)


def gem(px, rows_map, pal):
    """rows_map: list of strings; chars index into pal."""
    for dy, row in enumerate(rows_map):
        for dx, ch in enumerate(row):
            if ch in pal:
                px[dx, dy] = rgba(pal[ch])


def gen_coins():
    specs = {
        0: dict(face=(201, 133, 74), rim=(156, 99, 48), emboss=(168, 111, 56),
                hi=(236, 184, 135), outline=(94, 60, 30),
                symbol=[" ## ", " ## ", "    "][:2]),
        1: dict(face=(201, 204, 212), rim=(155, 160, 171), emboss=(168, 173, 184),
                hi=(238, 241, 246), outline=(70, 72, 80),
                symbol=["####", "    "][:1]),
        2: dict(face=(227, 176, 74), rim=(181, 133, 46), emboss=(193, 146, 58),
                hi=(248, 217, 140), outline=(110, 80, 24),
                symbol=["# #", " # ", "# #"]),
        5: dict(face=(176, 124, 232), rim=(125, 79, 179), emboss=(140, 95, 196),
                hi=(220, 196, 248), outline=(82, 52, 122),
                symbol=[" ##", "## ", " ##"]),
        # tier 6 (dark steel): rim and outline lifted so the coin still
        # reads on the near-black slot wells
        6: dict(face=(98, 98, 112), rim=(66, 66, 78), emboss=(82, 82, 94),
                hi=(178, 178, 194), outline=(150, 150, 166),
                symbol=["# #", " # ", "# #"]),
        7: dict(face=(240, 190, 90), rim=(196, 148, 56), emboss=(212, 164, 70),
                hi=(255, 232, 170), outline=(128, 94, 30),
                symbol=["# #", " # ", "# #"]),
    }
    for tier, s in specs.items():
        img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
        coin(img.load(), 16, s["face"], s["rim"], s["emboss"], s["hi"], s["outline"],
             symbol=s.get("symbol"), sym_color=s["emboss"])
        save(img, f"textures/item/coin_tier{tier}.png")

    # tier 3: emerald gem (hexagon)
    emerald = [
        "....XXXXX.......",
        "...XHHHHHX......",
        "..XHHFFFFX X....".replace(" ", ""),
        "..XHFFFFFFX.....",
        ".XHFFFFFFFFX....",
        ".XFFFFFFFFFX....",
        "XFFFFFFFFFFX....",
        "XFFFFDFFFFFX....",
        "XFFDDDDDFFFX....",
        ".XDDDDDDDDX.....",
        ".XDDDDDDDX......",
        "..XDDDDDX.......",
        "...XXXXX........",
    ]
    gen_gem_file(emerald, {"X": (13, 58, 34), "H": (157, 240, 192), "F": (52, 201, 110),
                           "D": (30, 138, 74)}, "textures/item/coin_tier3.png")
    # tier 4: diamond gem
    diamond = [
        "..XXXXXXXXXX....",
        ".XHHHHHHHHHHX...",
        "XHHFFFFFFFFFFX..",
        "XHFFFFFFFFFFFDX.".replace(" ", ""),
        ".XFFFFFFFFFFDX..",
        "..XFFFFFFFFDX...",
        "...XFFFFFFDX....",
        "....XFFFFDX.....",
        ".....XFFDX......",
        "......XDX.......",
        ".......X........",
    ]
    gen_gem_file(diamond, {"X": (18, 61, 71), "H": (200, 244, 252), "F": (95, 212, 232),
                           "D": (47, 157, 179)}, "textures/item/coin_tier4.png")


def gen_gem_file(rows, pal, rel):
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    gem(img.load(), rows, pal)
    save(img, rel)


# ---------------------------------------------------------------- icons
WHITE = (237, 237, 242)
GRAY = (150, 150, 160)


def icon(rows, pal, rel):
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = img.load()
    for dy, row in enumerate(rows):
        for dx, ch in enumerate(row):
            if ch in pal:
                px[dx, dy] = rgba(pal[ch])
    save(img, rel)


def gen_icons():
    w = {"W": WHITE, "G": GRAY, "Y": GOLD, "y": GOLD_DARK, "h": GOLD_HI}
    icon([  # back: left arrow, 2px shaft
        "................",
        "................",
        "................",
        ".....WW.........",
        "....WWWW........",
        "...WWWWWWWWWW...",
        "..WWWWWWWWWWWW..",
        "..WWWWWWWWWWWW..",
        "...WWWWWWWWWW...",
        "....WWWW........",
        ".....WW.........",
        "................",
    ], w, "textures/item/gui/back.png")
    icon([  # nav_prev: chevron
        "................",
        "................",
        "......WW........",
        ".....WWWW.......",
        "....WWWW........",
        "...WWWW.........",
        "...WWWW.........",
        "....WWWW........",
        ".....WWWW.......",
        "......WW........",
        "................",
    ], w, "textures/item/gui/nav_prev.png")
    icon([  # nav_next: chevron
        "................",
        "................",
        "........WW......",
        ".......WWWW.....",
        "........WWWW....",
        ".........WWWW...",
        ".........WWWW...",
        "........WWWW....",
        ".......WWWW.....",
        "........WW......",
        "................",
    ], w, "textures/item/gui/nav_next.png")
    icon([  # all listings: bulleted list
        "................",
        "...WW..WWWWWW...",
        "...WW..WWWWWW...",
        "................",
        "...WW..WWWWWW...",
        "...WW..WWWWWW...",
        "................",
        "...WW..WWWWWW...",
        "...WW..WWWWWW...",
        "................",
    ], w, "textures/item/gui/listings_all.png")
    icon([  # my listings: price tag
        "................",
        "................",
        "...WWWWWWWW.....",
        "..WWWWWWWWWW....",
        "..WGGWWWWWWWW...",
        "..WGGWWWWWWWW...",
        "..WWWWWWWWWWW...",
        "...WWWWWWWWWW...",
        "....WWWWWWWWW...",
        ".....WWWWWWWW...",
        "......WWWWWWW...",
        "................",
    ], w, "textures/item/gui/listings_mine.png")
    icon([  # balance: two stacked gold coins
        "................",
        "................",
        ".....yyyyyy.....",
        "....yYYYYYYy....",
        "....yYHHYYYy....",
        "....yYYYYYYy....",
        ".....yyyyyy.....",
        "..yyyyyyyyyy....",
        ".yYYYYYYYYYYy...",
        ".yYHHYYYYYYYy...",
        ".yYYYYYYYYYYy...",
        "..yyyyyyyyyy....",
        "................",
    ], w, "textures/item/gui/balance.png")
    icon([  # sell: price tag outline with a string hole, point up-right
        "................",
        "........WW......",
        ".......W..W.....",
        "......W....W....",
        ".....W.WW...W...",
        "....W..WW....W..",
        "....W.........W.",
        "....W........W..",
        "....W.......W...",
        "....W......W....",
        "....W.....W.....",
        "....W....W......",
        "....W...W.......",
        "....W..W........",
        "....W.W.........",
        "....WW..........",
    ], w, "textures/item/gui/sell.png")
    icon([  # plus: price stepper up
        "................",
        "................",
        "................",
        ".......WW.......",
        ".......WW.......",
        ".......WW.......",
        ".......WW.......",
        "...WWWWWWWWWW...",
        "...WWWWWWWWWW...",
        ".......WW.......",
        ".......WW.......",
        ".......WW.......",
        ".......WW.......",
        "................",
        "................",
        "................",
    ], w, "textures/item/gui/plus.png")
    icon([  # minus: price stepper down
        "................",
        "................",
        "................",
        "................",
        "................",
        "................",
        "................",
        "...WWWWWWWWWW...",
        "...WWWWWWWWWW...",
        "................",
        "................",
        "................",
        "................",
        "................",
        "................",
        "................",
    ], w, "textures/item/gui/minus.png")
    icon([  # confirm: checkmark
        "................",
        "................",
        "................",
        "................",
        "................",
        ".............W..",
        "............WW..",
        "...........WW...",
        "..W.......WW....",
        "..WW.....WW.....",
        "...WW...WW......",
        "....WW.WW.......",
        ".....WWW........",
        "......W.........",
        "................",
        "................",
    ], w, "textures/item/gui/confirm.png")
    icon([  # edit: pencil, point down-left
        "................",
        "................",
        "...........WW...",
        "..........WGGW..",
        ".........WGGWW..",
        "........WGGWW...",
        ".......WGGWW....",
        "......WGGWW.....",
        ".....WGGWW......",
        "....WGGWW.......",
        "....WWWW........",
        "....WWW.........",
        "....WW..........",
        "................",
    ], w, "textures/item/gui/edit.png")
    icon([  # hash: number mark
        "................",
        "................",
        ".....WW...WW....",
        ".....WW...WW....",
        "...WWWWWWWWWW...",
        "...WWWWWWWWWW...",
        ".....WW...WW....",
        ".....WW...WW....",
        "...WWWWWWWWWW...",
        "...WWWWWWWWWW...",
        ".....WW...WW....",
        ".....WW...WW....",
        "................",
    ], w, "textures/item/gui/hash.png")
    icon([  # denoms: three coins, biggest left (money, so gold is on-style)
        "................",
        "................",
        "...yyyy.........",
        "..yYYYYy........",
        "..yYHYYy..yyyy..",
        "..yYYYYy.yYYYYy.",
        "...yyyy..yYHYYy.",
        ".........yYYYYy.",
        "....yyyy..yyyy..",
        "...yYYYYy.......",
        "...yYHYYy.......",
        "...yYYYYy.......",
        "....yyyy........",
        "................",
    ], w, "textures/item/gui/denoms.png")
    icon([  # toggle_on: switch track, knob right, bright
        "................",
        "................",
        "................",
        "................",
        "...GGGGGGGGGG...",
        "..GGGGGGGGGGGG..",
        "..GGGGGWWWWWWG..",
        "..GGGGGWWWWWWG..",
        "..GGGGGGGGGGGG..",
        "...GGGGGGGGGG...",
        "................",
        "................",
    ], w, "textures/item/gui/toggle_on.png")
    icon([  # toggle_off: switch track, knob left, dim
        "................",
        "................",
        "................",
        "................",
        "...GGGGGGGGGG...",
        "..GGGGGGGGGGGG..",
        "..GWWWWWGGGGGG..",
        "..GWWWWWGGGGGG..",
        "..GGGGGGGGGGGG..",
        "...GGGGGGGGGG...",
        "................",
        "................",
    ], w, "textures/item/gui/toggle_off.png")
    icon([  # server: rack with two slots
        "................",
        "................",
        "...WWWWWWWWWW...",
        "...WGGGGGGGGW...",
        "...WWGGGGGWWW...",
        "...WGGGGGGGGW...",
        "...WWWWWWWWWW...",
        "...WWWWWWWWWW...",
        "...WGGGGGGGGW...",
        "...WWGGGGGWWW...",
        "...WGGGGGGGGW...",
        "...WWWWWWWWWW...",
        "................",
    ], w, "textures/item/gui/server.png")


# ---------------------------------------------------------------- badge
def gen_badge():
    img = Image.new("RGBA", (8, 8), (0, 0, 0, 0))
    coin(img.load(), 8, GOLD, GOLD_DARK, (193, 146, 58), GOLD_HI, SILVER_DARK)
    save(img, "textures/font/gui_title.png")


# ---------------------------------------------------------------- pack icon
def gen_packpng():
    """128x128 pack icon: a milled gold coin on the black tray, silver
    engraved ring, one four-point mint star."""
    size = 128
    img = Image.new("RGBA", (size, size), rgba(BODY))
    px = img.load()
    c = (size - 1) / 2.0
    for y in range(size):
        for x in range(size):
            d = math.hypot(x - c, y - c)
            ang = math.degrees(math.atan2(y - c, x - c))
            if abs(d - 56) < 0.9:
                px[x, y] = rgba(KEYLINE)
            elif abs(d - 52) < 0.9:
                px[x, y] = rgba(KEYLINE_DIM)
            elif d > 45:
                if d <= 46.5:
                    px[x, y] = rgba(GOLD_DARK)
            elif d > 41:
                # milled edge: fine alternating ticks
                tick = int((ang + 180) / 4) % 2
                px[x, y] = rgba(GOLD if tick == 0 else GOLD_DARK)
            elif d > 29:
                # metallic sweep between rim and face
                if -150 < ang < -30:
                    px[x, y] = rgba(GOLD_HI)
                elif 60 < ang < 150:
                    px[x, y] = rgba((193, 146, 58))
                else:
                    px[x, y] = rgba(GOLD)
            elif d > 27.5:
                px[x, y] = rgba(GOLD_DARK)
            else:
                px[x, y] = rgba(GOLD)
    # mint star, embossed at the coin's center (2x-scaled 7px sparkle)
    star = ["...X...", "...X...", "..XXX..", "XXXXXXX", "..XXX..", "...X...", "...X..."]
    cx0, cy0 = int(round(c)) - 7, int(round(c)) - 7
    for dy, row in enumerate(star):
        for dx, ch in enumerate(row):
            if ch == "X":
                for sy in range(2):
                    for sx in range(2):
                        px[cx0 + dx * 2 + sx, cy0 + dy * 2 + sy] = rgba(GOLD_HI)
    path = os.path.join(OUT, "..", "pack.png")
    img.save(os.path.abspath(path))
    print("wrote pack.png", img.size)


# ---------------------------------------------------------------- io
def center_on_canvas(img):
    """Shifts the art so its opaque bounding box sits dead center on the
    canvas (margins differ by at most 1px, bias top-left). Luke 2026-11-29:
    'Some of those icons aren't centered'."""
    bb = img.getchannel("A").getbbox()
    if not bb:
        return img
    l, t, r, b = bb
    w, h = img.size
    dx = (w - (r - l)) // 2 - l
    dy = (h - (b - t)) // 2 - t
    if dx == 0 and dy == 0:
        return img
    out = Image.new("RGBA", img.size, (0, 0, 0, 0))
    out.alpha_composite(img, (dx, dy))
    return out


def save(img, rel):
    # vanilla overrides live under assets/minecraft/, our own assets under
    # assets/easyeconomy/ (real pack layout inside the mod jar)
    if rel.startswith("textures/item/") or rel == "textures/font/gui_title.png":
        img = center_on_canvas(img)
    if not rel.startswith("minecraft/"):
        rel = os.path.join("easyeconomy", rel)
    path = os.path.join(OUT, rel)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path)
    print("wrote", rel, img.size)


def main():
    for rows in range(1, 7):
        save(gen_gui(rows), f"textures/font/gui_bg_{rows}.png")
    save(gen_vanilla_container(), "minecraft/textures/gui/container/generic_54.png")
    gen_coins()
    gen_icons()
    gen_badge()
    gen_packpng()


if __name__ == "__main__":
    main()
