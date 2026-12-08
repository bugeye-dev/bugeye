#!/usr/bin/env python3
"""Cuts the Android recording into docs/assets/demo-android.mp4, demo-android-poster.jpg and demo-android.gif.

Usage: edit-android.py RAW_MP4 [--out DIR] [--only video|poster|gif] [--still T ...]
RAW_MP4 is what record-android.sh wrote. It reuses the iOS edit's background, type and cards.
"""
import argparse
import glob
import importlib.util
import os
import shutil
import subprocess
import sys
import tempfile

from PIL import Image, ImageDraw, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("ios_edit", os.path.join(HERE, "edit.py"))
ios = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ios)
W, H, FPS, ease, ease_out = ios.W, ios.H, ios.FPS, ios.ease, ios.ease_out

SCREEN = (432, 960)  # the phone's screen on the canvas, 9:20 like the emulator
RIM, RADIUS = 12, 28
CENTRE = (1330, 540)
TITLE, ENTER, OUTRO, END, JOIN = 2.0, 1.0, 0.8, 2.8, 0.14

# (first raw second, last raw second, speed, beat): the slow stretches of the take play faster.
SEGMENTS = [
    (1.0, 4.2, 1.0, "open"),
    (4.2, 8.0, 1.8, "network"), (8.0, 11.3, 1.5, "network"), (11.3, 15.4, 1.4, "network"),
    (15.4, 16.8, 1.0, "mock"), (16.8, 21.2, 2.4, "mock"), (21.2, 25.4, 1.5, "mock"), (34.5, 40.2, 1.2, "mock"),
    (40.3, 44.6, 1.5, "share"), (44.8, 47.4, 1.5, "share"), (47.4, 51.8, 1.6, "share"), (51.8, 54.8, 1.0, "share"),
]
BEATS = {
    "open": dict(eyebrow="Always one tap away", headline="Shake, tap,\nit's open.",
                 sub="Right inside your app.\nNo desktop app."),
    "network": dict(eyebrow="Network", headline="Inspect any call.", sub="No proxy. No certificates."),
    "mock": dict(eyebrow="Mock rules", headline="Mock it. Test the\nerror state now.",
                 sub="Change the status or body.\nThe app's next call gets it."),
    "share": dict(eyebrow="Share", headline="QA sends one file.\nYou get everything.",
                  sub="Network, events, crashes\nand a screenshot."),
}
POSTER_AT = 9.0  # output seconds after the title


class Frames:
    def __init__(self, raw):
        self.dir = tempfile.mkdtemp(prefix="bugeye-android-")
        subprocess.run([ios.FFMPEG, "-v", "error", "-i", raw, "-vf",
                        f"fps={FPS},scale={SCREEN[0]}:{SCREEN[1]}:flags=lanczos", os.path.join(self.dir, "%05d.png")],
                       check=True)
        self.count = len(glob.glob(os.path.join(self.dir, "*.png")))
        self.last = (None, None)

    def at(self, t):
        n = min(self.count, max(1, int(round(t * FPS)) + 1))
        if self.last[0] != n:
            self.last = (n, Image.open(os.path.join(self.dir, f"{n:05d}.png")).convert("RGB"))
        return self.last[1]

    def close(self):
        shutil.rmtree(self.dir, ignore_errors=True)


class Phone:
    def __init__(self):
        self.size = (SCREEN[0] + 2 * RIM, SCREEN[1] + 2 * RIM)
        outer = ios.rounded_mask(self.size, RADIUS + RIM)
        band = ios.rounded_mask((self.size[0] - 4, self.size[1] - 4), RADIUS + RIM - 2)
        body = Image.new("RGBA", self.size, (0, 0, 0, 0))
        body.paste((58, 56, 64, 255), (0, 0), outer)
        body.paste((10, 10, 14, 255), (2, 2), band)
        self.body = body
        self.mask = ios.rounded_mask(SCREEN, RADIUS)
        hole = Image.new("RGBA", self.size, (0, 0, 0, 0))
        cx, cy, r = self.size[0] / 2, RIM + 17, 8
        ImageDraw.Draw(hole).ellipse((cx - r, cy - r, cx + r, cy + r), fill=(0, 0, 0, 255))
        self.hole = hole
        pad = 160
        shadow = Image.new("L", (self.size[0] + 2 * pad, self.size[1] + 2 * pad), 0)
        shadow.paste(Image.new("L", self.size, 255), (pad, pad), outer)
        self.shadows = [(shadow.filter(ImageFilter.GaussianBlur(48)).point(lambda a: int(a * 0.34)), 40),
                        (shadow.filter(ImageFilter.GaussianBlur(12)).point(lambda a: int(a * 0.16)), 10)]

    def place(self, canvas, screen, centre, alpha=1.0):
        phone = self.body.copy()
        phone.paste(screen, (RIM, RIM), self.mask)
        phone.alpha_composite(self.hole)
        for shadow, offset in self.shadows:
            s = shadow.point(lambda a: int(a * alpha)) if alpha < 0.999 else shadow
            tint = Image.new("RGBA", shadow.size, (96, 48, 16, 255))
            tint.putalpha(s)
            canvas.alpha_composite(tint, (round(centre[0] - shadow.width / 2), round(centre[1] - shadow.height / 2 + offset)))
        if alpha < 0.999:
            phone.putalpha(phone.getchannel("A").point(lambda a: int(a * alpha)))
        canvas.alpha_composite(phone, (round(centre[0] - self.size[0] / 2), round(centre[1] - self.size[1] / 2)))


