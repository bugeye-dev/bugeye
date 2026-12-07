#!/usr/bin/env python3
"""Cuts the filmed beats into docs/assets/demo.mp4, demo-poster.jpg and demo.gif.

Usage: edit.py CLIPS_DIR [--out DIR] [--only video|poster|gif] [--still T ...] [--beats a,b]
CLIPS_DIR is what record.sh wrote: <beat>.mp4, cues/<beat>.log, cues/<beat>.recstart and the theme stills.
--still writes PNG frames at canvas times, and --beats cuts a subset, for trying an edit quickly.
"""
import argparse
import os
import shutil
import subprocess
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", "..", ".."))
ASSETS = os.path.join(ROOT, "docs", "assets")
FONT = os.path.join(ROOT, "site", "assets", "Onest.ttf")
FFMPEG = os.environ.get("FFMPEG") or shutil.which("ffmpeg") or "/opt/homebrew/bin/ffmpeg"

W, H, FPS = 1920, 1080, 30
INK = (14, 14, 30)
MUTED = (107, 95, 85)
ORANGE = (251, 146, 60)
EYEBROW = (194, 65, 12)

# The phone. The recording is 1206 x 2622 px, 3 px to a point.
SOURCE_W, SOURCE_H, POINTS_W = 1206, 2622, 402
SCREEN_W = 432
ZMAX = 1.4  # the phone is drawn this much larger than at rest, so a push-in stays sharp
MW = round(SCREEN_W * ZMAX)
MH = round(MW * SOURCE_H / SOURCE_W)
PT = MW / POINTS_W  # master pixels per point
RIM = round(13 * ZMAX)
PHONE_CENTRE = (1330, 540)
TEXT_X = 230

TITLE, ENTER, XFADE, JOIN, OUTRO, END = 2.6, 1.1, 0.5, 0.3, 0.9, 3.4
CARD_JOIN = 0.12  # the montage cross-cuts faster than the other beats join
GIF_W, GIF_FPS = 960, 15
POSTER = ("network", 17.6)  # beat and clip second of the poster frame
THEME_MOVE, THEME_SCALE, THEME_GAP, THEME_Y = 1.0, 0.7, 440, 640

# The montage's cards, in the order shown: (from, to, label), each label under the beat's eyebrow.
MONTAGE = [
    (54.8, 56.6, "Force a timeout"),
    (3.3, 5.0, "Every analytics event"),
    (13.3, 14.7, "Edit stored preferences"),
    (23.3, 24.8, "Flip a feature flag"),
    (30.6, 32.0, "Open any deep link"),
    (71.4, 73.2, "Watch performance"),
]

# One entry per beat. Times are seconds after the beat's start cue. zoom: (time, zoom, focus x, focus y),
# focus in screen fractions; the camera eases between keys.
BEATS = [
    dict(clip="open", spans=[(0.9, 5.2)],
         eyebrow="Always one tap away", headline="Shake, tap,\nit's open.",
         sub="Right inside your app.\nNo desktop app."),
    dict(clip="network", spans=[(1.3, 5.9), (7.1, 9.0), (12.6, 21.7, 1.33)],
         zoom=[(8.0, 1.0, 0.5, 0.5), (9.0, 1.1, 0.5, 0.62), (12.6, 1.1, 0.5, 0.62), (14.4, 1.34, 0.5, 0.22)],
         eyebrow="Network", headline="Inspect any call.",
         sub="No proxy. No certificates."),
    dict(clip="mock", spans=[(0.4, 3.3), (3.6, 5.0), (9.7, 14.6, 1.6), (15.9, 16.8), (25.4, 28.4)],
         zoom=[(0.8, 1.34, 0.5, 0.22), (1.8, 1.0, 0.5, 0.5), (26.3, 1.0, 0.5, 0.5), (27.2, 1.22, 0.5, 0.1)],
         eyebrow="Mock rules", headline="Mock it. Test the\nerror state now.",
         sub="Change the status or body.\nThe app's next call gets it."),
    dict(clip="montage", eyebrow="Everything else you reach for", cards=MONTAGE),
    dict(clip="crash", spans=[(0.8, 3.3), (4.3, 5.9), (6.6, 9.6)],
         zoom=[(1.0, 1.22, 0.5, 0.1), (1.7, 1.0, 0.5, 0.5), (7.2, 1.0, 0.5, 0.5), (8.4, 1.16, 0.5, 0.3)],
         eyebrow="Activity", headline="Freezes and crashes,\nwith the stack.",
         sub="Uncaught exceptions and hangs,\nnext to your events and logs."),
    dict(clip="share", spans=[(0.8, 2.9), (4.6, 5.7), (6.9, 10.0)],
         eyebrow="Share", headline="QA sends one file.\nYou get everything.",
         sub="Network, events, crashes\nand a screenshot."),
    dict(shots=["theme-8B5CF6-light.png", "theme-FB923C-dark.png", "theme-22D3EE-light.png"], hold=3.2,
         clip="theme", eyebrow="Made to fit", headline="Looks at home in your app.",
         sub="It takes your app's accent colour, in light and dark."),
]


