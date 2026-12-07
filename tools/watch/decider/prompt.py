"""Turns a DbsdwWatch checkpoint into a Jev-style state and the two typed questions.

The plugin already did the arithmetic (counts, maxima, ratios); the state only carries that summary, the
excuse rules and a few recent flags, so the model weighs evidence instead of adding numbers.
"""
from __future__ import annotations

RULES = [
    "Vulcan, a Minecraft anticheat, flagged this player. Weigh the findings: strong signs point to a cheat, "
    "excuses and known false alarms point away from it. Staff check every case by hand, so when in doubt "
    "prefer real_cheat or unsure over false_alarm: a missed cheater is worse than an extra case.",
    "Excuses that explain movement flags: knockback, damage, teleport, ice, slime, honey, soul_sand, bed, "
    "elytra, riptide, vehicle, flying, water, lava, climbing, bubble_column, speed_effect, jump_boost, "
    "levitation, slow_falling, dolphins_grace, lag, low_tps, just_joined.",
    "bedrock = a Bedrock Edition player through Geyser; Vulcan misreads their movement often.",
    "Low-VL Jump flags from Fabric clients on new versions are a known false alarm (protocol mismatch). "
    "Fabric itself is no excuse: most cheat clients are Fabric mods.",
    "Experimental checks and flags at a low VL far below punish_vl are weak evidence.",
    "Air Place, KillAura, Reach, Scaffold, AutoClicker, Timer and FastPlace flags are rare for normal players: "
    "a few of them without lag already point to a cheat. "
    "Real cheats look like: many flags of the same check with rising VL and no excuse present, "
    "speed_ratio_max well above 1 without ice or knockback, reach_max above 3.6, cps_max above 16, "
    "or several different checks (combat and movement) flagging together.",
    "staff_history counts earlier staff decisions on this player: denied = confirmed false alarms.",
]

VERDICT = {
    "type": "choice",
    "instructions": "Are these flags a false alarm or a real cheat?",
    "criteria": {
        "false_alarm": "explained by an excuse, lag, client mismatch or ordinary noise",
        "real_cheat": "a hacked client: repeated strong flags that no excuse explains",
        "unsure": "not enough evidence either way yet",
    },
}

NEXT_CHECK = {
    "type": "choice",
    "instructions": "How closely should this player be watched from now on?",
    "criteria": {
        "rest": "clearly noise: look again only after many more flags",
        "normal": "look again in about 10 minutes",
        "alert": "suspicious: look again in 2 minutes and record movement",
        "close": "very suspicious: record continuously and look every minute",
    },
}

BEST_CLIP = "Which recording window shows the cheat most clearly?"

SUMMARY_KEYS = (
    "flags", "checks", "excuses", "rates", "ping_avg", "ping_max", "lag_gap_max", "tps_min", "speed_ratio_max",
    "delta_y_max", "reach_max", "cps_max", "yaw_snap_max", "airborne_flags", "brand", "protocol", "gamemodes",
)


MOVEMENT_EXCUSES = {"knockback", "damage", "teleport", "ice", "slime", "honey", "soul_sand", "bed", "elytra",
                    "riptide", "vehicle", "flying", "water", "lava", "climbing", "bubble_column", "speed_effect",
                    "jump_boost", "levitation", "slow_falling", "dolphins_grace", "lag", "low_tps", "just_joined",
                    "bedrock"}
FALSE_ALARM_CHECKS = ("jump",)
# Checks a normal client almost never trips (lag aside): even one or two flags mean something.
HIGH_SIGNAL_CHECKS = ("airplace", "killaura", "reach", "scaffold", "autoclicker", "timer", "fastplace", "aim")


# Excuses that hold for every check, not only movement.
GLOBAL_EXCUSES = {"lag", "low_tps", "just_joined"}


def _norm(name: str) -> str:
    return name.lower().replace(" ", "")


def _is_movement(name: str, c: dict) -> bool:
    return c.get("category") == "movement" or _norm(name).startswith(
        ("speed", "fly", "jump", "step", "motion", "strafe", "nofall", "elytra", "boat", "jesus", "velocity"))


