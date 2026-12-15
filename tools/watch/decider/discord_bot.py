"""The review bot: posts rendered cases to the staff review channel with Approve / Deny / More info.

Runs in its own thread and asyncio loop next to the decider. It uses the gateway (no public port).
Settings (environment):
    DISCORD_TOKEN_FILE      file holding the bot token (never in git or env dumps)
    DISCORD_CHANNEL_ID      the staff-only review channel
    DISCORD_STAFF_ROLE_ID   optional: only members with this role may press buttons
    DISCORD_PING            optional: mentions put on every new case, e.g. "<@123> <@456>"
    WATCH_SITE_URL          optional: staff.dbsdw.com; posts get a "3D replay" link button to the case page
    PUNISHMENTS_CHANNEL_ID  optional: #punishments; every ban the server confirmed is posted there
    PULSE_CHANNEL_ID        optional: the staff channel #pulse for the weekly player report (pulse_report.py)
    CLAIMS_CHANNEL_ID       optional: #base-claims; every base detection (claims.py) with Confirm / Deny
The staff list (data/staff.json: {"<discord user id>": "<minecraft name>"}) decides who may act and in whose
name a ban runs; a press by anyone else does nothing and is logged.
"""
from __future__ import annotations

import asyncio
import datetime
import io
import os
import sys
import threading
import time
from pathlib import Path

import discord

import review as reviews

COLOR_OPEN, COLOR_APPROVED, COLOR_DENIED = 0xE67E22, 0xC0392B, 0x27AE60
PUNISH_COLOR = 1991605  # the colour of the posts already in #punishments


def make_embed(case: dict) -> discord.Embed:
    data = reviews.embed_fields(case)
    status = case.get("status")
    color = COLOR_APPROVED if status == "approved" else COLOR_DENIED if status == "denied" else COLOR_OPEN
    e = discord.Embed(title=data["title"], description=data["description"], color=color)
    for name, value in data["fields"]:
        e.add_field(name=name, value=value[:1024] or "-", inline=name not in ("Checks", "Clip"))
    e.set_footer(text=f"{data['footer']} · case {data['case']}")
    return e


SITE_URL = os.environ.get("WATCH_SITE_URL", "").rstrip("/")


def buttons(case_id: str, closed: bool) -> discord.ui.View:
    v = discord.ui.View(timeout=None)
    if SITE_URL:
        v.add_item(discord.ui.Button(label="3D replay", style=discord.ButtonStyle.link, url=f"{SITE_URL}/cases/{case_id}/3d",
                                     emoji="🧊"))
    v.add_item(discord.ui.Button(label="Approve", style=discord.ButtonStyle.danger,
                                 custom_id=f"watch:approve:{case_id}", disabled=closed))
    v.add_item(discord.ui.Button(label="Deny", style=discord.ButtonStyle.success,
                                 custom_id=f"watch:deny:{case_id}", disabled=closed))
    v.add_item(discord.ui.Button(label="More info", style=discord.ButtonStyle.secondary,
                                 custom_id=f"watch:more:{case_id}", disabled=closed))
    return v


def claim_view(data: dict) -> discord.ui.View:
    v = discord.ui.View(timeout=None)
    styles = {"success": discord.ButtonStyle.success, "danger": discord.ButtonStyle.danger}
    for b in data["buttons"]:
        if "url" in b:
            v.add_item(discord.ui.Button(label=b["label"], style=discord.ButtonStyle.link, url=b["url"], emoji=b.get("emoji")))
        else:
            v.add_item(discord.ui.Button(label=b["label"], style=styles.get(b["style"], discord.ButtonStyle.secondary),
                                         custom_id=b["custom_id"], disabled=b.get("disabled", False)))
    return v


def claim_discord_embed(data: dict) -> discord.Embed:
    e = discord.Embed(title=data["title"], description=data["description"], color=data["color"])
    for name, value, inline in data["fields"]:
        e.add_field(name=name, value=value[:1024] or "-", inline=inline)
    e.set_footer(text=data["footer"])
    return e


