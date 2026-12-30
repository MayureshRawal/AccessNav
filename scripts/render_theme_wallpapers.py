#!/usr/bin/env python3
"""Render AccessNav's original theme artwork and matching menu thumbnails."""
from pathlib import Path
import math

import numpy as np
from PIL import Image, ImageColor, ImageDraw

WIDTH, HEIGHT = 1080, 2400
OUT = Path(__file__).resolve().parents[1] / "app/src/main/res/drawable-nodpi"
X, Y = np.meshgrid(np.linspace(0, 1, WIDTH, dtype=np.float32),
                   np.linspace(0, 1, HEIGHT, dtype=np.float32))


def rgb(hex_color):
    return np.array(ImageColor.getrgb(hex_color), dtype=np.float32)


def field(base, glows, grain=1.0):
    color = np.broadcast_to(rgb(base), (HEIGHT, WIDTH, 3)).copy()
    for x, y, rx, ry, tint in glows:
        weight = np.exp(-((X - x) / rx) ** 2 - ((Y - y) / ry) ** 2)[..., None]
        color += (rgb(tint) - color) * weight
    noise = np.random.default_rng(42).normal(0, grain, (HEIGHT, WIDTH, 1))
    return Image.fromarray(np.uint8(np.clip(color + noise, 0, 255)))


def stroke(draw, points, width, fill):
    draw.line([(round(x), round(y)) for x, y in points], fill=fill, width=width, joint="curve")


def star(draw, x, y, radius, fill):
    draw.polygon([(x, y - radius), (x + radius * .15, y - radius * .16), (x + radius, y),
                  (x + radius * .15, y + radius * .16), (x, y + radius),
                  (x - radius * .15, y + radius * .16), (x - radius, y),
                  (x - radius * .15, y - radius * .16)], fill=fill)


def tube(image, points, radius, colors, hue_rate=1.0):
    """Shade a curved tube from its local tangent and cross-section normal."""
    base = np.asarray(image).astype(np.float32)
    color_table = [rgb(c) for c in colors]
    for i in range(1, len(points)):
        x, y = points[i]
        px, py = points[i - 1]
        dx, dy = x - px, y - py
        d2 = dx * dx + dy * dy
        if d2 == 0:
            continue
        left = max(0, int(min(x, px) - radius - 2))
        top = max(0, int(min(y, py) - radius - 2))
        right = min(WIDTH, int(max(x, px) + radius + 3))
        bottom = min(HEIGHT, int(max(y, py) + radius + 3))
        gx, gy = np.meshgrid(np.arange(left, right), np.arange(top, bottom))
        t = np.clip(((gx - px) * dx + (gy - py) * dy) / d2, 0, 1)
        off_x, off_y = gx - px - t * dx, gy - py - t * dy
        edge = np.hypot(off_x, off_y) / radius
        cross = (off_x * -dy + off_y * dx) / (math.sqrt(d2) * radius)
        pos = (i / len(points) * hue_rate * len(colors)) % len(colors)
        tint = color_table[int(pos)] * (1 - pos % 1) + color_table[(int(pos) + 1) % len(colors)] * (pos % 1)
        light = np.sqrt(np.clip(1 - edge * edge, 0, 1)) * .65 + .24
        gleam = np.exp(-((cross + .43) / .18) ** 2) * .49 + np.exp(-((cross - .69) / .12) ** 2) * .21
        shaded = tint * light[..., None] + 255 * gleam[..., None]
        alpha = np.clip((1 - edge) * radius, 0, 1)[..., None]
        base[top:bottom, left:right] = base[top:bottom, left:right] * (1 - alpha) + shaded * alpha
    return Image.fromarray(np.uint8(np.clip(base, 0, 255)))


def hyperbloom():
    image = field("#20123d", [(.16, .40, .48, .29, "#e35b94"), (.85, .62, .56, .36, "#6c48e5"),
                              (.45, .48, .31, .25, "#f4a57f"), (.20, .78, .40, .26, "#19aaac")], 1.6)
    angles = np.linspace(-math.pi / 2, math.pi * 1.5, 990)
    petal = 277 + 74 * np.cos(angles * 5 + .35) + 28 * np.sin(angles * 2)
    points = list(zip(540 + petal * np.cos(angles), 1180 + petal * 1.47 * np.sin(angles)))
    image = tube(image, points, 86, ["#f9de61", "#ff743c", "#f555ba", "#6e42ff", "#45e4d1", "#bcfb52"])
    draw = ImageDraw.Draw(image)
    draw.ellipse((422, 1060, 655, 1293), outline="#efe5ff", width=2)
    draw.ellipse((449, 1087, 628, 1266), outline="#ede6ff", width=2)
    for x, y, r in [(157, 835, 52), (865, 1410, 90), (743, 732, 36), (252, 1710, 43), (533, 1180, 73)]:
        star(draw, x, y, r, "#fff5f4")
    return image


def halftone():
    image = field("#171b18", [(.60, .47, .7, .47, "#313832")], 2.1)
    draw = ImageDraw.Draw(image)
    draw.polygon([(0, 1300), (WIDTH, 781), (WIDTH, 1025), (0, 1544)], fill="#baff34")
    draw.polygon([(0, 1552), (WIDTH, 1037), (WIDTH, 1051), (0, 1570)], fill="#ebece4")
    for x in range(-18, WIDTH + 18, 13):
        for y in range(610, 1780, 13):
            rx, ry = (x - 554) / 470, (y - 1150) / 575
            r = math.hypot(rx, ry)
            a = math.atan2(ry, rx)
            rim = (math.exp(-((r - .79) / .105) ** 2) * .88 +
                   math.exp(-((r - .59) / .047) ** 2) * .64 +
                   math.exp(-((r - .15) / .13) ** 2) * .9)
            spokes = max(0, math.cos(a * 9 + r * 4)) ** 9 if .18 < r < .61 else 0
            k = min(1, rim + spokes * .65)
            if k > .07:
                size = 6.35 * k
                draw.ellipse((x-size, y-size, x+size, y+size), fill="#f3f2e7" if k > .49 else "#a4aaa1")
    for x, y in [(129, 755), (938, 1525), (262, 1748)]:
        draw.line((x-32, y, x+32, y), fill="#bdff35", width=3)
        draw.line((x, y-32, x, y+32), fill="#bdff35", width=3)
    return image