def findings(summary: dict, staff_history: dict | None, flags: list | None = None) -> tuple[list[str], int, int]:
    """Plain-language evidence lines, plus counts of strong cheat signs and of excuses.

    Leans to flagging: staff look at every escalated case, so a missed cheater costs more than a false alarm.
    Excuses (ice, knockback, water, ...) only explain movement flags; they never excuse Air Place, KillAura,
    Reach and the like.
    """
    out, strong, weak = [], 0, 0
    total = max(1, int(summary.get("flags") or 1))
    checks = summary.get("checks") or {}
    movement = {n: c for n, c in checks.items() if _is_movement(n, c)}
    other = {n: c for n, c in checks.items() if n not in movement}
    excuses = summary.get("excuses") or {}

    # Which movement flags had a movement excuse at that moment (from the listed flags when present).
    move_flags = [f for f in (flags or []) if f.get("check") in movement]
    if move_flags:
        excused = sum(1 for f in move_flags
                      if set(str(f.get("situation", "")).split(",")) & (MOVEMENT_EXCUSES - GLOBAL_EXCUSES))
        n_move = len(move_flags)
    else:
        n_move = sum(c.get("count", 0) for c in movement.values())
        excused = min(n_move, max([v for k, v in excuses.items() if k in MOVEMENT_EXCUSES - GLOBAL_EXCUSES] or [0]))
    move_names = sorted(k for k in excuses if k in MOVEMENT_EXCUSES - GLOBAL_EXCUSES)
    mostly_excused = n_move > 0 and excused >= 0.6 * n_move

    reach = summary.get("reach_max")
    if reach is not None and reach > 3.4:
        out.append(f"STRONG: reach {reach} blocks is beyond the legit limit of about 3.0-3.4")
        strong += 1
    cps = summary.get("cps_max")
    if cps is not None and cps > 15:
        out.append(f"STRONG: {cps} clicks per second is beyond normal clicking (autoclicker)")
        strong += 1
    ratio = summary.get("speed_ratio_max")
    if ratio is not None and ratio > 1.4 and not mostly_excused:
        out.append(f"STRONG: moved {ratio}x faster than the allowed maximum without an excuse")
        strong += 1
    snap = summary.get("yaw_snap_max")
    combat = [n for n, c in checks.items() if c.get("category") == "combat" or _norm(n).startswith(("killaura", "aim", "reach", "autoclicker", "criticals", "hitbox"))]
    if snap is not None and snap > 100 and combat:
        out.append(f"STRONG: {snap} degree head snaps while hitting (aim assist or killaura)")
        strong += 1

    for name, c in checks.items():
        vl, punish, count = c.get("max_vl", 0), c.get("punish_vl") or 0, c.get("count", 0)
        if c.get("experimental"):
            out.append(f"WEAK: {name} is an experimental check")
            continue
        if _norm(name).startswith(HIGH_SIGNAL_CHECKS):
            out.append(f"STRONG: {name} flagged {count} time(s); a normal client almost never trips it")
            strong += 1
        elif punish and vl >= 0.4 * punish:
            out.append(f"STRONG: {name} reached VL {vl} of {punish} ({count} flags)")
            strong += 1
        if count >= 3 and not _norm(name).startswith(FALSE_ALARM_CHECKS):
            out.append(f"STRONG: {name} flagged again and again ({count} times)")
            strong += 1
    if len(combat) >= 2:
        out.append(f"STRONG: several combat checks flag together ({', '.join(sorted(combat))})")
        strong += 1
    if movement and other:
        out.append("STRONG: movement and non-movement checks flag together ("
                   + ", ".join(sorted(checks)) + ")")
        strong += 1

    rates = summary.get("rates") or {}
    burst = rates.get("last_minute", 0)
    if burst >= 5 and not mostly_excused:
        out.append(f"STRONG: {burst} flags within one minute (a burst)")
        strong += 1

    if mostly_excused:
        out.append(f"EXCUSE: {excused} of {n_move} movement flags happened with " + ", ".join(move_names))
        weak += 1
    elif move_names and n_move:
        out.append(f"NOTE: only {excused} of {n_move} movement flags had an excuse ({', '.join(move_names)}); "
                   "the rest have none")
    if other and (move_names or excuses.get("bedrock")):
        out.append("NOTE: movement excuses do not explain " + ", ".join(sorted(other)))

    brand = str(summary.get("brand", ""))
    low_jump_only = bool(checks) and all(_norm(n).startswith(FALSE_ALARM_CHECKS) for n in checks) and all(
        (c.get("punish_vl") or 0) and c.get("max_vl", 0) < 0.4 * c["punish_vl"] for c in checks.values())
    if low_jump_only and "fabric" in brand:
        out.append("KNOWN FALSE ALARM: only low-VL Jump flags on a Fabric client (protocol mismatch)")
        weak += 1
    if excuses.get("bedrock") and checks and not other:
        out.append("KNOWN FALSE ALARM: Bedrock player via Geyser; Vulcan misreads their movement")
        weak += 1
    if (summary.get("lag_gap_max") or 0) > 200 or (summary.get("ping_max") or 0) > 350:
        out.append("EXCUSE: lag (very high ping or a big gap between ping and transaction ping)")
        weak += 1
    if staff_history and staff_history.get("approved"):
        out.append(f"STRONG: staff confirmed {staff_history['approved']} earlier cases as cheating")
        strong += 1
    if staff_history and staff_history.get("denied") and strong == 0:
        out.append(f"EXCUSE: staff confirmed {staff_history['denied']} earlier cases as false alarms")
        weak += 1
    return out, strong, weak