class ReviewBot(discord.Client):
    def __init__(self, review: reviews.Review, store, channel_id: int, role_id: int | None, pulse=None, claims=None):
        super().__init__(intents=discord.Intents.default())
        self.review, self.store = review, store
        self.channel_id, self.role_id = channel_id, role_id
        self.pulse = pulse  # pulse_report.Reporter or None
        self.claims = claims  # (ClaimsStore, picture_fn(det) -> png bytes) or None

    async def setup_hook(self):
        self.loop.create_task(self.poll())

    async def poll(self):
        await self.wait_until_ready()
        channel = self.get_channel(self.channel_id) or await self.fetch_channel(self.channel_id)
        while not self.is_closed():
            try:
                self.review.remind_holds()
                for notice in self.store.pop_notices():
                    await channel.send(notice["text"], allowed_mentions=discord.AllowedMentions.none())
                await self.post_punishments()
                await self.post_new(channel)
                await self.refresh(channel)
                await self.post_pulse()
                await self.post_claims()
            except Exception as e:
                print(f"bot: poll error {e!r}", file=sys.stderr)
            await asyncio.sleep(15)

    async def post_punishments(self):
        """Confirmed bans go to #punishments (PUNISHMENTS_CHANNEL_ID), shaped like the posts already there."""
        target = os.environ.get("PUNISHMENTS_CHANNEL_ID")
        if not target:
            return
        items = self.store.pop_punishments()
        if not items:
            return
        channel = self.get_channel(int(target)) or await self.fetch_channel(int(target))
        guild = getattr(channel, "guild", None)
        for item in items:
            e = discord.Embed(description=item["text"], color=PUNISH_COLOR,
                              timestamp=datetime.datetime.fromtimestamp(item["time"] / 1000, datetime.timezone.utc))
            e.set_footer(text=guild.name if guild else "DBSDW", icon_url=guild.icon.url if guild and guild.icon else None)
            await channel.send(embed=e, allowed_mentions=discord.AllowedMentions.none())

    async def post_new(self, channel):
        for case_id in self.store.case_ids("rendered"):
            case = self.store.load_case(case_id)
            clip = case.get("clip")
            path = self.store.root / "cases" / clip if clip else None
            files = [discord.File(path, filename=f"{case_id}.mp4")] if path and path.exists() else []
            ping = os.environ.get("DISCORD_PING", "")
            msg = await channel.send(content=ping or None, embed=make_embed(case), view=buttons(case_id, False),
                                     files=files, allowed_mentions=discord.AllowedMentions(users=True))
            case = self.store.load_case(case_id)
            case.update(status="posted", message_id=msg.id, site_link=bool(SITE_URL))
            self.store.save_case(case_id, case)

    async def refresh(self, channel):
        for case_id in self.store.case_ids():
            case = self.store.load_case(case_id)
            if not case.get("message_id"):
                continue
            # needs_update: a decision changed the post; site_link: posts from before the site get the 3D button
            stale_link = bool(SITE_URL) and not case.get("site_link")
            if case.get("needs_update") or stale_link:
                try:
                    msg = await channel.fetch_message(case["message_id"])
                except discord.NotFound:  # the post was deleted: stop trying
                    msg = None
                closed = case.get("status") in ("approved", "denied")
                clip = case.get("clip")
                path = self.store.root / "cases" / clip if clip else None
                extra = {}
                if case.get("video_unposted") and path and path.exists():  # a video made after the post
                    extra["attachments"] = [discord.File(path, filename=f"{case_id}.mp4")]
                if msg is not None:
                    await msg.edit(embed=make_embed(case), view=buttons(case_id, closed), **extra)
                case = self.store.load_case(case_id)
                case["needs_update"] = False
                case.pop("video_unposted", None)
                case["site_link"] = bool(SITE_URL)
                self.store.save_case(case_id, case)

    async def post_pulse(self):
        """Posts weekly Pulse reports that are not posted yet to #pulse (PULSE_CHANNEL_ID)."""
        import pulse_report
        target = pulse_report.channel_id()
        if self.pulse is None or target is None:
            return
        channel = self.get_channel(target) or await self.fetch_channel(target)
        await self.post_lockouts(channel)
        for rep in self.pulse.pending():
            parts = pulse_report.text_parts(rep["data"])
            e = discord.Embed(title=parts["title"], description=parts["description"], color=0x5B8C5A)
            for name, value in parts["fields"]:
                e.add_field(name=name, value=value or "-", inline=False)
            e.set_footer(text="DbsdwPulse · cijfers van de plugin, redenen van het lokale model · niets gebeurt automatisch")
            view = None
            if SITE_URL:
                view = discord.ui.View(timeout=None)
                view.add_item(discord.ui.Button(label="Open Pulse", style=discord.ButtonStyle.link,
                                                url=f"{SITE_URL}/pulse/reports/{rep['week']}", emoji="📈"))
            msg = await channel.send(embed=e, view=view, allowed_mentions=discord.AllowedMentions.none())
            self.pulse.mark_posted(rep["id"], msg.id)

    async def post_lockouts(self, channel):
        """#pulse: a player cannot log in (forgotten AuthMe password); the post gets a tick once they are back in."""
        import pulse_report
        now = int(time.time() * 1000)
        for r in self.pulse.lockout_alerts(now):
            view = None
            if SITE_URL:
                view = discord.ui.View(timeout=None)
                view.add_item(discord.ui.Button(label="Speler in Pulse", style=discord.ButtonStyle.link,
                                                url=f"{SITE_URL}/pulse/players/{r['uuid']}", emoji="🔑"))
            msg = await channel.send(pulse_report.lockout_text(r), view=view, allowed_mentions=discord.AllowedMentions.none())
            self.pulse.mark_alert(r["uuid"], r["since"], msg.id, now)
        for a in self.pulse.solved_alerts():
            if a["message_id"]:
                try:
                    msg = await channel.fetch_message(a["message_id"])
                    if not msg.content.startswith("✅"):
                        await msg.edit(content="✅ ~~" + msg.content.replace("\n", "~~\n", 1).replace("🔑 ", "", 1)
                                       + f"\nWeer binnen <t:{a['back'] // 1000}:R>.")
                except discord.NotFound:
                    pass
            self.pulse.mark_solved(a["uuid"], a["since"], now)

    async def post_claims(self):
        """#base-claims: new detections get a post; decisions on the site or in game edit it."""
        import claims_discord
        target = os.environ.get("CLAIMS_CHANNEL_ID")
        if not target or self.claims is None:
            return
        store, picture_fn = self.claims
        channel = self.get_channel(int(target)) or await self.fetch_channel(int(target))
        for det in store.detections():
            status = det.get("status")
            # rev: changes after the decision (staff added chunks to a confirmed base)
            if det.get("posted_status") == status and det.get("posted_rev", 0) == det.get("rev", 0):
                continue
            data = claims_discord.claim_embed(det, SITE_URL)
            embed = claim_discord_embed(data)
            if not det.get("message_id"):
                if status != "pending":
                    store.update(det["id"], posted_status=status, posted_rev=det.get("rev", 0))  # handled before the bot saw it
                    continue
                files = []
                try:
                    png = await asyncio.to_thread(picture_fn, det)
                    files = [discord.File(io.BytesIO(png), filename=f"{det['id']}.png")]
                    embed.set_image(url=f"attachment://{det['id']}.png")
                except Exception as e:
                    print(f"bot: claim picture failed: {e!r}", file=sys.stderr)
                msg = await channel.send(embed=embed, view=claim_view(data), files=files,
                                         allowed_mentions=discord.AllowedMentions.none())
                store.update(det["id"], message_id=msg.id, posted_status=status, posted_rev=det.get("rev", 0))
            else:
                try:
                    msg = await channel.fetch_message(det["message_id"])
                    if msg.embeds and msg.embeds[0].image and msg.embeds[0].image.url:
                        embed.set_image(url=msg.embeds[0].image.url)
                    await msg.edit(embed=embed, view=claim_view(data))
                except discord.NotFound:
                    pass
                store.update(det["id"], posted_status=status, posted_rev=det.get("rev", 0))

    async def on_claim_interaction(self, interaction: discord.Interaction, action: str, det_id: str):
        import claims_discord
        user = str(interaction.user.id)
        staff = self.review.staff_name(user) if self.review else None
        if not self.allowed(interaction.user) or staff is None or self.claims is None:
            await interaction.response.send_message("You are not on the staff list.", ephemeral=True)
            return
        store = self.claims[0]
        det = store.get(det_id)
        if det is None:
            await interaction.response.send_message("This detection no longer exists.", ephemeral=True)
            return
        try:
            if action == "confirm":
                sure = discord.ui.View(timeout=120)
                sure.add_item(discord.ui.Button(label=f"Sure? Protect {len(det['chunks'])} chunks",
                                                style=discord.ButtonStyle.success, custom_id=f"claims:sure:{det_id}"))
                await interaction.response.send_message(
                    f"This protects the base of **{det.get('ownerName') or det['owner']}** against claimed players, in "
                    f"the name of **{staff}**. Untick single chunks on the site instead if some are wrong.", view=sure,
                    ephemeral=True)
                return
            det = store.decide(det_id, "discord:" + staff, "confirm" if action == "sure" else "deny")
        except ValueError as e:
            await interaction.response.send_message(str(e), ephemeral=True)
            return
        data = claims_discord.claim_embed(det, SITE_URL)
        if action == "sure":
            await interaction.response.edit_message(content="Protected: claimed players can no longer raid this base.", view=None)
        else:
            await interaction.response.send_message("Denied.", ephemeral=True)
        if det.get("message_id"):
            channel = self.get_channel(int(os.environ["CLAIMS_CHANNEL_ID"]))
            try:
                msg = await channel.fetch_message(det["message_id"])
                embed = claim_discord_embed(data)
                if msg.embeds and msg.embeds[0].image and msg.embeds[0].image.url:
                    embed.set_image(url=msg.embeds[0].image.url)
                await msg.edit(embed=embed, view=claim_view(data))
                store.update(det_id, posted_status=det["status"], posted_rev=det.get("rev", 0))
            except discord.NotFound:
                pass

    def allowed(self, member) -> bool:
        if self.role_id is None:
            return True
        return any(r.id == self.role_id for r in getattr(member, "roles", []))

    async def on_interaction(self, interaction: discord.Interaction):
        cid = (interaction.data or {}).get("custom_id", "")
        if cid.startswith("claims:"):
            _, action, det_id = cid.split(":", 2)
            return await self.on_claim_interaction(interaction, action, det_id)
        if not cid.startswith("watch:"):
            return
        _, action, case_id = cid.split(":", 2)
        user = str(interaction.user.id)
        if not self.allowed(interaction.user) or self.review.staff_name(user) is None:
            self.store.append("review-log.jsonl", {"time": reviews.now(), "case": case_id, "discord": user,
                                                   "action": action, "refused": "no staff role or not listed"})
            await interaction.response.send_message("You are not on the staff list for reviews.", ephemeral=True)
            return
        try:
            if action == "approve":
                case = self.store.load_case(case_id)
                player = (case.get("checkpoint") or {}).get("player")
                confirm = discord.ui.View(timeout=120)
                confirm.add_item(discord.ui.Button(label=f"Sure? Ban {player} ({self.review.ban_duration})",
                                                   style=discord.ButtonStyle.danger,
                                                   custom_id=f"watch:confirm:{case_id}"))
                await interaction.response.send_message(
                    f"This bans **{player}** for {self.review.ban_duration} in the name of "
                    f"**{self.review.staff_name(user)}**.", view=confirm, ephemeral=True)
            elif action == "confirm":
                case = self.review.approve(case_id, user)
                await interaction.response.edit_message(content="Ban sent to the server.", view=None)
                await self.update_post(interaction, case_id, case)
            elif action == "deny":
                case = self.review.deny(case_id, user)
                await interaction.response.edit_message(embed=make_embed(case), view=buttons(case_id, True))
            elif action == "more":
                self.review.more_info(case_id, user)
                await interaction.response.send_message(
                    "The player is watched closely for the next checks; a new case comes if it keeps flagging.",
                    ephemeral=True)
        except PermissionError:
            await interaction.response.send_message("You are not on the staff list for reviews.", ephemeral=True)

    async def update_post(self, interaction, case_id: str, case: dict):
        if case.get("message_id"):
            channel = self.get_channel(self.channel_id) or await self.fetch_channel(self.channel_id)
            msg = await channel.fetch_message(case["message_id"])
            await msg.edit(embed=make_embed(case), view=buttons(case_id, True))


def start(review: reviews.Review, store, pulse=None, claims=None) -> threading.Thread:
    token = Path(os.environ["DISCORD_TOKEN_FILE"]).read_text(encoding="utf-8").strip()
    channel = int(os.environ["DISCORD_CHANNEL_ID"])
    role = int(os.environ["DISCORD_STAFF_ROLE_ID"]) if os.environ.get("DISCORD_STAFF_ROLE_ID") else None
    bot = ReviewBot(review, store, channel, role, pulse, claims)

    def run():
        try:
            bot.run(token, log_handler=None)
        except Exception as e:
            print(f"bot: stopped: {e!r}", file=sys.stderr)

    t = threading.Thread(target=run, name="discord", daemon=True)
    t.start()
    print(f"decider: review bot starting for channel {channel}", file=sys.stderr)
    return t
