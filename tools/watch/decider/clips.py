"""Cuts a DbsdwWatch recording into windows and describes each one, so the model can pick the clip that shows
the cheat most clearly (best_clip).

A recording is a list of samples, one per tick:
[t_ms, x, y, z, yaw, pitch, vx, vy, vz, ground, swing, attack, target_dx, target_dy, target_dz, setback]
(older recordings have no setback column).
"""
from __future__ import annotations

import math

T, X, Y, Z, YAW, PITCH, VX, VY, VZ, GROUND, SWING, ATTACK, TDX, TDY, TDZ, SETBACK = range(16)
TELEPORT_BLOCKS = 4.0  # a jump this far in one tick is a teleport, not movement
WINDOW_TICKS = 240   # 12 s at 20 Hz
STEP_TICKS = 100     # windows start every 5 s
MAX_WINDOWS = 6


def yaw_delta(a: float, b: float) -> float:
    d = (b - a) % 360
    return d - 360 if d > 180 else d


LAG_MAX_TICKS = 12  # a freeze longer than 0.6 s is a real stop, never smoothed


def smooth_lag(rec: list, max_steps: int = LAG_MAX_TICKS) -> tuple[list, dict[int, list]]:
    """Removes network lag freezes from a recording. The plugin samples the server's position every tick, but the
    client's movement packets often arrive in bursts: the player seems to stand still for a few ticks and then
    jumps the whole way at once. That looks like stutter in the replay and like a speed spike in the graphs.

    A freeze is smoothed when the player was moving just before it, it lasts at most LAG_MAX_TICKS, and the jump
    after it covers about the distance the player would have moved in those ticks (a real short stop ends with a
    small first step). Vulcan setbacks are never touched. Returns (new recording, {index: original
    [x, y, z, yaw, pitch]}) so the viewer can show the raw server positions too."""
    out = [list(r) for r in rec]
    raw: dict[int, list] = {}
    n = len(out)
    i = 1
    while i < n - 1:
        p = out[i]
        k = i + 1
        while k < n and out[k][X] == p[X] and out[k][Y] == p[Y] and out[k][Z] == p[Z]:
            k += 1
        steps = k - i  # ticks from the last real position to the jump
        if k >= n or steps < 2 or steps > max_steps:
            i = max(k, i + 1)
            continue
        prev = math.dist(out[i - 1][X:Z + 1], p[X:Z + 1])
        jump = math.dist(p[X:Z + 1], out[k][X:Z + 1])
        marked = len(out[k]) > SETBACK and out[k][SETBACK]
        if prev > 0.03 and not marked and 0.4 * steps * prev <= jump <= steps * 2.0:
            q = out[k]
            dyaw = yaw_delta(p[YAW], q[YAW])
            for m in range(1, steps):
                f = m / steps
                row = out[i + m]
                raw[i + m] = [row[X], row[Y], row[Z], row[YAW], row[PITCH]]
                row[X] = p[X] + (q[X] - p[X]) * f
                row[Y] = p[Y] + (q[Y] - p[Y]) * f
                row[Z] = p[Z] + (q[Z] - p[Z]) * f
                row[YAW] = p[YAW] + dyaw * f
                row[PITCH] = p[PITCH] + (q[PITCH] - p[PITCH]) * f
        i = k
    return out, raw


def groups(indexes: list[int]) -> list[tuple[int, int]]:
    """Runs of consecutive indexes as (first, last)."""
    out = []
    for i in indexes:
        if out and out[-1][1] == i - 1:
            out[-1] = (out[-1][0], i)
        else:
            out.append((i, i))
    return out


