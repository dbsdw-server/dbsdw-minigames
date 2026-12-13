"""The data behind the 3D replay of a case: the recording, the block snapshot and every event on one timeline.

The viewer gets ticks as compact rows plus precomputed events (flags, setbacks, hits), each with the index of the
tick it belongs to, so the browser only draws. Flags come from the archive (with their full context) when it has
them for that time, else from the checkpoint inside the case.
"""
from __future__ import annotations

import bisect
import math

import clips
from archive import category_of

FLAG_MARGIN_MS = 3000


def build(case_id: str, case: dict, archive=None) -> dict:
    cp = case.get("checkpoint") or {}
    rec = [r for r in case.get("recording") or [] if isinstance(r, list) and len(r) >= 10]
    # A freeze of one or two ticks followed by a double step is clock jitter between client and server (every player has
    # it): smoothed always, it made the replay stutter. Freezes of 3+ ticks followed by a catch-up jump are kept as
    # the server saw them: lag, but maybe a cheat holding packets back (Blink, FakeLag). They become "burst"
    # events, and the viewer offers them smoothed as a toggle.
    rec, _ = clips.smooth_lag(rec, max_steps=3)
    smooth, raw = clips.smooth_lag(rec)
    smooth_speeds = [round(v, 3) for v in clips.speeds(smooth)]
    ticks = [tick_row(r) for r in rec]
    for r, t in zip(ticks, clips.even_times([r[0] for r in ticks])):
        r[0] = t
    times = [r[0] for r in ticks]
    t0, t1 = (times[0], times[-1]) if times else (cp.get("time") or 0, cp.get("time") or 0)

    flags = []
    if archive is not None and cp.get("uuid") and times:
        flags = archive.flags_between(str(cp["uuid"]), t0 - FLAG_MARGIN_MS, t1 + FLAG_MARGIN_MS)
    if not flags:
        flags = [dict(f) for f in cp.get("flags") or [] if isinstance(f, dict)]
    events = []
    for f in flags:
        t = f.get("t")
        if not isinstance(t, int):
            continue
        events.append({"type": "flag", "t": t, "tick": nearest(times, t), "check": f.get("check"),
                       "category": f.get("category") or category_of(str(f.get("check", ""))), "vl": f.get("vl"),
                       "info": f.get("info"), "ping": f.get("ping"), "speed": f.get("speed"),
                       "max_speed": f.get("max_speed"), "situation": f.get("situation")})
    for start, end in clips.groups(sorted(raw)):
        jump = end + 1  # the sample where the held-back movement arrived
        if end - start + 1 >= 3 and jump < len(ticks):
            events.append({"type": "burst", "t": ticks[jump][0], "tick": jump, "ticks": end - start + 2,
                           "distance": round(math.dist(ticks[start - 1][1:4], ticks[jump][1:4]), 2)})
    sb = clips.setbacks(rec)
    for i in sb:
        a, b = ticks[i - 1], ticks[i]
        events.append({"type": "setback", "t": b[0], "tick": i, "from": a[1:4], "to": b[1:4],
                       "distance": round(math.dist(a[1:4], b[1:4]), 2)})
    for i, r in enumerate(ticks):
        if r[11]:
            reach = math.sqrt(r[12] ** 2 + r[13] ** 2 + r[14] ** 2)
            events.append({"type": "hit", "t": r[0], "tick": i, "target": r[12:15], "reach": round(reach, 2)})
    events.sort(key=lambda e: (e["t"], e["type"]))

    speeds = [round(v, 3) for v in clips.speeds(rec)]
    window = case.get("window") or {}
    a = case.get("answer") or {}
    return {
        "case": case_id, "player": cp.get("player"), "uuid": cp.get("uuid"), "server": cp.get("server"),
        "status": case.get("status"), "real_cheat": a.get("real_cheat"),
        "columns": ["t", "x", "y", "z", "yaw", "pitch", "vx", "vy", "vz", "ground", "swing", "attack",
                    "tdx", "tdy", "tdz", "setback"],
        "ticks": ticks, "speeds": speeds, "events": events,
        "lag": {"smooth": [[i, *[round(float(v), 3) for v in smooth[i][1:4]], round(float(smooth[i][4]), 3),
                                 round(float(smooth[i][5]), 3)] for i in sorted(raw)],
                "speeds": smooth_speeds},
        "window": {"start": window.get("start", 0), "end": window.get("end", len(ticks)),
                   "summary": window.get("summary")} if ticks else None,
        "blocks": case.get("blocks"),
        "stats": clips.stats(rec, [e["t"] for e in events if e["type"] == "flag"]) if rec else None,
    }


def tick_row(r: list) -> list:
    """A recording sample in the full 16-column form (older recordings miss the target and setback columns)."""
    r = list(r) + [0] * (16 - len(r))
    return [int(r[0]), *[round(float(v), 3) for v in r[1:9]], *[int(bool(v)) for v in r[9:12]],
            *[round(float(v), 3) for v in r[12:15]], int(bool(r[15]))]


def nearest(times: list[int], t: int) -> int:
    if not times:
        return 0
    i = bisect.bisect_left(times, t)
    if i <= 0:
        return 0
    if i >= len(times):
        return len(times) - 1
    return i if times[i] - t < t - times[i - 1] else i - 1

