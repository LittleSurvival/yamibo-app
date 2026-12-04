"""Compare screenshot samples with UIKit-reported safe-area boundaries in points."""
from pathlib import Path
from io import BytesIO
import json
import sys

from PIL import Image, ImageCms

directory = Path(sys.argv[1])
window = json.loads((directory / "window.json").read_text())
width, height, top, bottom = (window[k] for k in ("width", "height", "top", "bottom"))
assert 0 < top < height / 5 and 0 < bottom < height / 5, window
toolbar, panel = {
    "DEFAULT": ((78, 42, 27), (255, 243, 214)),
    "CLASSIC_BLACK": ((26, 26, 26), (18, 18, 18)),
}[directory.name]
checks = []


def open_image(name):
    image = Image.open(directory / (name + ".png")).convert("RGB")
    if image.info.get("icc_profile"):
        image = ImageCms.profileToProfile(image, BytesIO(image.info["icc_profile"]),
                                          ImageCms.createProfile("sRGB"), outputMode="RGB")
    assert abs(image.width / width - image.height / height) < 0.02
    return image


def distance(first, second):
    return max(abs(a - b) for a, b in zip(first, second))


def sample(image, name, y, expected):
    xs = [0.09, 0.13, 0.19, 0.23, 0.29, 0.67]
    colors = [image.getpixel((round(x * image.width), round(y * image.height / height))) for x in xs]
    hits = sum(distance(actual, expected) <= 5 for actual in colors)
    checks.append(dict(name=name, y=y, expected=expected, colors=colors, passed=hits >= 4))


def check_scrim(image, reader, name, y):
    points = [(round(x * image.width), round(y * image.height / height))
              for x in [0.09, 0.13, 0.19, 0.23, 0.29, 0.67]]
    colors = [image.getpixel(point) for point in points]
    expected = [tuple(round(value / 2) for value in reader.getpixel(point)) for point in points]
    hits = sum(distance(color, background) <= 5 and distance(color, panel) > 5
               for color, background in zip(colors, expected))
    checks.append(dict(name=name, y=y, expected=expected, colors=colors, passed=hits >= 4))


reader = open_image("reader")
fixture = (103, 138, 188)
grid = list(reader.resize((80, 80)).getdata())
blue = sum(distance(pixel, fixture) <= 5 for pixel in grid)
checks.append(dict(name="reader fixture visible", matched=blue, passed=blue > 120))

image = open_image("toolbar")
sample(image, "toolbar just above native bottom inset", height - bottom - 3, toolbar)
sample(image, "toolbar inside native bottom inset", height - bottom / 2, toolbar)
sample(image, "toolbar at screen edge", height - 2, toolbar)

image = open_image("catalog")
check_scrim(image, reader, "above panel", top - 3)
sample(image, "panel begins at safe top", top + 3, panel)
sample(image, "panel ends at safe bottom", height - bottom - 3, panel)
check_scrim(image, reader, "below panel", height - bottom + 3)

report = dict(window=window, checks=checks)
(directory / "pixels.json").write_text(json.dumps(report, indent=2))
print(json.dumps(report, indent=2))
if not all(item["passed"] for item in checks):
    raise SystemExit("Screenshot check failed")
