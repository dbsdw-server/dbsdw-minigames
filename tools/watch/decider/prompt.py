"""Turns a DbsdwWatch checkpoint into a Jev-style state and the two typed questions.

The plugin already did the arithmetic (counts, maxima, ratios); the state only carries that summary, the
excuse rules and a few recent flags, so the model weighs evidence instead of adding numbers.
"""
from __future__ import annotations

RULES = [
    "Vulcan, a Minecraft anticheat, flagged this player. Its checks are noisy, so weigh the findings: "
    "strong signs point to a cheat, excuses and known false alarms point away from it.",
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


def findings(summary: dict, staff_history: dict | None) -> tuple[list[str], int, int]:
    """Plain-language evidence lines, plus counts of strong cheat signs and of excuses."""
    out, strong, weak = [], 0, 0
    flags = max(1, int(summary.get("flags") or 1))
    checks = summary.get("checks") or {}
    reach = summary.get("reach_max")
    if reach is not None and reach > 3.6:
        out.append(f"STRONG: reach {reach} blocks is beyond the legit limit of about 3.1-3.6")
        strong += 1
    cps = summary.get("cps_max")
    if cps is not None and cps > 16:
        out.append(f"STRONG: {cps} clicks per second is beyond normal clicking (autoclicker)")
        strong += 1
    excuses = summary.get("excuses") or {}
    move_excuses = {k: v for k, v in excuses.items() if k in MOVEMENT_EXCUSES}
    ratio = summary.get("speed_ratio_max")
    if ratio is not None and ratio > 1.6 and not move_excuses:
        out.append(f"STRONG: moved {ratio}x faster than the allowed maximum with no excuse")
        strong += 1
    snap = summary.get("yaw_snap_max")
    combat = [c for c, v in checks.items() if v.get("category") == "combat"]
    if snap is not None and snap > 120 and combat:
        out.append(f"STRONG: {snap} degree head snaps while hitting (aim assist or killaura)")
        strong += 1
    for name, c in checks.items():
        vl, punish = c.get("max_vl", 0), c.get("punish_vl") or 0
        if name.lower().replace(" ", "").startswith(HIGH_SIGNAL_CHECKS) and not c.get("experimental"):
            out.append(f"STRONG: {name} flagged {c.get('count')} time(s); a normal client almost never trips it")
            strong += 1
        elif punish and vl >= 0.5 * punish and not c.get("experimental"):
            out.append(f"STRONG: {name} reached VL {vl} of {punish} ({c.get('count')} flags)")
            strong += 1
        elif punish and vl < 0.25 * punish:
            out.append(f"WEAK: {name} only at VL {vl} of {punish}")
        if c.get("experimental"):
            out.append(f"WEAK: {name} is an experimental check")
    if len(combat) >= 2:
        out.append(f"STRONG: several combat checks flag together ({', '.join(sorted(combat))})")
        strong += 1
    excused = sum(move_excuses.values())
    if move_excuses:
        share = min(flags, excused)
        out.append(f"EXCUSE: {share} of {flags} flags happened with " + ", ".join(sorted(move_excuses)))
        weak += 1
    brand = str(summary.get("brand", ""))
    low_jump_only = checks and all(n.lower().startswith(FALSE_ALARM_CHECKS) for n in checks) and all(
        (c.get("punish_vl") or 0) and c.get("max_vl", 0) < 0.4 * c["punish_vl"] for c in checks.values())
    if low_jump_only and "fabric" in brand:
        out.append("KNOWN FALSE ALARM: only low-VL Jump flags on a Fabric client (protocol mismatch)")
        weak += 1
    rates = summary.get("rates") or {}
    burst = max(rates.get("last_minute", 0), 0)
    if burst >= 6 and not move_excuses:
        out.append(f"STRONG: {burst} flags within one minute with no excuse (a burst)")
        strong += 1
    repeated = [f"{n} x{c.get('count')}" for n, c in checks.items()
                if c.get("count", 0) >= 4 and not n.lower().startswith(FALSE_ALARM_CHECKS)]
    if repeated:
        out.append("STRONG: the same check flagged again and again: " + ", ".join(repeated))
        strong += 1
    if excuses.get("bedrock"):
        out.append("KNOWN FALSE ALARM: Bedrock player via Geyser, Vulcan misreads their movement")
        weak += 1
    if (summary.get("lag_gap_max") or 0) > 150 or (summary.get("ping_max") or 0) > 300:
        out.append("EXCUSE: lag (high ping or a big gap between ping and transaction ping)")
        weak += 1
    if staff_history and staff_history.get("denied"):
        out.append(f"EXCUSE: staff confirmed {staff_history['denied']} earlier cases as false alarms")
        weak += 1
    if staff_history and staff_history.get("approved"):
        out.append(f"STRONG: staff confirmed {staff_history['approved']} earlier cases as cheating")
        strong += 1
    return out, strong, weak


def state(checkpoint: dict, staff_history: dict | None = None) -> dict:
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
    lines, strong, weak = findings(summary, staff_history)
    verdict_hint = (f"{strong} strong cheat sign(s), {weak} excuse(s) or known false alarm(s)")
    return {"rules": RULES, "findings": lines, "evidence": verdict_hint, "player": player, "recent_flags": recent}


def clip_question(windows: list[dict]) -> dict:
    return {
        "type": "choice",
        "instructions": BEST_CLIP,
        "criteria": {str(i + 1): w["summary"] for i, w in enumerate(windows)},
    }
