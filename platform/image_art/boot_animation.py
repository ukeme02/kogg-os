#!/usr/bin/env python3
"""Build the KOGG-OS boot sequence using Python 3 and Pillow.

The Android compositor centres this opaque animation on a black screen.
https://android.googlesource.com/platform/frameworks/base/+/main/cmds/bootanimation/FORMAT.md
"""

import argparse
from io import BytesIO
import math
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_STORED

from PIL import Image, ImageDraw, ImageFilter, ImageFont


SIZE = (540, 464)
FPS, INTRO, LOOP = 30, 39, 60
SCALE = 4
FONT = Path(__file__).resolve().parents[2] / "app/assets/nunito_sans.ttf"
DESC = f"{SIZE[0]} {SIZE[1]} {FPS}\np 1 0 part0\nf 0 0 part1 8 #000000\n"
AA = Image.Resampling.LANCZOS


def ease(t, start, end):
    """Quintic easing with zero velocity at either end."""
    x = min(1.0, max(0.0, (t - start) / (end - start)))
    return x ** 3 * (10 + x * (6 * x - 15))


def wordmark():
    font = ImageFont.truetype(str(FONT), 35 * SCALE)
    axes = font.get_variation_axes()
    style = {b"Weight": 825, b"Width": 125}
    font.set_variation_by_axes([style.get(a["name"], a["default"]) for a in axes])
    mask = Image.new("L", (360 * SCALE, 60 * SCALE))
    draw = ImageDraw.Draw(mask)
    x = 0.0
    for char in "KOGG-OS":
        draw.text((round(x), 42 * SCALE), char, fill=255, font=font, anchor="ls")
        x += font.getlength(char) + 2.8 * SCALE
    mask = mask.crop(mask.getbbox())
    return mask.resize(tuple(round(n / SCALE) for n in mask.size), AA)


def mark(progress):
    """Three overlapping, independently drawn strokes of folded glass."""
    n = 248 * SCALE
    rgb = Image.new("RGB", (n, n))
    silhouette = Image.new("L", (n, n))

    def stroke(a, b, r, stops, amount):
        if amount <= 0:
            return
        # Animate the length of each stroke, then ease into its final radius.
        x0, y0 = a
        x1 = x0 + (b[0] - x0) * amount
        y1 = y0 + (b[1] - y0) * amount
        radius = round(SCALE * r * min(1, amount * 3))
        if radius < 1:
            return
        mask = Image.new("L", rgb.size)
        pen = ImageDraw.Draw(mask)
        ends = [(round(x * SCALE), round(y * SCALE)) for x, y in ((x0, y0), (x1, y1))]
        pen.line(ends, fill=255, width=radius * 2)
        for x, y in ends:
            pen.ellipse((x - radius, y - radius, x + radius, y + radius), fill=255)
        ramp = Image.new("RGB", (1, len(stops)))
        ramp.putdata(stops)
        rgb.paste(ramp.resize(rgb.size, Image.Resampling.BICUBIC), mask=mask)
        silhouette.paste(255, mask=mask)

    stroke((73, 184), (73, 64), 20,
           [(243, 255, 255), (203, 249, 251), (100, 182, 203), (168, 247, 240)],
           ease(progress, 0, .42))
    stroke((122, 121), (178, 184), 20,
           [(28, 90, 117), (17, 65, 100), (88, 193, 193), (193, 255, 229)],
           ease(progress, .25, .64))
    stroke((73, 158), (174, 64), 20,
           [(250, 255, 255), (194, 255, 235), (99, 227, 201), (88, 165, 216)],
           ease(progress, .12, .59))
    # Keep light falloff inside the canvas so the edge remains entirely black.
    edge = silhouette.filter(ImageFilter.MinFilter(7))
    rim = Image.composite(Image.new("L", rgb.size), silhouette, edge)
    rgb.paste((228, 255, 249), mask=rim.point(lambda v: v * .58))
    small = rgb.resize((248, 248), AA)
    alpha = silhouette.resize(small.size, AA)
    halo = alpha.filter(ImageFilter.GaussianBlur(12))
    shadow = Image.new("RGB", small.size)
    shadow.paste((8, 34, 39), mask=halo)
    shadow.paste(small, mask=alpha)
    return shadow


def identity(progress, title):
    image = Image.new("RGB", SIZE)
    image.paste(mark(progress), (146, 48))
    amount = ease(progress, .39, .84)
    image.paste((232, 246, 250),
                ((SIZE[0] - title.width) // 2, round(317 - title.height / 2 + 10 * (1 - amount))),
                title.point(lambda v: v * amount))
    return image


def pulse(base, phase, opacity=1.0):
    frame = base.copy()
    dots = Image.new("RGB", (96 * SCALE, 32 * SCALE))
    draw = ImageDraw.Draw(dots)
    for index in (-1, 0, 1):
        intensity = (.5 + .5 * math.cos(math.tau * (phase - index * .19))) ** 2
        x, y = (48 + 22 * index) * SCALE, 16 * SCALE
        r = round((3.4 + 1.6 * intensity) * SCALE)
        color = tuple(round(channel * opacity * (.28 + .72 * intensity))
                      for channel in (161, 251, 222))
        draw.ellipse((x - r, y - r, x + r, y + r), fill=color)
    frame.paste(dots.resize((96, 32), AA), (222, 373))
    return frame


def write_entry(archive, name, data):
    # A fixed timestamp and sorted insertion order keep identical builds stable.
    info = ZipInfo(name, (1980, 1, 1, 0, 0, 0))
    info.external_attr = 0o100644 << 16
    archive.writestr(info, data, compress_type=ZIP_STORED)


def build(output, preview=None):
    title = wordmark()
    settled = identity(1, title)
    output.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(output, "w", compression=ZIP_STORED) as archive:
        write_entry(archive, "desc.txt", DESC.encode("ascii"))
        for i in range(INTRO + LOOP):
            if i < INTRO:
                t = (i + 1) / INTRO
                base = identity(t, title) if t < .84 else settled
                frame = pulse(base, (i - INTRO) / LOOP, ease(t, .66, 1))
                path = f"part0/{i:04d}.png"
            else:
                frame = pulse(settled, (i - INTRO) / LOOP)
                path = f"part1/{i-INTRO:04d}.png"
            png = BytesIO()
            frame.save(png, format="PNG", compress_level=6)
            write_entry(archive, path, png.getvalue())
    if preview:
        preview.parent.mkdir(parents=True, exist_ok=True)
        pulse(settled, 0).save(preview, format="PNG")
    print(f"Boot animation: {INTRO + LOOP} frames at {FPS} fps, {output.stat().st_size} bytes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--preview", type=Path)
    args = parser.parse_args()
    if args.preview and args.preview.resolve() == args.output.resolve():
        parser.error("choose a separate path for the preview")
    build(args.output, args.preview)