# The README GIF: the mock beat, then three of the montage's cards.
GIF_BEATS = [
    BEATS[2],
    dict(BEATS[3], cards=[MONTAGE[1], MONTAGE[2], MONTAGE[3]]),
]


def ease(x):
    x = min(1.0, max(0.0, x))
    return x * x * (3 - 2 * x)


def ease_out(x):
    x = min(1.0, max(0.0, x))
    return 1 - (1 - x) ** 3


# ---------- Text ----------

def font(size, weight):
    f = ImageFont.truetype(FONT, size)
    f.set_variation_by_axes([weight])
    return f


def line_width(f, s, track):
    return f.getlength(s) + track * max(0, len(s) - 1)


def draw_line(draw, x, y, s, f, fill, track=0.0, align="left"):
    """Draws one line on its baseline, keeping kerning and adding tracking."""
    if align == "center":
        x -= line_width(f, s, track) / 2
    for i, ch in enumerate(s):
        draw.text((x, y), ch, font=f, fill=fill, anchor="ls")
        if i + 1 < len(s):
            x += f.getlength(s[i:i + 2]) - f.getlength(s[i + 1]) + track


class Layer:
    """Text drawn at 2x and scaled down, with its position on the canvas."""

    def __init__(self, box):
        self.box = box  # x, y, w, h on the canvas
        self.image = Image.new("RGBA", (box[2] * 2, box[3] * 2), (0, 0, 0, 0))
        self.draw = ImageDraw.Draw(self.image)

    def done(self):
        self.image = self.image.resize((self.box[2], self.box[3]), Image.LANCZOS)
        return self

    def paste(self, canvas, alpha, dy=0.0):
        if alpha <= 0.001:
            return
        image = self.image
        if alpha < 0.999:
            image = image.copy()
            image.putalpha(image.getchannel("A").point(lambda a: int(a * alpha)))
        canvas.alpha_composite(image, (self.box[0], int(round(self.box[1] + dy))))


def caption(beat):
    layer = Layer((TEXT_X - 10, 250, 900, 580))
    s, d = 2, layer.draw
    x = 10 * s
    eyebrow, headline, sub = font(30 * s, 600), font(76 * s, 700), font(30 * s, 400)
    lines = beat["headline"].split("\n")
    subs = beat["sub"].split("\n")
    block = 30 + 34 + len(lines) * 84 + 18 + len(subs) * 42
    y = (290 - block / 2) * s + 30 * s
    draw_line(d, x, y, beat["eyebrow"], eyebrow, EYEBROW, track=0.2 * s)
    y += 34 * s
    for line in lines:
        y += 84 * s
        draw_line(d, x, y - 10 * s, line, headline, INK, track=-1.6 * s)
    y += 18 * s
    for line in subs:
        y += 42 * s
        draw_line(d, x, y, line, sub, MUTED, track=0)
    return layer.done()


