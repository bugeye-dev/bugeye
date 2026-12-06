#!/usr/bin/env python3
"""Reference for the Accent convention in spec/README.md; the shared vectors are checked against it."""
import math

SURFACE_RAISED = "#23232E"
CYAN = "#22D3EE"
STATUS = ["#6BD98D", "#E8C468", "#E87A7A"]
MIN_CONTRAST = 4.5
MIN_CHROMA = 0.04
HUE_CLASH = 22.0
LIFT_STEP = 0.01


def parse(hex_color):
    h = hex_color.lstrip("#")
    return tuple(int(h[i : i + 2], 16) for i in (0, 2, 4))


def to_hex(rgb):
    return "#%02X%02X%02X" % rgb


def _lin(c):
    c /= 255.0
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4


def _gamma(x):
    return 12.92 * x if x <= 0.0031308 else 1.055 * x ** (1 / 2.4) - 0.055


def luminance(rgb):
    r, g, b = (_lin(c) for c in rgb)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def contrast(a, b):
    la, lb = luminance(a), luminance(b)
    hi, lo = max(la, lb), min(la, lb)
    return (hi + 0.05) / (lo + 0.05)


def srgb_to_oklch(rgb):
    r, g, b = (_lin(c) for c in rgb)
    l = (0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b) ** (1 / 3)
    m = (0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b) ** (1 / 3)
    s = (0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b) ** (1 / 3)
    L = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
    a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
    bb = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
    return L, math.hypot(a, bb), math.degrees(math.atan2(bb, a)) % 360


def oklch_to_linear(L, C, h):
    a = C * math.cos(math.radians(h))
    b = C * math.sin(math.radians(h))
    l = (L + 0.3963377774 * a + 0.2158037573 * b) ** 3
    m = (L - 0.1055613458 * a - 0.0638541728 * b) ** 3
    s = (L - 0.0894841775 * a - 1.2914855480 * b) ** 3
    return (
        4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
        -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
        -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
    )


def in_gamut(lin):
    return all(-1e-6 <= c <= 1 + 1e-6 for c in lin)


def oklch_to_rgb(L, C, h):
    """sRGB for an OKLCH colour; when outside the gamut, chroma is reduced just enough to fit."""
    if not in_gamut(oklch_to_linear(L, C, h)):
        lo, hi = 0.0, C
        for _ in range(30):
            mid = (lo + hi) / 2
            if in_gamut(oklch_to_linear(L, mid, h)):
                lo = mid
            else:
                hi = mid
        C = lo
    lin = oklch_to_linear(L, C, h)
    return tuple(min(255, max(0, round(_gamma(min(1.0, max(0.0, c))) * 255))) for c in lin)


def hsl_hue(rgb):
    r, g, b = (c / 255.0 for c in rgb)
    mx, mn = max(r, g, b), min(r, g, b)
    d = mx - mn
    if d == 0:
        return 0.0
    if mx == r:
        h = ((g - b) / d) % 6
    elif mx == g:
        h = (b - r) / d + 2
    else:
        h = (r - g) / d + 4
    return h * 60.0


def hue_distance(a, b):
    d = abs(a - b) % 360
    return min(d, 360 - d)


def is_grey(rgb):
    return srgb_to_oklch(rgb)[1] < MIN_CHROMA


def clashes_with_status(rgb):
    h = hsl_hue(rgb)
    return any(hue_distance(h, hsl_hue(parse(s))) <= HUE_CLASH for s in STATUS)


def lift(rgb, surface=None):
    """Raises OKLCH lightness in steps of 0.01 until the colour has 4.5:1 on the surface."""
    surface = surface or parse(SURFACE_RAISED)
    if contrast(rgb, surface) >= MIN_CONTRAST:
        return rgb
    L, C, h = srgb_to_oklch(rgb)
    steps = 0
    while True:
        steps += 1
        cand = oklch_to_rgb(min(1.0, L + LIFT_STEP * steps), C, h)
        if contrast(cand, surface) >= MIN_CONTRAST or L + LIFT_STEP * steps >= 1.0:
            return cand


def on_accent(rgb):
    black, white = (0, 0, 0), (255, 255, 255)
    return black if contrast(rgb, black) >= contrast(rgb, white) else white


LIGHT_BACKGROUNDS = ["#FAF8F5", "#FFFFFF", "#ECE7F8", "#F1E5FF", "#FDE68A", "#DDF6EC", "#FBEAE9"]
DARK_BACKGROUNDS = ["#111017", "#1B1A23", "#262431", "#1F1C33"]
LIGHT_SURFACE = "#FFFFFF"
DARK_SURFACE = "#1B1A23"
SUBTLE_LIGHT_ALPHA = 0.12
SUBTLE_DARK_ALPHA = 0.16


def over(color, base, alpha):
    """color at the given opacity over base."""
    return tuple(round(c * alpha + b * (1 - alpha)) for c, b in zip(color, base))


def accent_text(rgb, dark):
    """Text and stroke colour for the accent: darkened (light) or lifted (dark) in OKLCH until 4.5:1 on every background it sits on."""
    if dark:
        backs = [parse(b) for b in DARK_BACKGROUNDS] + [over(rgb, parse(DARK_SURFACE), SUBTLE_DARK_ALPHA)]
    else:
        backs = [parse(b) for b in LIGHT_BACKGROUNDS] + [over(rgb, parse(LIGHT_SURFACE), SUBTLE_LIGHT_ALPHA)]
    sign = 1 if dark else -1

    def ok(c):
        return all(contrast(c, b) >= MIN_CONTRAST for b in backs)

    if ok(rgb):
        return rgb
    L, C, h = srgb_to_oklch(rgb)
    steps = 0
    while True:
        steps += 1
        target = L + sign * LIFT_STEP * steps
        cand = oklch_to_rgb(min(1.0, max(0.0, target)), C, h)
        if ok(cand) or target >= 1.0 or target <= 0.0:
            return cand


def resolve(source, color):
    """source is config, host or none; color is a #RRGGBB string or None. Returns (accent, onAccent, usedFallback)."""
    rgb = parse(color) if color else None
    fallback = False
    if source == "none" or rgb is None:
        rgb, fallback = parse(CYAN), True
    elif source == "host" and (is_grey(rgb) or clashes_with_status(rgb)):
        rgb, fallback = parse(CYAN), True
    rgb = lift(rgb)
    return to_hex(rgb), to_hex(on_accent(rgb)), fallback


def resolve_text(source, color):
    """Returns (accentTextLight, accentTextDark) for the resolved accent."""
    rgb = parse(resolve(source, color)[0])
    return to_hex(accent_text(rgb, False)), to_hex(accent_text(rgb, True))


if __name__ == "__main__":
    import sys

    print(*resolve(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else None))