def rule_score(strong: int, weak: int) -> float | None:
    """A safety net under the small model: the real-cheat probability the findings alone justify.
    None when there is no strong sign (then the model decides alone)."""
    if strong <= 0:
        return None
    return max(0.05, min(0.92, 0.35 + 0.17 * strong - 0.10 * weak))


def state(checkpoint: dict, staff_history: dict | None = None, compact: int = 0) -> dict:
    summary = checkpoint.get("summary") or {}
    player = {k: summary[k] for k in SUMMARY_KEYS if k in summary}
    player["watch_level"] = checkpoint.get("level", "normal")
    if staff_history:
        player["staff_history"] = staff_history
    recent = []
    for f in (checkpoint.get("flags") or [])[-8:]:
        line = f"{f.get('check')} vl={f.get('vl')}"
        for key in ("speed", "max_speed", "dy", "reach"):
            if key in f:
                line += f" {key}={f[key]}"
        if f.get("situation"):
            line += f" [{f['situation']}]"
        if f.get("info"):
            line += f" ({str(f['info'])[:60]})"
        recent.append(line)
    lines, strong, weak = findings(summary, staff_history, checkpoint.get("flags"))
    if compact:
        # Too long for the model's context: keep the findings (the evidence) and cut the rest step by step.
        keep_checks = {1: 8, 2: 4}.get(compact, 2)
        checks = sorted((player.get("checks") or {}).items(), key=lambda kv: -kv[1].get("count", 0))
        player["checks"] = dict(checks[:keep_checks])
        recent = recent[-{1: 3}.get(compact, 0):] if compact == 1 else []
        lines = lines[:{1: 12, 2: 8}.get(compact, 5)]
        if compact >= 2:
            for key in ("delta_y_max", "yaw_snap_max", "gamemodes", "protocol", "airborne_flags", "lag_gap_max"):
                player.pop(key, None)
    verdict_hint = (f"{strong} strong cheat sign(s), {weak} excuse(s) or known false alarm(s)")
    rules = RULES if compact < 2 else [RULES[0], RULES[-2]]
    return {"rules": rules, "findings": lines, "evidence": verdict_hint, "player": player, "recent_flags": recent,
            "_strong": strong, "_weak": weak}


def clip_question(windows: list[dict]) -> dict:
    return {
        "type": "choice",
        "instructions": BEST_CLIP,
        "criteria": {str(i + 1): w["summary"] for i, w in enumerate(windows)},
    }
