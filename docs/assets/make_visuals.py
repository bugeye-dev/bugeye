"""Builds docs/assets/screens.png from the iOS snapshot tests. Run: python3 docs/assets/make_visuals.py"""

from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parents[2]
SHOTS = ROOT / "ios/Tests/BugeyeTests/Snapshots/__Snapshots__"
OUT = ROOT / "docs/assets/screens.png"

SCREENS = ["ToolsSnapshotTests/hub", "NetworkSnapshotTests/networkList", "NetworkSnapshotTests/callDetail"]
THEMES = {"light": (255, 248, 241), "dark": (20, 17, 15)}

PHONE_H, RADIUS, BEZEL = 820, 44, 9
MARGIN, GAP, RADIUS_OUT = 84, 30, 36


def phone(path):
    shot = Image.open(path).convert("RGB")
    w = round(shot.width * PHONE_H / shot.height)
    shot = shot.resize((w, PHONE_H), Image.LANCZOS)
    W, H = w + 2 * BEZEL, PHONE_H + 2 * BEZEL
    frame = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    draw = ImageDraw.Draw(frame)
    draw.rounded_rectangle((0, 0, W - 1, H - 1), RADIUS + BEZEL, fill=(58, 54, 52, 255))
    draw.rounded_rectangle((1, 1, W - 2, H - 2), RADIUS + BEZEL - 1, fill=(18, 18, 24, 255))
    mask = Image.new("L", (w, PHONE_H), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, w - 1, PHONE_H - 1), RADIUS, fill=255)
    frame.paste(shot, (BEZEL, BEZEL), mask)
    return frame


def shadow(img, alpha, blur=26, dy=16):
    pad = blur * 2
    layer = Image.new("RGBA", (img.width + 2 * pad, img.height + 2 * pad), (0, 0, 0, 0))
    silhouette = img.split()[3].point(lambda v: alpha if v else 0)
    layer.paste((0, 0, 0, 255), (pad, pad + dy), silhouette)
    return layer.filter(ImageFilter.GaussianBlur(blur)), pad


def panel(theme):
    phones = [phone(SHOTS / f"{name}.{theme}.png") for name in SCREENS]
    pw, ph = phones[0].size
    W = 2 * MARGIN + 3 * pw + 2 * GAP
    H = 2 * MARGIN + ph
    img = Image.new("RGBA", (W, H), THEMES[theme] + (255,))
    for i, p in enumerate(phones):
        x, y = MARGIN + i * (pw + GAP), MARGIN
        s, pad = shadow(p, 60 if theme == "light" else 150)
        img.alpha_composite(s, (x - pad, y - pad))
        img.alpha_composite(p, (x, y))
    return img


def main():
    light, dark = panel("light"), panel("dark")
    out = Image.new("RGBA", (light.width + dark.width, light.height), (0, 0, 0, 0))
    out.paste(light, (0, 0))
    out.paste(dark, (light.width, 0))
    mask = Image.new("L", out.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, out.width - 1, out.height - 1), RADIUS_OUT, fill=255)
    out.putalpha(mask)
    out.save(OUT, optimize=True)
    print(f"{OUT.relative_to(ROOT)} {out.width}x{out.height}")


if __name__ == "__main__":
    main()
