"""Made-up DbsdwPulse data for the dev site and screenshots (never used on the server).

About 90 players over 70 days: regulars, friends who quit together, new players who leave early, a builder, a
minigame grinder with a losing streak, someone kicked by the anticheat, and so on.
"""
from __future__ import annotations

import random
import uuid as uuidlib

from pulse_store import DAY_MS

NAMES = ("Lotte_B Jens2009 MineBird3 blowiek3008 xXNoahXx Femke_K Ruben_GG Sanne09 TimTheTank Lars_V Emma_Bouw "
         "Daan_D ZoeMC Milan_Speedy Noor_N Thijs_T Saar_S Kobe_K Lien_L Wout_W Jana_J Seppe_S Fien_F Arne_A Lore_L "
         "Robbe_R Elise_E Warre_W Hanne_H Mats_M Nina_N Stijn_S Lisa_L Jonas_J Amber_A Bram_B Iris_I Senne_S Ella_E "
         "Vince_V Marie_M Kasper_K Julie_J Tibo_T Laura_L Lucas_L Ines_I Simon_S Paulien_P Wannes_W").split()


def generate(store, now: int, seed: int = 11) -> int:
    rnd = random.Random(seed)
    sessions = []
    n = 0
    players = []
    for i in range(90):
        name = NAMES[i % len(NAMES)] + ("" if i < len(NAMES) else str(i))
        kind = rnd.choices(["regular", "casual", "quitter", "newbie_left", "new", "builder", "grinder", "kicked", "back"],
                           [18, 20, 10, 14, 8, 5, 5, 3, 7])[0]
        players.append((str(uuidlib.UUID(int=1000 + i)), name[:16], kind))
    friends = {}
    for k in range(0, 40, 2):
        a, b = players[k], players[k + 1]
        friends[a[0]] = b
        friends[b[0]] = a
    for uuid, name, kind in players:
        first = now - rnd.randint(2, 70) * DAY_MS if kind not in ("new",) else now - rnd.randint(0, 5) * DAY_MS
        if kind == "back":
            first = now - rnd.randint(45, 70) * DAY_MS
        stop = {"quitter": now - rnd.randint(9, 30) * DAY_MS, "newbie_left": first + rnd.randint(0, 2) * DAY_MS,
                "kicked": now - rnd.randint(8, 20) * DAY_MS}.get(kind, now)
        p_day = {"regular": 0.75, "casual": 0.3, "quitter": 0.6, "newbie_left": 0.9, "new": 0.8, "builder": 0.8,
                 "grinder": 0.85, "kicked": 0.5, "back": 0.5}[kind]
        quests = rnd.randint(0, 3)
        coll = rnd.randint(0, 5)
        wins = losses = 0
        t = first
        while t < min(stop, now):
            day_off = (t - first) // DAY_MS
            if kind == "back" and 10 <= (now - t) // DAY_MS <= 35:
                t += DAY_MS
                continue
            if rnd.random() < p_day or t == first:
                n += 1
                minutes = rnd.randint(8, 25) if kind == "newbie_left" else rnd.randint(20, 140)
                start = t + rnd.randint(15, 21) * 3600_000 + rnd.randint(0, 3600_000)
                if start + minutes * 60000 > now:
                    break
                end = start + minutes * 60000
                server = "minigames" if (kind == "grinder" and rnd.random() < 0.7) or rnd.random() < 0.15 else "survival"
                c = {"cmd:quests": rnd.randint(0, 4) if kind != "newbie_left" else 0, "chat": rnd.randint(0, 40),
                     "stat:walk_cm": rnd.randint(50_000, 900_000), "stat:mob_kills": rnd.randint(0, 60),
                     "stat:deaths": rnd.randint(0, 3), "break:terrain": rnd.randint(0, 900), "break:ore": rnd.randint(0, 80),
                     "place:building": rnd.randint(0, 300) * (8 if kind == "builder" else 1)}
                if rnd.random() < 0.3:
                    c["cmd:home"] = rnd.randint(1, 5)
                if rnd.random() < 0.25:
                    c["cmd:tpa"] = rnd.randint(1, 3)
                if rnd.random() < 0.25 and kind != "newbie_left":
                    c["cmd:collections"] = 1
                if kind == "newbie_left" and rnd.random() < 0.7:
                    c["cmdfail:unknown:spawn"] = rnd.randint(1, 3)
                    c["cmdfail:unknown:rtp"] = rnd.randint(0, 2)
                if rnd.random() < 0.1:
                    c["cmdfail:noperm:fly"] = 1
                moments = []
                q0, c0 = quests, coll
                if kind not in ("newbie_left",):
                    quests += rnd.randint(0, 3)
                    coll += rnd.randint(0, 4)
                w0, l0 = wins, losses
                if server == "minigames":
                    if kind == "grinder" and day_off > 10:
                        losses += rnd.randint(2, 5)
                    else:
                        wins += rnd.randint(0, 3)
                        losses += rnd.randint(0, 3)
                quit_, detail = "quit", None
                last_session = start + 2 * DAY_MS > min(stop, now)
                if last_session and kind == "quitter" and rnd.random() < 0.6:
                    moments.append({"t": end - 50_000, "kind": "death_loss", "detail": f"lava, {rnd.randint(5, 40)} items", "last10": True})
                    moments.append({"t": end, "kind": "rage_quit", "detail": "40 s na dood", "last10": True})
                if last_session and kind == "kicked":
                    quit_, detail = "kick", "anticheat"
                    moments.append({"t": end, "kind": "kicked", "detail": "Vulcan: Jump (A)", "last10": True})
                if kind == "grinder" and losses - wins > 6 and server == "minigames":
                    moments.append({"t": end - 60_000, "kind": "losing_streak", "detail": f"{min(12, losses - wins)} op rij", "last10": True})
                if rnd.random() < 0.07:
                    moments.append({"t": start + 600_000, "kind": "lag_spike", "detail": "ping 650 ms"})
                if rnd.random() < 0.12:
                    moments.append({"t": start + 900_000, "kind": "death_loss", "detail": f"zombie, {rnd.randint(2, 20)} items"})
                social = {}
                partner = friends.get(uuid)
                if partner and rnd.random() < 0.8:
                    social[partner[0]] = {"name": partner[1], "near_s": rnd.randint(min(600, minutes * 30), minutes * 50), "msgs": rnd.randint(0, 12)}
                snaps = {"quests_claimed": {"start": q0, "end": quests}, "collections_discovered": {"start": c0, "end": coll}}
                if server == "minigames":
                    snaps = {"mg:paintball:wins": {"start": w0, "end": wins}, "mg:paintball:losses": {"start": l0, "end": losses}}
                sessions.append({"id": f"fake{n}", "uuid": uuid, "name": name, "server": server, "start": start, "end": end,
                                 "final": True, "quit": quit_, "quit_detail": detail, "brand": rnd.choice(["vanilla", "fabric", "lunarclient"]),
                                 "protocol": 775, "ping_avg": rnd.randint(20, 90), "ping_max": rnd.randint(60, 700 if rnd.random() < 0.1 else 200),
                                 "tps_min": round(rnd.uniform(14, 20), 1), "active_s": int(minutes * 60 * rnd.uniform(0.6, 0.95)),
                                 "afk_s": int(minutes * 60 * rnd.uniform(0.02, 0.3)), "alone_s": rnd.randint(0, minutes * 20),
                                 "counters": c, "moments": moments, "social": social, "snapshots": snaps})
            t += DAY_MS
    by_server = {}
    for s in sessions:
        by_server.setdefault(s["server"], []).append(s)
    for server, rows in by_server.items():
        for i in range(0, len(rows), 150):
            store.ingest({"server": server, "sessions": rows[i:i + 150]})
    for uuid, name, kind in players:
        if kind == "back" and rnd.random() < 0.6:
            try:
                store.label(uuid, rnd.choice(["outside_game", "friends_left", "progress_wall"]), "welcome_back")
            except ValueError:
                pass
    # Login screen (AuthMe): a few who forgot their password, one who got back in, newcomers who left at register.
    h = 3600_000
    events = []
    for i, (uuid, name, kind) in enumerate(p for p in players if p[2] in ("quitter", "casual")):
        if i >= 4:
            break
        base = now - (2 + 3 * i) * h if i < 2 else now - (4 + i) * DAY_MS
        events += [(uuid, name, base, "wrong_password", True, False), (uuid, name, base + 90_000, "wrong_password", True, i == 0),
                   (uuid, name, base + 200_000, "closed", True, False)]
        if i == 3:
            events.append((uuid, name, base + DAY_MS, "ok", True, False))
    for k in range(3):
        u = str(uuidlib.UUID(int=5000 + k))
        events.append((u, f"Nieuw_{k}", now - (k + 1) * 5 * h, "register_cancel", False, False))
    for uuid, name, t, kind, reg, forgot in events:
        store.auth({"uuid": uuid, "name": name, "server": "survival", "t": t, "kind": kind, "registered": reg,
                    "forgot": forgot, "waited_s": rnd.randint(8, 30)})
    return len(sessions)