def montage_captions(beat):
    """The montage's eyebrow, and a label per card that swaps beneath it."""
    s = 2
    y = (290 - 148 / 2) * s + 30 * s
    eyebrow = Layer((TEXT_X - 10, 250, 900, 580))
    draw_line(eyebrow.draw, 10 * s, y, beat["eyebrow"], font(30 * s, 600), EYEBROW, track=0.2 * s)
    labels = []
    for _, _, text in beat["cards"]:
        label = Layer((TEXT_X - 10, 250, 900, 580))
        draw_line(label.draw, 10 * s, y + 108 * s, text, font(68 * s, 700), INK, track=-1.4 * s)
        labels.append(label.done())
    return eyebrow.done(), labels


def caption_centred(beat):
    """The theme beat's caption, above its three phones."""
    layer = Layer((0, 60, W, 220))
    s, d = 2, layer.draw
    draw_line(d, W / 2 * s, 62 * s, beat["eyebrow"], font(30 * s, 600), EYEBROW, track=0.2 * s, align="center")
    draw_line(d, W / 2 * s, 138 * s, beat["headline"], font(68 * s, 700), INK, track=-1.4 * s, align="center")
    draw_line(d, W / 2 * s, 190 * s, beat["sub"], font(30 * s, 400), MUTED, align="center")
    return layer.done()


def wordmark(draw, cx, baseline, size, s):
    """The site's mark: an orange dot, then Bugeye."""
    f = font(size * s, 600)
    width = line_width(f, "Bugeye", -0.01 * size * s)
    dot = size * 0.52 * s
    gap = size * 0.36 * s
    left = cx - (dot + gap + width) / 2
    mid = baseline - size * 0.36 * s
    draw.ellipse((left, mid - dot / 2, left + dot, mid + dot / 2), fill=ORANGE)
    draw_line(draw, left + dot + gap, baseline, "Bugeye", f, INK, track=-0.01 * size * s)


def byline(draw, cx, baseline, size, s):
    """The mark's dot and name, then what Bugeye is, on one line."""
    name, rest = font(size * s, 600), font(size * s, 500)
    tail = "  ·  in-app devtools for iOS and Android"
    dot, gap = size * 0.52 * s, size * 0.36 * s
    name_w = line_width(name, "Bugeye", -0.01 * size * s)
    left = cx - (dot + gap + name_w + line_width(rest, tail, 0)) / 2
    mid = baseline - size * 0.36 * s
    draw.ellipse((left, mid - dot / 2, left + dot, mid + dot / 2), fill=ORANGE)
    draw_line(draw, left + dot + gap, baseline, "Bugeye", name, INK, track=-0.01 * size * s)
    draw_line(draw, left + dot + gap + name_w, baseline, tail, rest, MUTED)


def title_card():
    layer = Layer((0, 0, W, H))
    s, d = 2, layer.draw
    f = font(104 * s, 700)
    draw_line(d, W / 2 * s, 478 * s, "Debug it on the phone", f, INK, track=-2.6 * s, align="center")
    draw_line(d, W / 2 * s, 594 * s, "it broke on.", f, INK, track=-2.6 * s, align="center")
    byline(d, W / 2 * s, 700 * s, 34, s)
    return layer.done()


def end_card():
    layer = Layer((0, 0, W, H))
    s, d = 2, layer.draw
    wordmark(d, W / 2 * s, 366 * s, 54, s)
    draw_line(d, W / 2 * s, 514 * s, "Devtools that live inside your app.", font(88 * s, 700), INK,
              track=-2.1 * s, align="center")
    lead, url = "Add it to your debug build  →  ", "github.com/bugeye-dev/bugeye"
    lf, uf = font(34 * s, 500), font(34 * s, 600)
    lead_w, width = line_width(lf, lead, 0), line_width(lf, lead, 0) + line_width(uf, url, 0)
    left = W / 2 * s - width / 2
    pill = (left - 36 * s, 600 * s, left + width + 36 * s, 676 * s)
    d.rounded_rectangle(pill, radius=38 * s, fill=INK)
    draw_line(d, left, 650 * s, lead, lf, (214, 204, 194))
    draw_line(d, left + lead_w, 650 * s, url, uf, (255, 248, 241))
    hint = "iOS  ·  Android  ·  SwiftPM  ·  Gradle"
    draw_line(d, W / 2 * s, 756 * s, hint, font(28 * s, 500), MUTED, track=0.3 * s, align="center")
    return layer.done()


