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


NO_RECORDING = "This case escalated before the plugin recorded the player's motion; new cases always have one."


class Review:
    def __init__(self, store, scheduler, render_fn, staff: dict | None = None,
                 ban_duration: str | None = None, ban_reason: str | None = None, mem=mem_available_mb,
                 timeline_fn=None):
        self.store = store
        self.scheduler = scheduler
        self.render_fn = render_fn
        self.timeline_fn = timeline_fn  # the video for a case without a motion recording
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
            except Exception as e:  # the motion clip failed: every case still gets a video, the flag timeline
                print(f"review: clip for {case_id} failed: {e!r}", file=sys.stderr)
                case = self.store.load_case(case_id)
                case["status"] = "rendered"
                self._timeline(case_id, case, f"The motion clip could not be made ({type(e).__name__}).")
                case["clip_error"] = repr(e)[:300]
                self.store.save_case(case_id, case)
        return done

    def backfill(self) -> int:
        """Gives every case without a video one (cases from before every case got a video); returns how many."""
        done = 0
        for case_id in self.store.case_ids(None):
            case = self.store.load_case(case_id)
            if case.get("status") == "new" or (case.get("clip") and (self.store.root / "cases" / case["clip"]).exists()):
                continue
            if self.mem() < MIN_FREE_MB:
                break
            try:
                if len(case.get("recording") or []) >= 2:
                    self._render(case_id, case, keep_status=True)
                else:
                    self._timeline(case_id, case, NO_RECORDING)
                    self.store.save_case(case_id, case)
                case["needs_update"] = True
                case["video_unposted"] = bool(case.get("message_id"))  # the bot adds it to the Discord post
                self.store.save_case(case_id, case)
                done += 1
            except Exception as e:
                print(f"review: backfill video for {case_id} failed: {e!r}", file=sys.stderr)
        return done

    def _timeline(self, case_id: str, case: dict, reason: str) -> None:
        if self.timeline_fn is None:
            return
        cp = case.get("checkpoint") or {}
        out = self.store.root / "cases" / f"{case_id}.mp4"
        try:
            self.timeline_fn(cp.get("flags") or [], (cp.get("summary") or {}).get("checks") or {}, caption(case),
                             reason, out)
            case.update(clip=out.name, clip_kind="timeline")
        except Exception as e:
            case["timeline_error"] = repr(e)[:300]
            print(f"review: timeline video for {case_id} failed: {e!r}", file=sys.stderr)

    def _render(self, case_id: str, case: dict, keep_status: bool = False) -> None:
        rec = case.get("recording") or []
        cp = case.get("checkpoint") or {}
        flag_times = [f.get("t") for f in cp.get("flags") or [] if isinstance(f.get("t"), int)]
        ws = clips.windows(rec, flag_times) if len(rec) >= 2 else []
        if not ws:
            if not keep_status:
                case["status"] = "rendered"
            case["clip_error"] = "no motion recording"
            self._timeline(case_id, case, NO_RECORDING)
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
        case.update(clip=out.name, window=w, clip_kind="motion")
        case.pop("clip_error", None)
        if not keep_status:
            case["status"] = "rendered"
        self.store.save_case(case_id, case)

    # -- staff actions ---------------------------------------------------------------------------------------
    def staff_name(self, discord_id: str) -> str | None:
        return self.staff.get(str(discord_id))

    def approve(self, case_id: str, discord_id: str) -> dict:
        """Confirmed Approve from Discord: label + ban command. Returns the updated case. Raises PermissionError
        for someone not on the staff list."""
        staff = self._require(discord_id, case_id, "approve")
        return self._approve(case_id, staff, {"decided_discord": str(discord_id)})

    def approve_site(self, case_id: str, user: str, duration: str | None = None) -> dict:
        """Confirmed Approve on cheats.dbsdw.com by a staff account (its name is the ban's sender), optionally with
        its own ban length."""
        case = self._approve(case_id, user, {"decided_via": "site"}, check_duration(duration or self.ban_duration))
        case["needs_update"] = True
        self.store.save_case(case_id, case)
        return case

    def _approve(self, case_id: str, staff: str, ref: dict, duration: str | None = None) -> dict:
        case = self.store.load_case(case_id)
        if case.get("status") in ("approved", "denied"):
            return case
        duration = duration or self.ban_duration
        command = self._ban_command(case_id, case, staff, "ban", duration, self.ban_reason.format(case=case_id))
        case.update(status="approved", decided_by=staff, decided_at=now(),
                    ban={"command": command["id"], "state": "sent", "duration": duration, "by": staff, "at": now()},
                    **ref)
        self._release(case_id, case, staff)  # banned: the hold record goes (the ban kicks)
        self.store.save_case(case_id, case)
        self._label(case_id, case, "approved", staff, ref.get("decided_discord", "site"))
        return case

    def change_ban_site(self, case_id: str, user: str, duration: str) -> dict:
        """A new ban length for an approved case: LiteBans replaces the active ban with a new one (or bans again
        after an unban). The old ban stays in the case's ban history."""
        duration = check_duration(duration)
        case = self.store.load_case(case_id)
        if case.get("status") != "approved":
            raise ValueError("Alleen een goedgekeurde case heeft een ban om aan te passen.")
        command = self._ban_command(case_id, case, user, "ban", duration,
                                    f"Cheating, ban length changed to {duration} by staff (case {case_id})")
        self._replace_ban(case, {"command": command["id"], "state": "sent", "duration": duration, "by": user,
                                 "at": now(), "kind": "change"})
        self.store.save_case(case_id, case)
        self.store.append("review-log.jsonl", {"time": now(), "case": case_id, "staff": user, "action": "ban_change",
                                               "duration": duration})
        return case

    def unban_site(self, case_id: str, user: str) -> dict:
        """Lifts the ban of an approved case, in the staff member's name. The label stays: the case was judged a
        cheat; an unban is mercy or a mistake, written to the review log either way."""
        case = self.store.load_case(case_id)
        if case.get("status") != "approved":
            raise ValueError("Alleen een goedgekeurde case heeft een ban om op te heffen.")
        if (case.get("ban") or {}).get("state") in ("unban_sent", "unbanned"):
            return case
        command = self._ban_command(case_id, case, user, "unban", "", f"Unbanned by staff on the staff site (case {case_id})")
        self._replace_ban(case, {"command": command["id"], "state": "unban_sent", "by": user, "at": now(), "kind": "unban"})
        self.store.save_case(case_id, case)
        self.store.append("review-log.jsonl", {"time": now(), "case": case_id, "staff": user, "action": "unban"})
        return case

    def _ban_command(self, case_id: str, case: dict, staff: str, kind: str, duration: str, reason: str) -> dict:
        cp = case.get("checkpoint") or {}
        player, server = str(cp.get("player", "")), str(cp.get("server", "survival"))
        if not NAME.match(player) or not NAME.match(staff):
            raise ValueError("bad player or staff name")
        command = {"id": uuid.uuid4().hex, "type": kind, "case": case_id, "player": player, "staff": staff,
                   "reason": re.sub(r"[^A-Za-z0-9 ,.()_:'-]", "", reason)[:100]}
        if kind == "ban":
            command["duration"] = duration
        self.store.push_command(server, command)
        return command

    @staticmethod
    def _replace_ban(case: dict, ban: dict) -> None:
        if case.get("ban"):
            case.setdefault("ban_history", []).append(case["ban"])
        case["ban"] = ban
        case["needs_update"] = True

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
        self._release(case_id, case, staff)
        self.store.save_case(case_id, case)
        self._label(case_id, case, "denied", staff, ref.get("decided_discord", "site"))
        return case

    def release_site(self, case_id: str, user: str) -> dict:
        """Lifts the hold (survival limits or the minigames review box) without deciding the case."""
        case = self.store.load_case(case_id)
        hold = case.get("hold") or {}
        if hold.get("state") not in ("active", "release_failed"):
            raise ValueError("Deze speler is niet (meer) beperkt.")
        self._release(case_id, case, user)
        case["needs_update"] = True
        self.store.save_case(case_id, case)
        self.store.append("review-log.jsonl", {"time": now(), "case": case_id, "staff": user, "action": "release"})
        return case

    def _release(self, case_id: str, case: dict, staff: str) -> None:
        """Sends the plugin the command to end the player's hold, when there is one."""
        hold = case.get("hold") or {}
        if hold.get("state") not in ("active", "release_failed") or not hold.get("uuid"):
            return
        server = str(hold.get("server") or (case.get("checkpoint") or {}).get("server", "survival"))
        command = {"id": uuid.uuid4().hex, "type": "release", "case": case_id, "uuid": hold["uuid"],
                   "player": hold.get("player"), "staff": staff}
        self.store.push_command(server, command)
        hold.update(state="release_sent", release={"command": command["id"], "by": staff, "at": now()})
        case["hold"] = hold

    def remind_holds(self, after_ms: int = 24 * 3600 * 1000) -> int:
        """A notice in the review channel for every player held longer than a day without a decision."""
        n = 0
        for case_id in self.store.case_ids():
            case = self.store.load_case(case_id)
            hold = case.get("hold") or {}
            if (hold.get("state") != "active" or case.get("status") in ("approved", "denied")
                    or case.get("hold_reminded") or now() - int(hold.get("since") or case.get("received") or now()) < after_ms):
                continue
            where = "in the review box" if hold.get("trip") and hold.get("server") != "survival" else "limited on survival"
            self.store.push_notice(f"Reminder: {hold.get('player')} is still {where} for case {case_id} "
                                   f"(over 24 h). Please Approve or Deny.")
            case["hold_reminded"] = now()
            self.store.save_case(case_id, case)
            n += 1
        return n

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
        if result.get("type") == "release":
            hold = case.get("hold") or {}
            if (hold.get("release") or {}).get("command") != result.get("id"):
                return None
            hold["state"] = "released" if result.get("ok") else "release_failed"
            hold["release"]["detail"] = str(result.get("detail", ""))[:200]
            hold["release"]["done_at"] = now()
            case["hold"] = hold
            case["needs_update"] = True
            self.store.save_case(case_id, case)
            return case_id
        ban = case.get("ban") or {}
        if ban.get("command") != result.get("id"):
            return None
        unban = ban.get("kind") == "unban"
        ok = bool(result.get("ok"))
        ban.update(state=("unbanned" if ok else "unban_failed") if unban else ("done" if ok else "failed"),
                   detail=str(result.get("detail", ""))[:200], done_at=now())
        case["ban"] = ban
        case["needs_update"] = True
        self.store.save_case(case_id, case)
        if ok and not unban:  # the server confirmed the ban: tell #punishments, in the style of the other posts
            self.store.push_punishment(self.punishment_text(case_id, case, ban))
        return case_id

    def punishment_text(self, case_id: str, case: dict, ban: dict) -> str:
        """The #punishments description of a confirmed ban: "<player> was banned by <staff> due to:\n- reason"."""
        player = str((case.get("checkpoint") or {}).get("player", "?"))
        staff = str(ban.get("by", "?"))
        mention = next((f"<@{d}>" for d, name in self.staff.items() if name == staff), f"**{staff}**")
        reason = self.ban_reason.format(case=case_id)
        if ban.get("kind") == "change":
            reason = f"Ban length changed to {ban.get('duration')}"
        text = f"**{player}** was banned by {mention} due to:\n\u2022 {reason}"
        seconds = duration_seconds(str(ban.get("duration", "")))
        if seconds:
            text += f"\n\nTheir punishment will expire <t:{int(time.time()) + seconds}:R>!"
        return text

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


