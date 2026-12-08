"""Renders a case clip from DbsdwWatch's server-side motion recording: a top-down map with the player's
path, facing and hits, a height chart, speed and head-turn graphs with Vulcan's flags marked, and a caption.

It is a reconstruction from the positions the server saw, not a client recording, and the video says so.
Frames are drawn with Pillow and piped to ffmpeg (H.264, 720p, 20 fps), one frame at a time, so memory stays
small.
"""
from __future__ import annotations

import math
import subprocess
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

from clips import ATTACK, GROUND, T, TDX, TDZ, X, Y, YAW, Z, setbacks, speeds, yaw_delta, smooth_lag

W, H, FPS = 1280, 720, 20
TOP = 76
SPLIT = 780
MID = 400
BG = (18, 20, 24)
PANEL = (28, 31, 37)
GRID = (44, 48, 56)
GRID_MAJOR = (62, 67, 78)
TEXT = (230, 232, 236)
DIM = (150, 156, 166)
PATH_OLD = (70, 110, 150)
PATH = (90, 180, 255)
ME = (255, 214, 92)
HIT = (255, 92, 92)
FLAG = (255, 70, 70)
OK = (120, 210, 140)
SETBACK = (255, 150, 40)
SPEED_LIMIT = 0.65  # a sprint jump peaks near 0.62 blocks per tick


def _font(size: int):
    for name in ("DejaVuSans.ttf", "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"):
        try:
            return ImageFont.truetype(name, size)
        except OSError:
            continue
    return ImageFont.load_default(size=size)


