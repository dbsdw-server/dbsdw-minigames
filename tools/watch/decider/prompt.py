"""Turns a DbsdwWatch checkpoint into a Jev-style state and the two typed questions.

The plugin already did the arithmetic (counts, maxima, ratios); the state only carries that summary, the
excuse rules and a few recent flags, so the model weighs evidence instead of adding numbers.
"""
from __future__ import annotations

RULES = [
    "Vulcan, a Minecraft anticheat, flagged this player. Its checks are noisy: most flags are false alarms.",
    "Excuses that explain movement flags: knockback, damage, teleport, ice, slime, honey, soul_sand, bed, "
    "elytra, riptide, vehicle, flying, water, lava, climbing, bubble_column, speed_effect, jump_boost, "
    "levitation, slow_falling, dolphins_grace, lag, low_tps, just_joined.",
    "bedrock = a Bedrock Edition player through Geyser; Vulcan misreads their movement often.",
    "Jump and Speed flags from Fabric clients on new versions are a known false alarm (protocol mismatch).",
    "Experimental checks and flags at a low VL far below punish_vl are weak evidence.",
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
    return {"rules": RULES, "player": player, "recent_flags": recent}


def clip_question(windows: list[dict]) -> dict:
    return {
        "type": "choice",
        "instructions": BEST_CLIP,
        "criteria": {str(i + 1): w["summary"] for i, w in enumerate(windows)},
    }