class Cut:
    def __init__(self, raw):
        self.frames = Frames(raw)
        self.phone = Phone()
        self.background = ios.background()
        self.title = ios.title_card()
        self.end = ios.end_card()
        self.captions = {k: ios.caption(v) for k, v in BEATS.items()}
        t = TITLE + ENTER * 0.35
        self.timeline, self.beats = [], {}
        for a, z, speed, beat in SEGMENTS:
            length = (z - a) / speed
            self.timeline.append((t, a, z, speed, beat))
            first, last = self.beats.get(beat, (t, t))
            self.beats[beat] = (first, t + length)
            t += length - JOIN
        self.outro = t + JOIN
        self.duration = self.outro + OUTRO + END

    def screen(self, t):
        for i, (at, a, z, speed, beat) in enumerate(self.timeline):
            nxt = self.timeline[i + 1][0] if i + 1 < len(self.timeline) else 1e9
            if t < nxt or i == len(self.timeline) - 1:
                c = min(z, a + max(0.0, t - at) * speed)
                frame = self.frames.at(c)
                if i > 0 and t - at < JOIN:
                    pa, pz = self.timeline[i - 1][1:3]
                    frame = Image.blend(self.frames.at(pz), frame, ease((t - at) / JOIN))
                return frame
        return self.frames.at(0)

    def render(self, t):
        canvas = self.background.copy()
        if t < TITLE + 0.2:
            k = ease((t - TITLE + 0.3) / 0.5)
            self.title.paste(canvas, ease(t / 0.5) * (1 - k), dy=-30 * k)
        leave = ease((t - self.outro) / OUTRO) if t > self.outro else 0.0
        if TITLE <= t and leave < 1:
            enter = ease_out((t - TITLE - 0.1) / ENTER)
            centre = (CENTRE[0], CENTRE[1] + (1 - enter) * 760 + leave * 60)
            self.phone.place(canvas, self.screen(t), centre, alpha=min(1.0, enter * 1.6) * (1 - leave))
        for beat, (start, stop) in self.beats.items():
            local = t - start
            if -0.1 < local < stop - start + 1:
                fade_in = ease((local - 0.18) / 0.5)
                fade_out = 1 - ease((local - (stop - start - 0.5)) / 0.3)
                if beat == "share":
                    fade_out = 1 - ease((t - self.outro) / 0.5)
                self.captions[beat].paste(canvas, min(fade_in, fade_out), dy=14 * (1 - fade_in))
        if t > self.outro + OUTRO * 0.5:
            k = ease((t - self.outro - OUTRO * 0.5) / 0.7)
            self.end.paste(canvas, k, dy=18 * (1 - k))
        return canvas.convert("RGB")

    def close(self):
        self.frames.close()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("raw")
    parser.add_argument("--out", default=ios.ASSETS)
    parser.add_argument("--only", choices=["video", "poster", "gif"])
    parser.add_argument("--still", type=float, nargs="*", help="write PNG stills at these times instead")
    parser.add_argument("--crf", type=int, default=25)
    args = parser.parse_args()
    cut = Cut(args.raw)
    close, cut.close = cut.close, lambda: None  # encode() closes the cut; keep it for the poster
    try:
        if args.still:
            for t in args.still:
                cut.render(t).save(os.path.join(args.out, f"still-{t:05.2f}.png"))
            return
        mp4 = os.path.join(args.out, "demo-android.mp4")
        if args.only in (None, "video", "gif"):
            if args.only != "gif":
                ios.encode(cut, mp4, args.crf)
            print(f"Video: {cut.duration:.1f} s", file=sys.stderr)
        if args.only in (None, "poster"):
            cut.render(TITLE + POSTER_AT).save(os.path.join(args.out, "demo-android-poster.jpg"), quality=86,
                                               optimize=True, progressive=True)
        if args.only in (None, "gif"):
            ios.GIF_W, ios.GIF_FPS = 960, 15
            ios.gif(mp4, os.path.join(args.out, "demo-android.gif"))
    finally:
        close()


if __name__ == "__main__":
    main()
