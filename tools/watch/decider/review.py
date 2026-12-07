"""Staff review of escalated cases, without any Discord code (discord_bot.py is the thin Discord layer).

A case moves: new -> rendered (clip made) -> posted (in the review channel) -> approved / denied, with
more_info in between. Approve pushes a LiteBans ban command for the plugin to run on the server, in the
name of the staff member who confirmed it, and stores a label; Deny stores a "confirmed false alarm" label.
"""
from __future__ import annotations

import json
import os
import re
import sys
import time
import uuid
from pathlib import Path

import clips
import prompt

NAME = re.compile(r"^[A-Za-z0-9_]{1,16}$")
DURATION = re.compile(r"^(permanent|\d{1,4}[smhdwMy])$")
MIN_FREE_MB = 500


def mem_available_mb() -> int:
    """Host memory available (the container sees the host's /proc/meminfo)."""
    try:
        for line in open("/proc/meminfo"):
            if line.startswith("MemAvailable:"):
                return int(line.split()[1]) // 1024
    except OSError:
        pass
    return 1 << 20


class Review:
    def __init__(self, store, scheduler, render_fn, staff: dict | None = None,
                 ban_duration: str | None = None, ban_reason: str | None = None, mem=mem_available_mb):
        self.store = store
        self.scheduler = scheduler
        self.render_fn = render_fn
        self.staff = staff if staff is not None else load_staff(store.root / "staff.json")
        self.ban_duration = ban_duration or os.environ.get("WATCH_BAN_DURATION", "30d")
        self.ban_reason = ban_reason or os.environ.get("WATCH_BAN_REASON", "Cheating (staff review, case {case})")
        if not DURATION.match(self.ban_duration):
            raise ValueError(f"bad ban duration {self.ban_duration!r}")
        self.mem = mem

    # -- rendering -------------------------------------------------------------------------------------------
    def process_new(self) -> int:
        """Renders every new case; returns how many were rendered. Waits while the host is low on memory."""
        done = 0
        for case_id in self.store.case_ids("new"):
            if self.mem() < MIN_FREE_MB:
                print(f"review: host has under {MIN_FREE_MB} MB free, clips wait", file=sys.stderr)
                break
            case = self.store.load_case(case_id)
            try:
                self._render(case_id, case)
                done += 1
            except Exception as e:  # keep the case; staff can still judge it without a clip
                case["status"] = "rendered"
                case["clip_error"] = repr(e)[:300]
                self.store.save_case(case_id, case)
                print(f"review: clip for {case_id} failed: {e!r}", file=sys.stderr)
        return done

    def _render(self, case_id: str, case: dict) -> None:
        rec = case.get("recording") or []
        cp = case.get("checkpoint") or {}
        flag_times = [f.get("t") for f in cp.get("flags") or [] if isinstance(f.get("t"), int)]
        ws = clips.windows(rec, flag_times)
        if not ws:
            case["status"] = "rendered"
            case["clip_error"] = "no recording (the player was not at alert or close yet)"
            self.store.save_case(case_id, case)
            return
        pick = clips.fallback_pick(ws)
        if len(ws) > 1:
            try:
                state = {"rules": prompt.RULES[:1], "player": cp.get("player"),
                         "case_findings": prompt.findings(cp.get("summary") or {}, None)[0]}
                probs = self.scheduler.decide(state, {"best_clip": prompt.clip_question(ws)}, "normal")["best_clip"]
                pick = int(max(probs, key=probs.get)) - 1
                case["best_clip"] = probs
            except Exception as e:
                case["best_clip_error"] = repr(e)[:200]
        w = ws[pick]
        out = self.store.root / "cases" / f"{case_id}.mp4"
        self.render_fn(rec[w["start"]:w["end"]], flag_times, caption(case), out)
        case.update(status="rendered", clip=out.name, window=w)
        self.store.save_case(case_id, case)

    # -- staff actions ---------------------------------------------------------------------------------------
    def staff_name(self, discord_id: str) -> str | None:
        return self.staff.get(str(discord_id))

    def approve(self, case_id: str, discord_id: str) -> dict:
        """Confirmed Approve from Discord: label + ban command. Returns the updated case. Raises PermissionError
        for someone not on the staff list."""
        staff = self._require(discord_id, case_id, "approve")
        return self._approve(case_id, staff, {"decided_discord": str(discord_id)})

    def approve_site(self, case_id: str, user: str) -> dict:
        """Confirmed Approve on cheats.dbsdw.com by a staff account (its name is the ban's sender)."""
        case = self._approve(case_id, user, {"decided_via": "site"})
        case["needs_update"] = True
        self.store.save_case(case_id, case)
        return case

    def _approve(self, case_id: str, staff: str, ref: dict) -> dict:
        case = self.store.load_case(case_id)
        if case.get("status") in ("approved", "denied"):
            return case
        cp = case.get("checkpoint") or {}
        player, server = str(cp.get("player", "")), str(cp.get("server", "survival"))
        if not NAME.match(player) or not NAME.match(staff):
            raise ValueError("bad player or staff name")
        reason = re.sub(r"[^A-Za-z0-9 ,.()_:'-]", "", self.ban_reason.format(case=case_id))[:100]
        command = {"id": uuid.uuid4().hex, "type": "ban", "case": case_id, "player": player, "staff": staff,
                   "duration": self.ban_duration, "reason": reason}
        self.store.push_command(server, command)
        case.update(status="approved", decided_by=staff, decided_at=now(),
                    ban={"command": command["id"], "state": "sent"}, **ref)
        self.store.save_case(case_id, case)
        self._label(case_id, case, "approved", staff, ref.get("decided_discord", "site"))
        return case

    def deny(self, case_id: str, discord_id: str) -> dict:
        staff = self._require(discord_id, case_id, "deny")
        return self._deny(case_id, staff, {"decided_discord": str(discord_id)})

    def deny_site(self, case_id: str, user: str) -> dict:
        case = self._deny(case_id, user, {"decided_via": "site"})
        case["needs_update"] = True
        self.store.save_case(case_id, case)
        return case

    def _deny(self, case_id: str, staff: str, ref: dict) -> dict:
        case = self.store.load_case(case_id)
        if case.get("status") in ("approved", "denied"):
            return case
        case.update(status="denied", decided_by=staff, decided_at=now(), **ref)
        self.store.save_case(case_id, case)
        self._label(case_id, case, "denied", staff, ref.get("decided_discord", "site"))
        return case

    def more_info(self, case_id: str, discord_id: str) -> dict:
        return self._more_info(case_id, self._require(discord_id, case_id, "more_info"))

    def more_info_site(self, case_id: str, user: str) -> dict:
        return self._more_info(case_id, user)

    def _more_info(self, case_id: str, staff: str) -> dict:
        case = self.store.load_case(case_id)
        cp = case.get("checkpoint") or {}
        self.store.push_command(str(cp.get("server", "survival")), {
            "id": uuid.uuid4().hex, "type": "level", "uuid": cp.get("uuid"), "player": cp.get("player"),
            "level": "close"})
        case.setdefault("more_info", []).append({"by": staff, "at": now()})
        self.store.save_case(case_id, case)
        self.store.append("review-log.jsonl", {"time": now(), "case": case_id, "staff": staff, "action": "more_info"})
        return case

    def command_result(self, result: dict) -> str | None:
        """The plugin ran a command; for a ban, record the outcome on the case. Returns the case id."""
        case_id = str(result.get("case", ""))
        if not case_id or not self.store.has_case(case_id):
            return None
        case = self.store.load_case(case_id)
        ban = case.get("ban") or {}
        if ban.get("command") != result.get("id"):
            return None
        ban.update(state="done" if result.get("ok") else "failed", detail=str(result.get("detail", ""))[:200],
                   at=now())
        case["ban"] = ban
        case["needs_update"] = True
        self.store.save_case(case_id, case)
        return case_id

    def _require(self, discord_id: str, case_id: str, action: str) -> str:
        staff = self.staff_name(discord_id)
        if staff is None:
            self.store.append("review-log.jsonl", {"time": now(), "case": case_id, "discord": str(discord_id),
                                                   "action": action, "refused": "not on the staff list"})
            raise PermissionError("not on the staff list")
        return staff

    def _label(self, case_id: str, case: dict, label: str, staff: str, discord_id: str) -> None:
        cp = case.get("checkpoint") or {}
        row = {"time": now(), "case": case_id, "uuid": cp.get("uuid"), "player": cp.get("player"), "label": label,
               "staff": staff, "discord": str(discord_id), "answer": case.get("answer"), "summary": cp.get("summary")}
        self.store.append("labels.jsonl", row)
        self.store.append("review-log.jsonl", {"time": now(), "case": case_id, "staff": staff, "action": label})


