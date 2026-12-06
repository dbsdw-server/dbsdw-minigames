"""The review bot: posts rendered cases to the staff review channel with Approve / Deny / More info.

Runs in its own thread and asyncio loop next to the decider. It uses the gateway (no public port).
Settings (environment):
    DISCORD_TOKEN_FILE      file holding the bot token (never in git or env dumps)
    DISCORD_CHANNEL_ID      the staff-only review channel
    DISCORD_STAFF_ROLE_ID   optional: only members with this role may press buttons
    DISCORD_PING            optional: mentions put on every new case, e.g. "<@123> <@456>"
The staff list (data/staff.json: {"<discord user id>": "<minecraft name>"}) decides who may act and in whose
name a ban runs; a press by anyone else does nothing and is logged.
"""
from __future__ import annotations

import asyncio
import os
import sys
import threading
from pathlib import Path

import discord

import review as reviews

COLOR_OPEN, COLOR_APPROVED, COLOR_DENIED = 0xE67E22, 0xC0392B, 0x27AE60


def make_embed(case: dict) -> discord.Embed:
    data = reviews.embed_fields(case)
    status = case.get("status")
    color = COLOR_APPROVED if status == "approved" else COLOR_DENIED if status == "denied" else COLOR_OPEN
    e = discord.Embed(title=data["title"], description=data["description"], color=color)
    for name, value in data["fields"]:
        e.add_field(name=name, value=value[:1024] or "-", inline=name not in ("Checks", "Clip"))
    e.set_footer(text=f"{data['footer']} · case {data['case']}")
    return e


def buttons(case_id: str, closed: bool) -> discord.ui.View:
    v = discord.ui.View(timeout=None)
    v.add_item(discord.ui.Button(label="Approve", style=discord.ButtonStyle.danger,
                                 custom_id=f"watch:approve:{case_id}", disabled=closed))
    v.add_item(discord.ui.Button(label="Deny", style=discord.ButtonStyle.success,
                                 custom_id=f"watch:deny:{case_id}", disabled=closed))
    v.add_item(discord.ui.Button(label="More info", style=discord.ButtonStyle.secondary,
                                 custom_id=f"watch:more:{case_id}", disabled=closed))
    return v


class ReviewBot(discord.Client):
    def __init__(self, review: reviews.Review, store, channel_id: int, role_id: int | None):
        super().__init__(intents=discord.Intents.default())
        self.review, self.store = review, store
        self.channel_id, self.role_id = channel_id, role_id

    async def setup_hook(self):
        self.loop.create_task(self.poll())

    async def poll(self):
        await self.wait_until_ready()
        channel = self.get_channel(self.channel_id) or await self.fetch_channel(self.channel_id)
        while not self.is_closed():
            try:
                for notice in self.store.pop_notices():
                    await channel.send(notice["text"], allowed_mentions=discord.AllowedMentions.none())
                await self.post_new(channel)
                await self.refresh(channel)
            except Exception as e:
                print(f"bot: poll error {e!r}", file=sys.stderr)
            await asyncio.sleep(15)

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
            case.update(status="posted", message_id=msg.id)
            self.store.save_case(case_id, case)

    async def refresh(self, channel):
        for case_id in self.store.case_ids():
            case = self.store.load_case(case_id)
            if case.get("needs_update") and case.get("message_id"):
                msg = await channel.fetch_message(case["message_id"])
                await msg.edit(embed=make_embed(case), view=buttons(case_id, True))
                case["needs_update"] = False
                self.store.save_case(case_id, case)

    def allowed(self, member) -> bool:
        if self.role_id is None:
            return True
        return any(r.id == self.role_id for r in getattr(member, "roles", []))

    async def on_interaction(self, interaction: discord.Interaction):
        cid = (interaction.data or {}).get("custom_id", "")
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


def start(review: reviews.Review, store) -> threading.Thread:
    token = Path(os.environ["DISCORD_TOKEN_FILE"]).read_text(encoding="utf-8").strip()
    channel = int(os.environ["DISCORD_CHANNEL_ID"])
    role = int(os.environ["DISCORD_STAFF_ROLE_ID"]) if os.environ.get("DISCORD_STAFF_ROLE_ID") else None
    bot = ReviewBot(review, store, channel, role)

    def run():
        try:
            bot.run(token, log_handler=None)
        except Exception as e:
            print(f"bot: stopped: {e!r}", file=sys.stderr)

    t = threading.Thread(target=run, name="discord", daemon=True)
    t.start()
    print(f"decider: review bot starting for channel {channel}", file=sys.stderr)
    return t