def k_design():
    image = field("#12244e", [(.65, .51, .73, .43, "#2546b5"), (.23, .59, .59, .34, "#eef1ff")], 1.45)
    draw = ImageDraw.Draw(image)
    draw.rounded_rectangle((130, 690, 950, 1710), radius=84, fill="#edeefa")
    for x in range(180, 920, 42):
        for y in range(745, 1680, 42):
            draw.ellipse((x-2, y-2, x+2, y+2), fill="#abb6db")
    points = [(95, 1536), (255, 1536), (366, 1430), (366, 1200), (495, 1071),
              (660, 1071), (757, 974), (757, 816), (910, 670)]
    stroke(draw, points, 72, "#1a2a61")
    stroke(draw, [(x, y-13) for x,y in points], 68, "#2459fe")
    for x, y, size, tint in [(367, 1190, 93, "#2459fe"), (657, 1060, 83, "#2459fe"),
                              (754, 948, 120, "#192652"), (384, 1433, 54, "#f74576")]:
        draw.ellipse((x-size, y-size, x+size, y+size), fill=tint)
        draw.arc((x-size*.48, y-size*.48, x+size*.48, y+size*.48), 15, 285, fill="#f2f4ff", width=9)
    draw.rounded_rectangle((530, 1340, 887, 1525), radius=87, fill="#f74576")
    draw.rounded_rectangle((562, 1371, 860, 1490), radius=59, outline="#fff1f5", width=3)
    return image


def y2k():
    image = field("#071225", [(.76, .44, .66, .43, "#2a5db5"), (.20, .57, .51, .34, "#0d7885"),
                              (.88, .31, .42, .22, "#93bdd3")], 1.6)
    draw = ImageDraw.Draw(image)
    for y in range(618, 1720, 45):
        draw.line((0, y, WIDTH, y), fill="#55759c", width=1)
    for x in range(42, 1080, 54):
        draw.line((x, 618, x, 1750), fill="#4c779b", width=1)
    angles = np.linspace(0, math.tau, 780)
    points = [(540 + 407 * math.sin(a), 1180 + 348 * math.sin(2*a + .25) - 200 * math.sin(a)) for a in angles]
    image = tube(image, points, 66, ["#c4eafa", "#24364c", "#76cff4", "#4b4cbb", "#e7efff", "#317d96"])
    draw = ImageDraw.Draw(image)
    draw.polygon([(105, 1558), (264, 1498), (295, 1520), (135, 1581)], fill="#c8fd3b")
    draw.polygon([(789, 775), (951, 728), (983, 748), (819, 798)], fill="#c8fd3b")
    for x, y, r in [(333, 915, 57), (821, 1408, 71), (569, 1533, 26)]:
        star(draw, x, y, r, "#e6f8ff")
    for x, y in [(140, 700), (932, 1690), (901, 862)]:
        draw.ellipse((x-23, y-23, x+23, y+23), outline="#b9d7eb", width=2)
        draw.line((x-37, y, x+37, y), fill="#d6e8ff", width=2)
        draw.line((x, y-37, x, y+37), fill="#d6e8ff", width=2)
    return image


def neo_swiss():
    image = field("#191d1f", [(.5, .47, .8, .47, "#343a37"), (.85, .65, .47, .39, "#17221a")], 1.3)
    draw = ImageDraw.Draw(image)
    draw.rectangle((89, 736, 991, 1677), fill="#efefe7")
    for x in range(89, 992, 47):
        draw.line((x, 736, x, 1677), fill="#c4c7be", width=1)
    for y in range(736, 1678, 47):
        draw.line((89, y, 991, y), fill="#c4c7be", width=1)
    draw.rectangle((89, 736, 311, 953), fill="#c5ff2d")
    draw.rectangle((780, 1429, 991, 1677), fill="#121b13")
    draw.ellipse((285, 916, 812, 1443), fill="#151a18")
    draw.ellipse((432, 1063, 665, 1296), fill="#efefe7")
    draw.polygon([(95, 1403), (548, 951), (698, 950), (246, 1403)], fill="#c5ff2d")
    draw.rectangle((89, 1515, 741, 1554), fill="#202722")
    draw.rectangle((89, 1582, 517, 1602), fill="#202722")
    draw.rectangle((808, 794, 942, 927), outline="#151a18", width=3)
    for x, y in [(111, 756), (966, 1652), (874, 863)]:
        draw.line((x-11, y, x+11, y), fill="#6a7b4f", width=2)
        draw.line((x, y-11, x, y+11), fill="#6a7b4f", width=2)
    return image


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    for name, draw in [("hyperbloom", hyperbloom), ("halftone", halftone), ("k_design", k_design),
                       ("y2k_futurism", y2k), ("neo_swiss", neo_swiss)]:
        wallpaper = draw()
        wallpaper.save(OUT / f"theme_{name}.webp", quality=87, method=6)
        wallpaper.crop((120, 876, 960, 1510)).resize((200, 151), Image.Resampling.LANCZOS).save(
            OUT / f"theme_{name}_preview.webp", quality=89)


if __name__ == "__main__":
    main()