def caption(case: dict) -> list[str]:
    cp = case.get("checkpoint") or {}
    s = cp.get("summary") or {}
    a = case.get("answer") or {}
    top = sorted((s.get("checks") or {}).items(), key=lambda kv: -(kv[1].get("max_vl", 0) / max(1, kv[1].get("punish_vl") or 1)))
    checks = ", ".join(f"{k} {v.get('max_vl')}/{v.get('punish_vl')}" for k, v in top[:5])
    more = f" +{len(top) - 5}" if len(top) > 5 else ""
    ping = s.get("ping_avg")
    ping = f"{round(ping)} ms" if isinstance(ping, (int, float)) else "?"
    line1 = f"{cp.get('player')} on {cp.get('server')} · real cheat {round(100 * a.get('real_cheat', 0))}% · case {cp.get('id')}"
    line2 = f"{checks}{more} · ping {ping} · client {s.get('brand', '?')}"
    return [line1, line2]


def embed_fields(case: dict) -> dict:
    """What the Discord embed shows, as plain data (tested without Discord)."""
    cp = case.get("checkpoint") or {}
    s = cp.get("summary") or {}
    a = case.get("answer") or {}
    lines, strong, weak = prompt.findings(s, None)
    status = case.get("status")
    if status == "approved":
        ban = case.get("ban") or {}
        state = {"sent": "ban sent to the server", "done": "ban done", "failed": f"ban FAILED: {ban.get('detail', '')}"}
        footer = f"Approved by {case.get('decided_by')} · {state.get(ban.get('state'), '')}"
    elif status == "denied":
        footer = f"Denied by {case.get('decided_by')}: confirmed false alarm"
    else:
        footer = "Approve bans (after a second click) in the name of the staff member who confirms."
    return {
        "title": f"Possible cheater: {cp.get('player')}",
        "description": "\n".join(lines[:8]) or "No findings.",
        "fields": [
            ("Real cheat", f"{round(100 * a.get('real_cheat', 0))}% (false alarm {round(100 * a.get('false_alarm', 0))}%)"),
            ("Server", str(cp.get("server"))),
            ("Checks", ", ".join(f"{k} ×{v.get('count')} (VL {v.get('max_vl')}/{v.get('punish_vl')})"
                                 for k, v in (s.get("checks") or {}).items())[:1000] or "-"),
            ("Ping / TPS", f"{round(s['ping_avg']) if isinstance(s.get('ping_avg'), (int, float)) else '?'} ms / {s.get('tps_min', '?')}"),
            ("Client", f"{s.get('brand', '?')} (protocol {s.get('protocol', '?')})"),
            ("Clip", (case.get("window") or {}).get("summary") or case.get("clip_error") or "-"),
        ],
        "footer": footer,
        "closed": status in ("approved", "denied"),
        "case": cp.get("id"),
    }


def load_staff(path: Path) -> dict:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return {str(k): str(v) for k, v in data.items() if NAME.match(str(v))}
    except (OSError, ValueError):
        return {}


def now() -> int:
    return int(time.time() * 1000)