class Clip:
    def __init__(self, rec: list, flag_times: list[int], caption: list[str]):
        if len(rec) < 2:
            raise ValueError("recording too short to render")
        # one- and two-tick client/server clock jitter would make the figure stutter (replay.py does the same)
        rec, _ = smooth_lag(rec, max_steps=3)
        self.rec = rec
        self.flags = flag_times
        self.caption = caption
        self.speed = speeds(rec)
        self.setbacks = setbacks(rec)
        self.snap = [0.0] + [abs(yaw_delta(p[YAW], q[YAW])) for p, q in zip(rec, rec[1:])]
        self.f_big, self.f, self.f_small = _font(22), _font(16), _font(13)
        self._map_bounds()
        self.base = self._background()

    # -- geometry ------------------------------------------------------------------------------------------
    def _map_bounds(self):
        xs = [s[X] for s in self.rec] + [s[X] + s[TDX] for s in self.rec if s[ATTACK]]
        zs = [s[Z] for s in self.rec] + [s[Z] + s[TDZ] for s in self.rec if s[ATTACK]]
        cx, cz = (min(xs) + max(xs)) / 2, (min(zs) + max(zs)) / 2
        span = max(16.0, max(xs) - min(xs), max(zs) - min(zs)) * 1.15
        self.box = (20, TOP + 20, SPLIT - 20, H - 40)
        bw, bh = self.box[2] - self.box[0], self.box[3] - self.box[1]
        self.scale = min(bw, bh) / span
        self.cx, self.cz = cx, cz

    def to_map(self, x: float, z: float) -> tuple[float, float]:
        bx = (self.box[0] + self.box[2]) / 2 + (x - self.cx) * self.scale
        by = (self.box[1] + self.box[3]) / 2 + (z - self.cz) * self.scale  # +z (south) points down
        return bx, by

    def _chart(self, i: int, values: list[float], area, vmin: float, vmax: float) -> tuple[float, float]:
        x0, y0, x1, y1 = area
        x = x0 + (x1 - x0) * i / max(1, len(values) - 1)
        y = y1 - (y1 - y0) * (values[i] - vmin) / max(1e-9, vmax - vmin)
        return x, y

    # -- static layer ----------------------------------------------------------------------------------------
    def _background(self) -> Image.Image:
        img = Image.new("RGB", (W, H), BG)
        d = ImageDraw.Draw(img)
        d.rectangle(self.box, fill=PANEL)
        # block grid, every 8 blocks brighter
        x0, z0 = self.cx - (self.box[2] - self.box[0]) / 2 / self.scale, self.cz - (self.box[3] - self.box[1]) / 2 / self.scale
        x1, z1 = self.cx + (self.box[2] - self.box[0]) / 2 / self.scale, self.cz + (self.box[3] - self.box[1]) / 2 / self.scale
        step = 1 if self.scale >= 8 else 4
        for gx in range(math.floor(x0), math.ceil(x1) + 1):
            if gx % step == 0:
                px, _ = self.to_map(gx, 0)
                d.line([(px, self.box[1]), (px, self.box[3])], fill=GRID_MAJOR if gx % 8 == 0 else GRID)
        for gz in range(math.floor(z0), math.ceil(z1) + 1):
            if gz % step == 0:
                _, py = self.to_map(0, gz)
                d.line([(self.box[0], py), (self.box[2], py)], fill=GRID_MAJOR if gz % 8 == 0 else GRID)
        d.text((self.box[0] + 8, self.box[1] + 6), "top-down (north up), 1 square = 1 block", font=self.f_small, fill=DIM)
        pts = [self.to_map(s[X], s[Z]) for s in self.rec]
        # draw the path in pieces, so a setback does not show as a straight run
        start = 0
        for sb in self.setbacks + [len(pts)]:
            if sb - start > 1:
                d.line(pts[start:sb], fill=PATH_OLD, width=2)
            start = sb
        for i in self.setbacks:
            self._arrow(d, pts[i - 1], pts[i], SETBACK, 2)
        # flag positions
        for ft in self.flags:
            i = self._index_at(ft)
            if i is not None:
                px, py = pts[i]
                d.ellipse([px - 6, py - 6, px + 6, py + 6], outline=FLAG, width=2)
        # height chart
        self.h_area = (SPLIT + 20, TOP + 40, W - 20, MID - 20)
        self._panel(d, self.h_area, "height (y)")
        ys = [s[Y] for s in self.rec]
        self.ymin, self.ymax = min(ys) - 0.5, max(ys) + 0.5
        d.line([self._chart(i, ys, self.h_area, self.ymin, self.ymax) for i in range(len(ys))], fill=PATH, width=2)
        for i, s in enumerate(self.rec):
            if not s[GROUND]:
                x, _ = self._chart(i, ys, self.h_area, self.ymin, self.ymax)
                d.line([(x, self.h_area[3] - 4), (x, self.h_area[3])], fill=DIM)
        d.text((self.h_area[0], self.h_area[3] + 2), "tick marks below = in the air", font=self.f_small, fill=DIM)
        # speed + head turn chart
        self.s_area = (SPLIT + 20, MID + 30, W - 20, H - 60)
        self._panel(d, self.s_area, "speed (blocks/tick) · head turn")
        self.smax = max(1.0, max(self.speed) * 1.1)
        _, ly = self._chart(0, [SPEED_LIMIT], self.s_area, 0, self.smax)
        for xx in range(int(self.s_area[0]), int(self.s_area[2]), 12):
            d.line([(xx, ly), (xx + 6, ly)], fill=OK)
        d.text((self.s_area[2] - 150, ly - 16), "sprint-jump limit", font=self.f_small, fill=OK)
        for i, v in enumerate(self.snap):
            if v > 30:
                x, _ = self._chart(i, self.snap, self.s_area, 0, 1)
                hgt = (self.s_area[3] - self.s_area[1]) * min(1.0, v / 180) * 0.5
                d.line([(x, self.s_area[3]), (x, self.s_area[3] - hgt)], fill=(170, 120, 255))
        d.line([self._chart(i, self.speed, self.s_area, 0, self.smax) for i in range(len(self.speed))],
               fill=PATH, width=2)
        for ft in self.flags:
            i = self._index_at(ft)
            if i is not None:
                x, _ = self._chart(i, self.speed, self.s_area, 0, self.smax)
                d.line([(x, self.s_area[1]), (x, self.s_area[3])], fill=FLAG, width=1)
        for i in self.setbacks:
            x, _ = self._chart(i, self.speed, self.s_area, 0, self.smax)
            d.line([(x, self.s_area[1]), (x, self.s_area[3])], fill=SETBACK, width=2)
        d.text((self.s_area[0], self.s_area[3] + 4),
               "red = Vulcan flag · orange = Vulcan setback · purple = head turn", font=self.f_small, fill=DIM)
        d.text((self.box[0] + 8, self.box[3] - 20), "orange arrow = Vulcan pulled the player back", font=self.f_small,
               fill=SETBACK)
        # caption
        d.rectangle([0, 0, W, TOP - 6], fill=(12, 13, 16))
        d.text((20, 8), self.caption[0], font=self.f_big, fill=TEXT)
        if len(self.caption) > 1:
            d.text((20, 42), self.caption[1][:150], font=self.f, fill=DIM)
        d.text((20, H - 28), "Reconstructed from the positions the server received; not a client recording.",
               font=self.f_small, fill=DIM)
        return img

    @staticmethod
    def _arrow(d, a, b, color, width):
        d.line([a, b], fill=color, width=width)
        ang = math.atan2(b[1] - a[1], b[0] - a[0])
        for side in (-0.5, 0.5):
            d.line([b, (b[0] - 12 * math.cos(ang + side), b[1] - 12 * math.sin(ang + side))], fill=color, width=width)

    def _panel(self, d, area, title):
        d.rectangle([area[0] - 8, area[1] - 26, area[2] + 8, area[3] + 8], fill=PANEL)
        d.text((area[0], area[1] - 22), title, font=self.f, fill=TEXT)

    def _index_at(self, t: int):
        if not (self.rec[0][T] <= t <= self.rec[-1][T]):
            return None
        return min(range(len(self.rec)), key=lambda i: abs(self.rec[i][T] - t))

    # -- frames ----------------------------------------------------------------------------------------------
    def frame(self, i: int) -> Image.Image:
        img = self.base.copy()
        d = ImageDraw.Draw(img)
        pts = [self.to_map(s[X], s[Z]) for s in self.rec[max(0, i - 60):i + 1]]
        if len(pts) > 1:
            d.line(pts, fill=PATH, width=3)
        s = self.rec[i]
        px, py = self.to_map(s[X], s[Z])
        yaw = math.radians(s[YAW])
        fx, fz = -math.sin(yaw), math.cos(yaw)  # Minecraft: yaw 0 faces +z (south)
        d.line([(px, py), (px + fx * 28, py + fz * 28)], fill=ME, width=3)
        d.ellipse([px - 7, py - 7, px + 7, py + 7], fill=ME)
        for j in range(max(0, i - 20), i + 1):  # hits stay visible for one second
            h = self.rec[j]
            if h[ATTACK]:
                ax, ay = self.to_map(h[X], h[Z])
                tx, ty = self.to_map(h[X] + h[TDX], h[Z] + h[TDZ])
                d.line([(ax, ay), (tx, ty)], fill=HIT, width=2)
                d.rectangle([tx - 5, ty - 5, tx + 5, ty + 5], outline=HIT, width=2)
        for area in (self.h_area, self.s_area):
            x, _ = self._chart(i, self.speed, area, 0, 1)
            d.line([(x, area[1]), (x, area[3])], fill=ME, width=1)
        recent_sb = [j for j in self.setbacks if 0 <= i - j <= 20]  # visible for one second
        for j in recent_sb:
            a, b = self.to_map(self.rec[j - 1][X], self.rec[j - 1][Z]), self.to_map(self.rec[j][X], self.rec[j][Z])
            self._arrow(d, a, b, SETBACK, 4)
            d.ellipse([a[0] - 6, a[1] - 6, a[0] + 6, a[1] + 6], outline=SETBACK, width=2)
        flagged = any(abs(s[T] - ft) <= 250 for ft in self.flags)
        sec = (s[T] - self.rec[0][T]) / 1000
        d.text((SPLIT - 250, TOP + 26), f"t = {sec:5.1f} s   speed {self.speed[i]:.2f}", font=self.f, fill=TEXT)
        if flagged:
            d.text((SPLIT - 250, TOP + 48), "VULCAN FLAG", font=self.f, fill=FLAG)
        if recent_sb:
            d.text((SPLIT - 250, TOP + 70), "VULCAN SETBACK", font=self.f, fill=SETBACK)
        return img