# ---------- Background and phone ----------

def background():
    x = np.linspace(0, 1, W, dtype=np.float32)[None, :, None]
    y = np.linspace(0, 1, H, dtype=np.float32)[:, None, None]
    cream = np.array([255, 247, 238], np.float32)
    peach = np.array([249, 192, 143], np.float32)
    t = np.clip((x - 0.12) / 0.88, 0, 1) ** 1.35 * (0.9 + 0.1 * y)
    image = cream + (peach - cream) * t
    image += np.random.default_rng(7).normal(0, 0.9, (H, W, 1)).astype(np.float32)
    return Image.fromarray(np.clip(image + 0.5, 0, 255).astype(np.uint8)).convert("RGBA")


def rounded_mask(size, radius, scale=4):
    big = Image.new("L", (size[0] * scale, size[1] * scale), 0)
    ImageDraw.Draw(big).rounded_rectangle((0, 0, big.width - 1, big.height - 1), radius=radius * scale, fill=255)
    return big.resize(size, Image.LANCZOS)


class Phone:
    def __init__(self):
        self.radius = round(62 * PT)
        self.size = (MW + 2 * RIM, MH + 2 * RIM)
        outer = rounded_mask(self.size, self.radius + RIM)
        band = rounded_mask((self.size[0] - 4, self.size[1] - 4), self.radius + RIM - 2)
        body = Image.new("RGBA", self.size, (0, 0, 0, 0))
        body.paste((58, 56, 64, 255), (0, 0), outer)
        body.paste((10, 10, 14, 255), (2, 2), band)
        self.body = body
        self.screen_mask = rounded_mask((MW, MH), self.radius)
        island = Image.new("RGBA", self.size, (0, 0, 0, 0))
        iw, ih, top = 124 * PT, 36 * PT, 11 * PT
        ImageDraw.Draw(island).rounded_rectangle(
            (self.size[0] / 2 - iw / 2, RIM + top, self.size[0] / 2 + iw / 2, RIM + top + ih),
            radius=ih / 2, fill=(0, 0, 0, 255))
        self.island = island
        pad = 160
        shadow = Image.new("L", (self.size[0] + 2 * pad, self.size[1] + 2 * pad), 0)
        shadow.paste(Image.new("L", self.size, 255), (pad, pad), outer)
        soft = shadow.filter(ImageFilter.GaussianBlur(48)).point(lambda a: int(a * 0.34))
        tight = shadow.filter(ImageFilter.GaussianBlur(12)).point(lambda a: int(a * 0.16))
        self.shadows = [(soft, 40), (tight, 10)]
        self.pad = pad

    def compose(self, screen):
        phone = self.body.copy()
        phone.paste(screen, (RIM, RIM), self.screen_mask)
        phone.alpha_composite(self.island)
        return phone

    def place(self, canvas, phone, centre, zoom, alpha=1.0):
        scale = zoom / ZMAX
        size = (round(self.size[0] * scale), round(self.size[1] * scale))
        image = phone.resize(size, Image.LANCZOS) if scale < 0.999 else phone
        for shadow, offset in self.shadows:
            ssize = (round(shadow.width * scale), round(shadow.height * scale))
            s = shadow.resize(ssize, Image.BILINEAR)
            if alpha < 0.999:
                s = s.point(lambda a: int(a * alpha))
            tint = Image.new("RGBA", ssize, (96, 48, 16, 255))
            tint.putalpha(s)
            canvas.alpha_composite(tint, (round(centre[0] - ssize[0] / 2),
                                          round(centre[1] - ssize[1] / 2 + offset * zoom)))
        if alpha < 0.999:
            image = image.copy()
            image.putalpha(image.getchannel("A").point(lambda a: int(a * alpha)))
        canvas.alpha_composite(image, (round(centre[0] - size[0] / 2), round(centre[1] - size[1] / 2)))


