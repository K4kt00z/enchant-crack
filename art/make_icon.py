"""Draws the Enchant Cracker icon: an original 32x32 pixel-art enchanting table with an open
book whose pages show a glowing keyhole. Writes art/icon-32.png, art/icon-512.png (Modrinth)
and src/main/resources/logo.png (NeoForge mod list).

Run: python3 art/make_icon.py
"""
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
N = 32

C = {
    "bg": (27, 16, 48, 255), "bg2": (38, 24, 66, 255), "edge": (58, 38, 96, 255),
    "obs0": (16, 10, 26, 255), "obs1": (34, 22, 54, 255), "obs2": (58, 40, 90, 255),
    "red0": (100, 18, 34, 255), "red1": (150, 30, 48, 255), "red2": (196, 54, 68, 255),
    "gold": (240, 186, 52, 255), "gold2": (255, 226, 120, 255),
    "cover": (110, 58, 28, 255), "cover2": (78, 40, 20, 255),
    "page": (240, 232, 204, 255), "page2": (206, 194, 156, 255),
    "hole": (36, 20, 10, 255),
    "cyan": (110, 240, 255, 255), "cyan2": (60, 170, 220, 255), "violet": (200, 130, 255, 255),
}

img = Image.new("RGBA", (N, N), (0, 0, 0, 0))
px = img.load()


def put(x, y, c):
    if 0 <= x < N and 0 <= y < N:
        px[x, y] = C[c]


# Square dark tile (Modrinth rounds the corners itself) with a 1px edge and a soft glow
# behind the book.
for y in range(N):
    for x in range(N):
        edge = x in (0, N - 1) or y in (0, N - 1)
        glow = (x - 15.5) ** 2 / 90 + (y - 11) ** 2 / 40 < 1
        put(x, y, "edge" if edge else "bg2" if glow else "bg")

# Table body (dark stone) with a lit top edge and darker sides.
for y in range(21, 29):
    for x in range(6, 26):
        put(x, y, "obs1")
        if (x * 7 + y * 3) % 11 == 0:
            put(x, y, "obs2")
    put(6, y, "obs0")
    put(25, y, "obs0")
for x in range(6, 26):
    put(x, 28, "obs0")

# Draped cloth over the top, with a gold band.
for x in range(5, 27):
    put(x, 18, "red2")
    put(x, 19, "red1")
    put(x, 20, "red0")
for x in range(5, 27, 3):
    put(x, 21, "red0")  # fringe hanging over the stone
for x in (5, 26, 15, 16):
    put(x, 19, "gold")

# Open book: cover, two pages curving up at the outer edges, spine.
for x in range(6, 26):
    put(x, 17, "cover2")
for y in range(10, 17):
    put(6, y, "cover")
    put(25, y, "cover")
for x in range(7, 25):
    top = 9 if 9 <= x <= 22 else 10
    for y in range(top, 17):
        put(x, y, "page")
    put(x, 16, "page2")
for y in range(9, 17):
    put(15, y, "page2")  # spine shadow
# Text lines on the pages.
for y in (11, 13, 15):
    for x in range(8, 14):
        if (x + y) % 3:
            put(x, y, "page2")
    for x in range(18, 24):
        if (x + y) % 3:
            put(x, y, "page2")

# Keyhole across the spine, with a gold glow where it meets the page.
hole = [".XX.", "XXXX", "XXXX", ".XX.", ".XX.", "XXXX"]
for dy, row in enumerate(hole):
    for dx, ch in enumerate(row):
        if ch == "X":
            put(14 + dx, 9 + dy, "hole")
for y in range(8, 16):
    for x in range(13, 19):
        if px[x, y] == C["hole"]:
            continue
        near = any(0 <= x + a < N and 0 <= y + b < N and px[x + a, y + b] == C["hole"]
                   for a, b in ((-1, 0), (1, 0), (0, -1), (0, 1)))
        if near:
            put(x, y, "gold2" if y <= 10 else "gold")

# Enchantment sparkles rising from the book.
for x, y in [(5, 6), (26, 4), (27, 12)]:
    put(x, y, "cyan")
    for a, b in [(-1, 0), (1, 0), (0, -1), (0, 1)]:
        put(x + a, y + b, "cyan2")
for x, y in [(10, 5), (21, 6), (13, 3), (4, 12), (18, 2), (8, 7)]:
    put(x, y, "violet")

out = ROOT / "art"
img.save(out / "icon-32.png")
img.resize((512, 512), Image.NEAREST).save(out / "icon-512.png")
img.resize((256, 256), Image.NEAREST).save(ROOT / "src/main/resources/logo.png")
print("wrote art/icon-32.png, art/icon-512.png, src/main/resources/logo.png")