def render(rec: list, flag_times: list[int], caption: list[str], out: Path, ffmpeg: str = "ffmpeg") -> Path:
    clip = Clip(rec, flag_times, caption)
    out.parent.mkdir(parents=True, exist_ok=True)
    cmd = [ffmpeg, "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}",
           "-r", str(FPS), "-i", "-", "-c:v", "libx264", "-preset", "veryfast", "-crf", "28",
           "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-threads", "1", str(out)]
    proc = subprocess.Popen(cmd, stdin=subprocess.PIPE)
    try:
        for i in range(len(rec)):
            proc.stdin.write(clip.frame(i).tobytes())
        proc.stdin.close()
        if proc.wait(timeout=300) != 0:
            raise RuntimeError(f"ffmpeg failed with {proc.returncode}")
    except BaseException:
        proc.kill()
        raise
    return out


# -- flag timeline: the video for a case without a motion recording ------------------------------------------
TIMELINE_SECONDS = 12
ROW_COLORS = [(255, 92, 92), (255, 150, 40), (90, 180, 255), (170, 120, 255), (120, 210, 140), (255, 214, 92)]


class Timeline:
    """Every flag of the checkpoint on a time axis, one row per check, with a playhead that runs over it and
    the check table (count, highest VL against the punish VL) next to it. Used when the case has no motion
    recording (it escalated before recording started, or the recording failed), so staff still get a video."""

    def __init__(self, flags: list[dict], checks: dict, caption: list[str], reason: str):
        self.flags = sorted((f for f in flags if isinstance(f.get("t"), (int, float))), key=lambda f: f["t"])
        self.checks = checks or {}
        self.caption = caption
        self.reason = reason
        self.f_big, self.f, self.f_small = _font(22), _font(16), _font(13)
        names = list(dict.fromkeys(f.get("check", "?") for f in self.flags))
        for name in sorted(self.checks, key=lambda k: -self.checks[k].get("count", 0)):
            if name not in names:
                names.append(name)
        self.rows = names[:12]
        if self.flags:
            self.t0, self.t1 = self.flags[0]["t"], self.flags[-1]["t"]
        else:
            self.t0, self.t1 = 0, 0
        self.span = max(1000, self.t1 - self.t0)
        self.area = (200, TOP + 70, SPLIT - 30, H - 70)
        self.base = self._background()

    def x_at(self, t: float) -> float:
        x0, _, x1, _ = self.area
        return x0 + (x1 - x0) * (t - self.t0) / self.span

    def row_y(self, i: int) -> float:
        _, y0, _, y1 = self.area
        return y0 + (y1 - y0) * (i + 0.5) / max(1, len(self.rows))

    def _background(self) -> Image.Image:
        img = Image.new("RGB", (W, H), BG)
        d = ImageDraw.Draw(img)
        x0, y0, x1, y1 = self.area
        d.rectangle([20, TOP + 20, SPLIT - 10, H - 40], fill=PANEL)
        d.text((32, TOP + 28), "Vulcan flags over time (no motion recording for this case)", font=self.f, fill=TEXT)
        d.text((32, TOP + 48), self.reason[:110], font=self.f_small, fill=DIM)
        for i, name in enumerate(self.rows):
            y = self.row_y(i)
            d.line([(x0, y), (x1, y)], fill=GRID)
            d.text((32, y - 9), name[:20], font=self.f, fill=ROW_COLORS[i % len(ROW_COLORS)])
        secs = self.span / 1000
        step = next(s for s in (1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 1e9) if secs / s <= 10)
        s = 0.0
        while s <= secs + 1e-6:
            x = self.x_at(self.t0 + s * 1000)
            d.line([(x, y0), (x, y1)], fill=GRID_MAJOR)
            d.text((x - 8, y1 + 6), f"{s:g}s", font=self.f_small, fill=DIM)
            s += step
        if not self.flags:
            d.text((x0, (y0 + y1) / 2 - 10), "The single flags were not kept for this case; the table shows them.",
                   font=self.f, fill=DIM)
        # check table
        d.rectangle([SPLIT + 10, TOP + 20, W - 20, H - 40], fill=PANEL)
        for x, head in ((SPLIT + 24, "check"), (SPLIT + 200, "flags"), (SPLIT + 270, "max VL / punish")):
            d.text((x, TOP + 28), head, font=self.f, fill=TEXT)
        y = TOP + 60
        for name, c in sorted(self.checks.items(), key=lambda kv: -(kv[1].get("max_vl", 0) or 0) /
                              max(1, kv[1].get("punish_vl") or 1))[:16]:
            vl, pvl = c.get("max_vl", "?"), c.get("punish_vl") or "?"
            hot = isinstance(vl, (int, float)) and isinstance(pvl, (int, float)) and vl >= pvl * 0.5
            d.text((SPLIT + 24, y), str(name)[:18], font=self.f, fill=FLAG if hot else TEXT)
            d.text((SPLIT + 200, y), str(c.get("count", "?")), font=self.f, fill=DIM)
            d.text((SPLIT + 270, y), f"{vl} / {pvl}", font=self.f, fill=DIM)
            y += 26
        d.rectangle([0, 0, W, TOP - 6], fill=(12, 13, 16))
        d.text((20, 8), self.caption[0], font=self.f_big, fill=TEXT)
        if len(self.caption) > 1:
            d.text((20, 42), self.caption[1][:150], font=self.f, fill=DIM)
        d.text((20, H - 28), "Built from Vulcan's flags only; the 3D replay and the flag list on the site have the details.",
               font=self.f_small, fill=DIM)
        return img

    def frame(self, i: int, n: int) -> Image.Image:
        img = self.base.copy()
        d = ImageDraw.Draw(img)
        now = self.t0 + self.span * i / max(1, n - 1)
        x0, y0, x1, y1 = self.area
        latest = None
        for f in self.flags:
            if f["t"] > now:
                break
            row = self.rows.index(f.get("check", "?")) if f.get("check", "?") in self.rows else None
            if row is None:
                continue
            x, y = self.x_at(f["t"]), self.row_y(row)
            r = 5 + min(6, (f.get("vl") or 0) / 4)
            fresh = now - f["t"] < self.span / 20
            d.ellipse([x - r, y - r, x + r, y + r], fill=ROW_COLORS[row % len(ROW_COLORS)] if fresh else GRID_MAJOR,
                      outline=ROW_COLORS[row % len(ROW_COLORS)], width=2)
            latest = f
        if self.flags:
            px = self.x_at(now)
            d.line([(px, y0 - 6), (px, y1)], fill=ME, width=2)
            shown = sum(1 for f in self.flags if f["t"] <= now)
            d.text((x1 - 220, TOP + 28), f"t = {(now - self.t0) / 1000:5.1f} s   flags {shown}/{len(self.flags)}",
                   font=self.f, fill=TEXT)
        if latest is not None:
            text = f"{latest.get('check', '?')} VL {latest.get('vl', '?')}  {latest.get('info', '')}"
            d.text((x0, y1 + 26), text[:95], font=self.f_small, fill=ME)
        return img


def render_timeline(flags: list[dict], checks: dict, caption: list[str], reason: str, out: Path,
                    ffmpeg: str = "ffmpeg") -> Path:
    tl = Timeline(flags, checks, caption, reason)
    n = TIMELINE_SECONDS * FPS
    out.parent.mkdir(parents=True, exist_ok=True)
    cmd = [ffmpeg, "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}",
           "-r", str(FPS), "-i", "-", "-c:v", "libx264", "-preset", "veryfast", "-crf", "28",
           "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-threads", "1", str(out)]
    proc = subprocess.Popen(cmd, stdin=subprocess.PIPE)
    try:
        for i in range(n):
            proc.stdin.write(tl.frame(i, n).tobytes())
        proc.stdin.close()
        if proc.wait(timeout=300) != 0:
            raise RuntimeError(f"ffmpeg failed with {proc.returncode}")
    except BaseException:
        proc.kill()
        raise
    return out