# ---------- Clips ----------

class Recording:
    """One beat's recording and its cues: where the beat starts in the file, and every tap."""

    def __init__(self, folder, name):
        self.path = os.path.join(folder, f"{name}.mp4")
        cues = os.path.join(folder, "cues")
        recstart = float(open(os.path.join(cues, f"{name}.recstart")).read())
        events = [line.split() for line in open(os.path.join(cues, f"{name}.log"))]
        start = next(float(e[0]) for e in events if e[1] == "start")
        self.offset = start - recstart
        self.taps = [(float(e[0]) - start, float(e[2]), float(e[3])) for e in events if e[1] == "tap"]
        # A drag is a touch that travels: (start time, x0, y0, x1, y1, seconds).
        self.drags = [(float(e[0]) - start, *map(float, e[2:7])) for e in events if e[1] == "drag"]
        self.length = next(float(e[0]) for e in events if e[1] == "end") - start


class Reader:
    """Frames of one recording from a given time on, read in order at the master screen size."""

    def __init__(self, recording, first, speed=1.0):
        self.recording, self.first, self.speed = recording, first, speed
        self.pipe, self.index, self.frame = None, -1, None

    def at(self, t):
        if self.pipe is None:
            cmd = [FFMPEG, "-v", "quiet", "-ss", f"{max(0.0, self.recording.offset + self.first):.3f}",
                   "-i", self.recording.path,
                   "-vf", f"setpts=PTS/{self.speed},fps={FPS},scale={MW}:{MH}:flags=lanczos",
                   "-f", "rawvideo", "-pix_fmt", "rgb24", "-"]
            self.pipe = subprocess.Popen(cmd, stdout=subprocess.PIPE)
        want = round((t - self.first) / self.speed * FPS)
        while self.index < want:
            data = self.pipe.stdout.read(MW * MH * 3)
            if len(data) < MW * MH * 3:
                break
            self.frame = Image.frombytes("RGB", (MW, MH), data)
            self.index += 1
        return self.frame

    def close(self):
        if self.pipe:
            self.pipe.stdout.close()
            self.pipe.kill()
            self.pipe = None


def touch_points(recording, t):
    """Where a finger is at clip time t, with how visible its disc is and how large."""
    points = []
    for at, x, y in recording.taps:
        dt = t - at
        if not -0.12 <= dt <= 0.6:
            continue
        if dt < 0:
            k = ease((dt + 0.12) / 0.12)
            points.append((x, y, k, 1.12 - 0.12 * k))
        elif dt < 0.22:
            points.append((x, y, 1.0, 1.0))
        else:
            k = ease((dt - 0.22) / 0.38)
            points.append((x, y, 1 - k, 1 + 0.35 * k))
    for at, x0, y0, x1, y1, seconds in recording.drags:
        dt = t - at
        if not -0.12 <= dt <= seconds + 0.45:
            continue
        k = ease((dt - 0.15) / max(0.01, seconds - 0.3))
        alpha = ease((dt + 0.12) / 0.12) * (1 - ease((dt - seconds) / 0.45))
        points.append((x0 + (x1 - x0) * k, y0 + (y1 - y0) * k, alpha, 1.0))
    return points


def draw_touches(screen, recording, t):
    """A soft disc where a finger is, as the simulator records none."""
    points = touch_points(recording, t)
    if not points:
        return screen
    overlay = Image.new("RGBA", (MW * 2, MH * 2), (0, 0, 0, 0))
    draw = ImageDraw.Draw(overlay)
    for x, y, alpha, grow in points:
        r = 22 * PT * grow * 2
        cx, cy = x * PT * 2, y * PT * 2
        draw.ellipse((cx - r, cy - r, cx + r, cy + r), fill=(14, 14, 30, int(46 * alpha)),
                     outline=(255, 255, 255, int(200 * alpha)), width=round(3 * PT))
    base = screen.convert("RGBA")
    base.alpha_composite(overlay.resize((MW, MH), Image.LANCZOS))
    return base.convert("RGB")