def duration_seconds(duration: str) -> int | None:
    """Seconds in a LiteBans length like 30d; None for permanent."""
    m = re.match(r"^(\d+)([smhdwMy])$", duration)
    if not m:
        return None
    return int(m.group(1)) * {"s": 1, "m": 60, "h": 3600, "d": 86400, "w": 604800, "M": 2592000, "y": 31536000}[m.group(2)]


def check_duration(duration: str) -> str:
    d = str(duration or "").strip()
    if not DURATION.match(d):
        raise ValueError("Bantijd: een getal met s, m, h, d, w, M of y (bv. 7d, 30d, 1y), of permanent.")
    return d


def caption(case: dict) -> list[str]:
    cp = case.get("checkpoint") or {}
    s = cp.get("summary") or {}
    a = case.get("answer") or {}
    top = sorted((s.get("checks") or {}).items(), key=lambda kv: -(kv[1].get("max_vl", 0) / max(1, kv[1].get("punish_vl") or 1)))
    checks = ", ".join(f"{k} {v.get('max_vl')}/{v.get('punish_vl')}" for k, v in top[:5])
    more = f" +{len(top) - 5}" if len(top) > 5 else ""
    ping = s.get("ping_avg")
    ping = f"{round(ping)} ms" if isinstance(ping, (int, float)) else "?"
    trip = cp.get("trip")
    score = (f"THRESHOLD {trip.get('score')} flags/{trip.get('window_seconds')} s" if trip
             else f"real cheat {round(100 * a.get('real_cheat', 0))}%")
    line1 = f"{cp.get('player')} on {cp.get('server')} · {score} · case {cp.get('id')}"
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
        length = f" ({ban['duration']})" if ban.get("duration") else ""
        state = {"sent": f"ban{length} sent to the server", "done": f"banned{length}",
                 "failed": f"ban FAILED: {ban.get('detail', '')}", "unban_sent": "unban sent to the server",
                 "unbanned": f"unbanned by {ban.get('by')}", "unban_failed": f"unban FAILED: {ban.get('detail', '')}"}
        changed = f" · length changed by {ban.get('by')}" if ban.get("kind") == "change" else ""
        footer = f"Approved by {case.get('decided_by')} · {state.get(ban.get('state'), '')}{changed}"
    elif status == "denied":
        footer = f"Denied by {case.get('decided_by')}: confirmed false alarm"
    else:
        footer = "Approve bans (after a second click) in the name of the staff member who confirms."
    trip = cp.get("trip")
    fields = []
    if trip:
        fields.append(("Real cheat", f"threshold: {trip.get('score')} weighted flags in {trip.get('window_seconds')} s "
                                     f"(limit {trip.get('threshold')}); the model was skipped"))
    else:
        fields.append(("Real cheat", f"{round(100 * a.get('real_cheat', 0))}% (false alarm {round(100 * a.get('false_alarm', 0))}%)"))
    hold_text = hold_line(case.get("hold"))
    if hold_text:
        fields.append(("Hold", hold_text))
    evidence = case.get("evidence") or []
    if evidence:
        last = evidence[-1]
        fields.append(("More evidence", f"{len(evidence)} later checkpoint(s), {sum(e.get('flags') or 0 for e in evidence)} "
                                        f"flags; last {round(100 * ((last.get('answer') or {}).get('real_cheat') or 0))}%"))
    return {
        "title": ("AUTO threshold: " if trip else "Possible cheater: ") + str(cp.get("player")),
        "description": "\n".join(lines[:8]) or "No findings.",
        "fields": fields + [
            ("Server", str(cp.get("server"))),
            ("Checks", ", ".join(f"{k} ×{v.get('count')} (VL {v.get('max_vl')}/{v.get('punish_vl')})"
                                 for k, v in (s.get("checks") or {}).items())[:1000] or "-"),
            ("Ping / TPS", f"{round(s['ping_avg']) if isinstance(s.get('ping_avg'), (int, float)) else '?'} ms / {s.get('tps_min', '?')}"),
            ("Client", f"{s.get('brand', '?')} (protocol {s.get('protocol', '?')})"),
            ("Clip", "flag timeline (no motion recording)" if case.get("clip_kind") == "timeline"
             else (case.get("window") or {}).get("summary") or case.get("clip_error") or "-"),
        ],
        "footer": footer,
        "closed": status in ("approved", "denied"),
        "case": cp.get("id"),
    }


KIND_TEXT = {"combat": "no PvP, sent to spawn", "movement": "no elytra/pearls", "packet": "no containers/drops/pay/sell"}


def hold_line(hold: dict | None) -> str | None:
    """What the player cannot do now, for the embed and the site."""
    if not hold:
        return None
    state = {"active": "ACTIVE", "shadow": "shadow mode (not applied)", "release_sent": "lifting...",
             "released": f"lifted by {(hold.get('release') or {}).get('by', '?')}",
             "release_failed": "lift FAILED"}.get(hold.get("state"), hold.get("state") or "?")
    if hold.get("server") not in (None, "survival") and (hold.get("trip") or hold.get("box")):
        what = "out of the game, in the review box"
    else:
        what = ", ".join(KIND_TEXT.get(k, k) for k in hold.get("kinds") or []) + ", no /tpa"
    return f"{state}: {what}"


def load_staff(path: Path) -> dict:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return {str(k): str(v) for k, v in data.items() if NAME.match(str(v))}
    except (OSError, ValueError):
        return {}


def now() -> int:
    return int(time.time() * 1000)