def even_times(times: list[int], window: int = 10) -> list[int]:
    """Sample times with the tick-to-tick jitter of the server's scheduler (42..59 ms for 50 ms ticks) averaged
    out over `window` ticks, so playback moves at an even pace. Real slow-downs (low TPS) stay: only the jitter
    inside the window is spread."""
    if len(times) < 3:
        return list(times)
    dts = [b - a for a, b in zip(times, times[1:])]
    out = [times[0]]
    acc = float(times[0])
    for i in range(len(dts)):
        lo, hi = max(0, i - window // 2), min(len(dts), i + window // 2 + 1)
        acc += sum(dts[lo:hi]) / (hi - lo)
        out.append(int(round(acc)))
    # keep the real end time: scale the drift away
    drift = out[-1] - times[-1]
    span = max(1, times[-1] - times[0])
    return [int(round(t - drift * (t - times[0]) / span)) for t in out]


def setbacks(rec: list) -> list[int]:
    """Indexes of samples where Vulcan pulled the player back: marked by the plugin, or (older recordings) a
    jump of more than TELEPORT_BLOCKS in one tick."""
    out = []
    for i in range(1, len(rec)):
        marked = len(rec[i]) > SETBACK and rec[i][SETBACK]
        jump = math.dist((rec[i - 1][X], rec[i - 1][Y], rec[i - 1][Z]), (rec[i][X], rec[i][Y], rec[i][Z]))
        if marked or jump > TELEPORT_BLOCKS:
            out.append(i)
    return out


def speeds(rec: list) -> list[float]:
    """Horizontal blocks per tick between samples (0 for the first). Teleports and setbacks count as 0: they
    are the server moving the player, not the player moving."""
    sb = set(setbacks(rec))
    out = [0.0]
    for i, (p, q) in enumerate(zip(rec, rec[1:]), start=1):
        out.append(0.0 if i in sb else math.hypot(q[X] - p[X], q[Z] - p[Z]))
    return out


def stats(rec: list, flag_times: list[int]) -> dict:
    sp = speeds(rec)
    snaps = [abs(yaw_delta(p[YAW], q[YAW])) for p, q in zip(rec, rec[1:])]
    hits = [s for s in rec if s[ATTACK]]
    reach = [math.sqrt(s[TDX] ** 2 + s[TDY] ** 2 + s[TDZ] ** 2) for s in hits]
    t0, t1 = (rec[0][T], rec[-1][T]) if rec else (0, 0)
    return {
        "seconds": round((t1 - t0) / 1000, 1),
        "max_speed": round(max(sp, default=0), 3),
        "fast_ticks": sum(1 for v in sp if v > 0.7),
        "max_yaw_snap": round(max(snaps, default=0), 1),
        "hits": len(hits),
        "max_reach": round(max(reach, default=0), 2),
        "swings": sum(1 for s in rec if s[SWING]),
        "airborne_ticks": sum(1 for s in rec if not s[GROUND]),
        "rise": round(max((s[Y] for s in rec), default=0) - min((s[Y] for s in rec), default=0), 2),
        "flags": sum(1 for f in flag_times if t0 <= f <= t1),
        "setbacks": len(setbacks(rec)),
    }


def describe(s: dict) -> str:
    parts = [f"{s['flags']} Vulcan flags"]
    if s.get("setbacks"):
        parts.append(f"{s['setbacks']} times pulled back by Vulcan")
    if s["fast_ticks"]:
        parts.append(f"{s['fast_ticks']} ticks faster than sprinting (top {s['max_speed']} blocks/tick)")
    if s["hits"]:
        parts.append(f"{s['hits']} hits, reach up to {s['max_reach']}")
    if s["max_yaw_snap"] > 90:
        parts.append(f"head snaps up to {s['max_yaw_snap']} degrees")
    if s["airborne_ticks"] > 40:
        parts.append(f"{s['airborne_ticks']} ticks in the air, rose {s['rise']} blocks")
    return "; ".join(parts)


def windows(rec: list, flag_times: list[int]) -> list[dict]:
    """Overlapping windows, each {start, end, stats, summary}. A short recording is one window."""
    if not rec:
        return []
    starts = list(range(0, max(1, len(rec) - WINDOW_TICKS + 1), STEP_TICKS)) or [0]
    out = []
    for a in starts:
        part = rec[a:a + WINDOW_TICKS]
        s = stats(part, flag_times)
        out.append({"start": a, "end": a + len(part), "stats": s, "summary": describe(s)})
    if len(out) > MAX_WINDOWS:
        # keep the windows with the most flags, in time order
        best = sorted(sorted(out, key=lambda w: -w["stats"]["flags"])[:MAX_WINDOWS], key=lambda w: w["start"])
        out = best
    return out


def fallback_pick(ws: list[dict]) -> int:
    """Without a model answer: the window with the most flags, then the most fast ticks and hits."""
    return max(range(len(ws)), key=lambda i: (ws[i]["stats"]["flags"] + ws[i]["stats"].get("setbacks", 0),
                                              ws[i]["stats"]["fast_ticks"] + ws[i]["stats"]["hits"]))