# ---------- Timeline ----------

class Cut:
    def __init__(self, beats, folder, title=TITLE, end=END):
        self.phone = Phone()
        self.beats = [dict(b) for b in beats]
        self.title_time = title
        t = title + ENTER * 0.35
        self.theme = None
        for b in self.beats:
            if b.get("shots"):
                self.theme = b
                b["at"], b["length"] = t, b["hold"]
                b["caption"] = caption_centred(b)
                b["phones"] = [self.shot(os.path.join(folder, name)) for name in b["shots"]]
                t += b["length"]
                continue
            b["recording"] = Recording(folder, b["clip"])
            if b.get("cards"):
                b["spans"] = [(a, z) for a, z, _ in b["cards"]]
                b["caption"], b["labels"] = montage_captions(b)
            else:
                b["caption"] = caption(b)
            b["join"] = CARD_JOIN if b.get("cards") else JOIN
            # A span is (from, to) in clip seconds, optionally with a speed to tighten slow stretches.
            b["spans"] = [tuple(span) + (1.0,) * (3 - len(span)) for span in b["spans"]]
            b["readers"] = [Reader(b["recording"], span[0], span[2]) for span in b["spans"]]
            local, starts = 0.0, []
            for a, z, speed in b["spans"]:
                starts.append(local)
                local += (z - a) / speed - b["join"]
            b["starts"] = starts
            b["length"] = local + b["join"]
            b["at"] = t
            t += b["length"] - XFADE
        self.outro = t + XFADE
        self.duration = self.outro + OUTRO + end
        self.background = background()
        self.title = title_card()
        self.end = end_card()
        self.videos = [b for b in self.beats if not b.get("shots")]

    def camera(self, b, c):
        keys = b.get("zoom")
        if not keys:
            return 1.0, (0.5, 0.5)
        if c <= keys[0][0]:
            return keys[0][1], keys[0][2:]
        for k0, k1 in zip(keys, keys[1:]):
            if c <= k1[0]:
                e = ease((c - k0[0]) / (k1[0] - k0[0]))
                return (k0[1] + (k1[1] - k0[1]) * e,
                        (k0[2] + (k1[2] - k0[2]) * e, k0[3] + (k1[3] - k0[3]) * e))
        return keys[-1][1], keys[-1][2:]

    def screen(self, b, t):
        """The beat's screen at canvas time t, dissolving across its joins, and the clip time shown."""
        local = min(max(0.0, t - b["at"]), b["length"] - 1e-3)
        shown, clip_t = None, 0.0
        for (a, z, speed), start, reader in zip(b["spans"], b["starts"], b["readers"]):
            if start <= local < start + (z - a) / speed:
                c = a + (local - start) * speed
                frame = draw_touches(reader.at(c), b["recording"], c)
                if shown is None:
                    shown = frame
                else:
                    shown = Image.blend(shown, frame, ease((local - start) / b["join"]))
                clip_t = c
        return shown, clip_t

    def time_of(self, clip, c):
        """Canvas time at which a beat shows clip second c."""
        b = next(b for b in self.videos if b["clip"] == clip)
        for (a, z, speed), start in zip(b["spans"], b["starts"]):
            if a <= c <= z:
                return b["at"] + start + (c - a) / speed
        raise ValueError(f"{clip} does not show {c}")

    def shot(self, path):
        """A still of the tools, composed into the phone once."""
        screen = Image.open(path).convert("RGB").resize((MW, MH), Image.LANCZOS)
        return self.phone.compose(screen)

    def single(self, t):
        """The one phone of the video beats: its composed image, centre and zoom."""
        live = [b for b in self.videos if b["at"] - 1e-6 <= t < b["at"] + b["length"]]
        if not live:
            live = [self.videos[0] if t < self.videos[0]["at"] else self.videos[-1]]
        frames = [self.screen(b, t) for b in live]
        screen, c = frames[-1]
        b = live[-1]
        if len(live) > 1:
            mix = ease((t - b["at"]) / XFADE)
            screen = Image.blend(frames[0][0], screen, mix)
            z0, f0 = self.camera(live[0], frames[0][1])
            z1, f1 = self.camera(b, c)
            zoom = z0 + (z1 - z0) * mix
            focus = (f0[0] + (f1[0] - f0[0]) * mix, f0[1] + (f1[1] - f0[1]) * mix)
        else:
            zoom, focus = self.camera(b, c)
        # The focus point keeps its place on the canvas while the phone grows around it.
        fx = PHONE_CENTRE[0] + (focus[0] - 0.5) * SCREEN_W
        fy = PHONE_CENTRE[1] + (focus[1] - 0.5) * SCREEN_W * SOURCE_H / SOURCE_W
        centre = (fx + (PHONE_CENTRE[0] - fx) * zoom, fy + (PHONE_CENTRE[1] - fy) * zoom)
        return screen, centre, zoom

    def render(self, t):
        canvas = self.background.copy()
        title = self.title_time
        # The title clears before the phone rises into its space.
        if t < title + 0.2:
            k = ease((t - title + 0.3) / 0.5)
            self.title.paste(canvas, ease(t / 0.5) * (1 - k), dy=-30 * k)
        leave = ease((t - self.outro) / OUTRO) if t > self.outro else 0.0
        if title <= t and leave < 1:
            enter = ease_out((t - title - 0.1) / ENTER)
            screen, centre, zoom = self.single(t)
            theme = self.theme
            if theme and t >= theme["at"]:
                # The phone settles in the middle, then the other two fan out from behind it.
                k = ease((t - theme["at"]) / (THEME_MOVE * 0.7))
                fan = ease((t - theme["at"] - THEME_MOVE * 0.45) / (THEME_MOVE * 0.7))
                slots = [(W / 2 + dx, THEME_Y) for dx in (-THEME_GAP, 0, THEME_GAP)]
                for phone, slot in ((theme["phones"][0], slots[0]), (theme["phones"][2], slots[2])):
                    x = slots[1][0] + (slot[0] - slots[1][0]) * fan
                    self.phone.place(canvas, phone, (x, slot[1] + leave * 50), THEME_SCALE,
                                     alpha=min(1.0, fan * 4) * (1 - leave))
                main = Image.blend(self.phone.compose(screen), theme["phones"][1],
                                   ease((t - theme["at"]) / (THEME_MOVE * 0.5)))
                centre = (centre[0] + (slots[1][0] - centre[0]) * k, centre[1] + (slots[1][1] - centre[1]) * k)
                zoom = zoom + (THEME_SCALE - zoom) * k
                self.phone.place(canvas, main, (centre[0], centre[1] + leave * 50), zoom, alpha=1 - leave)
            else:
                centre = (centre[0], centre[1] + (1 - enter) * 760 + leave * 60)
                self.phone.place(canvas, self.phone.compose(screen), centre, zoom,
                                 alpha=min(1.0, enter * 1.6) * (1 - leave))
        for b in self.beats:
            local = t - b["at"]
            if -0.1 < local < b["length"] + 1:
                # One caption at a time: the old one is gone before the new one arrives.
                delay = 0.25 if b is self.beats[0] else (0.35 if b is self.theme else 0.18)
                fade_in = ease((local - delay) / 0.5)
                fade_out = 1 - ease((local - (b["length"] - XFADE - 0.2)) / 0.3)
                if b is self.beats[-1]:
                    fade_out = 1 - ease((t - self.outro) / 0.5)
                elif b is self.videos[-1] and self.theme:
                    fade_out = 1 - ease((t - self.theme["at"]) / 0.35)
                b["caption"].paste(canvas, min(fade_in, fade_out), dy=14 * (1 - fade_in))
                for i, (label, start) in enumerate(zip(b.get("labels", []), b.get("starts", []))):
                    # Each card's label swaps in as its screen cuts in; the first arrives with the eyebrow.
                    a, z, speed = b["spans"][i]
                    shown_in = fade_in if i == 0 else ease((local - start - 0.02) / 0.16)
                    end = start + (z - a) / speed - b["join"]
                    shown_out = fade_out if i == len(b["labels"]) - 1 else 1 - ease((local - end + 0.08) / 0.1)
                    label.paste(canvas, min(shown_in, shown_out, fade_out), dy=10 * (1 - shown_in))
        if t > self.outro + OUTRO * 0.5:
            k = ease((t - self.outro - OUTRO * 0.5) / 0.7)
            self.end.paste(canvas, k, dy=18 * (1 - k))
        return canvas.convert("RGB")

    def close(self):
        for b in self.videos:
            for reader in b["readers"]:
                reader.close()


def encode(cut, path, crf):
    cmd = [FFMPEG, "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}", "-r", str(FPS),
           "-i", "-", "-vf", "scale=out_color_matrix=bt709:out_range=tv,format=yuv420p",
           "-c:v", "libx264", "-preset", "slow", "-crf", str(crf), "-tune", "animation",
           "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709",
           "-movflags", "+faststart", "-an", path]
    pipe = subprocess.Popen(cmd, stdin=subprocess.PIPE)
    frames = int(round(cut.duration * FPS))
    for n in range(frames):
        pipe.stdin.write(cut.render(n / FPS).tobytes())
        if n % 150 == 0:
            print(f"  {n / FPS:5.1f} / {cut.duration:.1f} s", file=sys.stderr)
    pipe.stdin.close()
    pipe.wait()
    cut.close()


def gif(mp4, path):
    """A palette per clip with ordered dithering, so the flat UI stays crisp and the gradient doesn't crawl."""
    graph = (f"fps={GIF_FPS},scale={GIF_W}:-1:flags=lanczos,split[a][b];"
             "[a]palettegen=max_colors=160:stats_mode=full[p];"
             "[b][p]paletteuse=dither=bayer:bayer_scale=5:diff_mode=rectangle")
    subprocess.run([FFMPEG, "-v", "error", "-y", "-i", mp4, "-filter_complex", graph, path], check=True)


def sheet(mp4, path, duration):
    """Frames every 2 s, four across, for judging the pacing at a glance."""
    rows = -(-int(duration / 2 + 0.999) // 4)
    subprocess.run([FFMPEG, "-v", "error", "-y", "-i", mp4, "-vf", f"fps=1/2,scale=384:-1,tile=4x{rows}:padding=4",
                    "-frames:v", "1", path], check=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("clips")
    parser.add_argument("--out", default=ASSETS)
    parser.add_argument("--only", choices=["video", "poster", "gif"])
    parser.add_argument("--still", type=float, nargs="*", help="write PNG stills at these times instead")
    parser.add_argument("--beats", help="comma-separated subset, for trying an edit")
    parser.add_argument("--crf", type=int, default=24)
    args = parser.parse_args()
    beats = [b for b in BEATS if not args.beats or b["clip"] in args.beats.split(",")]
    if args.still:
        for t in args.still:
            cut = Cut(beats, args.clips)
            cut.render(t).save(os.path.join(args.out, f"still-{t:05.2f}.png"))
            cut.close()
        return
    if args.only in (None, "video"):
        cut = Cut(beats, args.clips)
        print(f"Video: {cut.duration:.1f} s", file=sys.stderr)
        encode(cut, os.path.join(args.out, "demo.mp4"), args.crf)
        sheet(os.path.join(args.out, "demo.mp4"), os.path.join(args.clips, "contact-sheet.png"), cut.duration)
    if args.only in (None, "poster"):
        cut = Cut(beats, args.clips)
        cut.render(cut.time_of(*POSTER)).save(os.path.join(args.out, "demo-poster.jpg"), quality=86, optimize=True,
                                    progressive=True)
        cut.close()
    if args.only in (None, "gif"):
        cut = Cut(GIF_BEATS, args.clips, title=1.3, end=2.2)
        print(f"GIF: {cut.duration:.1f} s", file=sys.stderr)
        temp = os.path.join(args.clips, "gif-cut.mp4")
        encode(cut, temp, 12)
        gif(temp, os.path.join(args.out, "demo.gif"))


if __name__ == "__main__":
    main()
