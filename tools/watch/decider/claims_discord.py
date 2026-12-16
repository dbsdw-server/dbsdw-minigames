"""DbsdwClaims in Discord (#base-claims): the post of a detection and its top-down picture.

Kept free of discord.py so the tests can check what a post says; discord_bot.py turns it into an embed and buttons.
"""
from __future__ import annotations

import io
import sys

import detector

COLORS = {"pending": 0xF1C40F, "confirmed": 0x3498DB, "claimed": 0x27AE60, "denied": 0x7F8C8D,
          "declined": 0x7F8C8D, "expired": 0x7F8C8D, "failed": 0xC0392B}
WORLD_LABEL = {"world": "Overworld", "world_nether": "Nether", "world_the_end": "End"}
REASONS = {"foreign-blocks": "blocks of another team", "near-region": "next to a protected area",
           "taken": "claimed by another team"}


def world_label(world: str) -> str:
    return WORLD_LABEL.get(world, "Nether" if world.endswith("_nether") else "End" if world.endswith("_the_end") else world)


def at(chunk_key: str) -> str:
    """The block coordinates of a chunk's centre, as staff type them in /tp."""
    _, cx, cz = detector.dec(chunk_key)
    return f"{cx * 16 + 8}, {cz * 16 + 8}"


def claim_embed(det: dict, site_url: str = "") -> dict:
    """{"title", "description", "color", "fields": [(name, value, inline)], "buttons": [...], "footer"}."""
    owner = det.get("ownerName") or det["owner"].split(":", 1)[1][:8]
    who = "team " + owner if det["owner"].startswith("team:") else owner
    title = ("Expansion: " if det.get("kind") == "expansion" else "Base found: ") + who
    status = det.get("status", "pending")
    chunks = det.get("offered") or det["chunks"]
    cx, cy, cz = det.get("center") or [0, 0, 0]
    desc = [f"{world_label(det['world'])} around **{cx}, {cy}, {cz}**"]
    reopened = [h for h in det.get("history") or [] if h.get("reopened")]
    if status == "pending" and reopened:
        desc.append(f"↺ Reopened by {str(reopened[-1]['by']).replace('site:', '')} (was {reopened[-1]['reopened']})")
    regrow = det.get("regrow") if status == "pending" else None
    if regrow:
        grew = len(det.get("chunks") or []) + len(det.get("added") or []) - int(regrow.get("from") or 0)
        why = "a new builder joined it" if regrow.get("newOwners") else f"it grew {grew} chunks since it was confirmed"
        desc.append(f"📈 Protected base, {why}: confirm again (its {len(regrow.get('protected') or [])} chunks stay "
                    "protected meanwhile; Deny keeps only those)")
    if status != "pending":
        by = str(det.get("decidedBy") or "").replace("site:", "")
        desc.append({"confirmed": f"✅ Confirmed by {by}: protected against claimed players", "denied": f"❌ Denied by {by}",
                     "claimed": "🛡️ Claimed", "declined": "↩️ The player said no", "expired": "⌛ The offer expired",
                     "failed": "⚠️ The claim failed",
                     "merged": f"🔗 Same build as `{det.get('mergedInto')}`: merged into that post"}.get(status, status))
    fields = [
        ("Chunks", str(len(chunks)), True),
        ("Blocks", str(det.get("blocks", 0)), True),
        ("Score", f"{round(det.get('score', 0) * 100)}%", True),
        ("Markers", ", ".join(f"{n}× {k.lower().replace('_', ' ')}" for k, n in sorted((det.get('markers') or {}).items()))
         or "none", False),
    ]
    fields.append(("Teleport", f"`{detector.tp_command(det)}`", False))
    if det.get("ai"):
        fields.append(("Model", det["ai"] + " (advice only)", False))
    refused = det.get("refused") or {}
    if refused:
        fields.append(("Not protected", "\n".join(f"`{at(k)}` {REASONS.get(r, r)}"
                                                 for k, r in sorted(refused.items()))[:1000], False))
    if det.get("added"):
        fields.append(("Added by staff", ", ".join(f"`{at(k)}`" for k in det["added"])[:1000], False))
    if det.get("unticked"):
        fields.append(("Unticked by staff", ", ".join(f"`{at(k)}`" for k in det["unticked"])[:1000], False))
    owners = det.get("owners") or [det["owner"]]
    if len(owners) > 1:
        names = det.get("ownerNames") or {}
        fields.append(("Owners", ", ".join(names.get(o) or ("team " if o.startswith("team:") else "") + o.split(":", 1)[1][:8]
                                           for o in owners)[:1000], False))
    placers = det.get("placers") or []
    if placers:
        fields.append(("Built by", f"{len(placers)} player(s)", True))
    open_ = status == "pending"
    buttons = []
    if site_url:
        buttons.append({"label": "Open map", "url": f"{site_url}/map#claim={det['id']}", "emoji": "🗺️"})
    buttons.append({"label": "Confirm", "custom_id": f"claims:confirm:{det['id']}", "style": "success", "disabled": not open_})
    buttons.append({"label": "Deny", "custom_id": f"claims:deny:{det['id']}", "style": "danger", "disabled": not open_})
    return {"title": title, "description": "\n".join(desc), "color": COLORS.get(status, 0xF1C40F), "fields": fields,
            "buttons": buttons, "footer": f"DbsdwClaims · detection {det['id']} · the model never decides alone"}


# ---------------------------------------------------------------------------------------------------- picture

def picture(det: dict, placements, colors=None, tiles=None, server: str = "survival", level_picture=None) -> bytes:
    """A top-down PNG. The base's own level from the saved world when level_picture(det) can make it
    (claims_view.picture: the floor with its beds and chests, not the treetops or the ground above a cave); else
    the overworld map under the chunks (when the live map has tiles), else the placed blocks themselves; protected
    (or to be protected) chunks outlined yellow, refused ones hatched red."""
    if level_picture is not None:
        try:
            got = level_picture(det)
            if got:
                return got
        except Exception as e:
            print(f"claims: level picture of {det.get('id')} failed: {e!r}", file=sys.stderr)
    from PIL import Image, ImageDraw
    keys = [detector.dec(k) for k in list(det["chunks"]) + list((det.get("refused") or {}))]
    world = det["world"]
    xs = [k[1] for k in keys]
    zs = [k[2] for k in keys]
    x0, z0 = (min(xs) - 1) * 16, (min(zs) - 1) * 16
    x1, z1 = (max(xs) + 2) * 16, (max(zs) + 2) * 16
    w, h = x1 - x0, z1 - z0
    img = Image.new("RGB", (w, h), (24, 26, 30))
    used_tiles = False
    if tiles is not None and world == "world":
        for rx in range(x0 >> 9, ((x1 - 1) >> 9) + 1):
            for rz in range(z0 >> 9, ((z1 - 1) >> 9) + 1):
                got = tiles.tile(server, rx, rz, 1)
                if got is None:
                    continue
                tile = Image.open(io.BytesIO(got[0])).convert("RGBA")
                img.paste(tile, (rx * 512 - x0, rz * 512 - z0), tile)
                used_tiles = True
    if not used_tiles:
        top = {}
        for cxx in range(x0 // 16, x1 // 16):
            for czz in range(z0 // 16, z1 // 16):
                for packed, (_u, _t, material) in placements.entries(world, cxx, czz).items():
                    x, y, z = detector.unpack(packed)
                    if (x, z) not in top or top[(x, z)][0] < y:
                        top[(x, z)] = (y, material)
        if top:
            ys = [v[0] for v in top.values()]
            lo, hi = min(ys), max(ys)
            px = img.load()
            for (x, z), (y, material) in top.items():
                c = colors.get(material.lower()) if colors is not None else (170, 150, 120)
                f = 0.6 + 0.4 * ((y - lo) / (hi - lo) if hi > lo else 1)
                px[x - x0, z - z0] = tuple(int(v * f) for v in c)
    scale = max(1, min(6, 512 // max(w, h)))
    img = img.resize((w * scale, h * scale), Image.NEAREST)
    d = ImageDraw.Draw(img, "RGBA")
    for k, reason in (det.get("refused") or {}).items():
        _, cx, cz = detector.dec(k)
        bx, bz = (cx * 16 - x0) * scale, (cz * 16 - z0) * scale
        s = 16 * scale
        for i in range(-s, s, max(4, s // 6)):
            d.line([(bx + max(0, i), bz + max(0, -i)), (bx + min(s, s + i), bz + min(s, s - i))], fill=(231, 76, 60, 170),
                   width=max(1, scale // 2))
        d.rectangle([bx, bz, bx + s - 1, bz + s - 1], outline=(231, 76, 60, 255), width=max(1, scale // 2))
    for k in det.get("offered") or det["chunks"]:
        _, cx, cz = detector.dec(k)
        bx, bz = (cx * 16 - x0) * scale, (cz * 16 - z0) * scale
        d.rectangle([bx, bz, bx + 16 * scale - 1, bz + 16 * scale - 1], outline=(241, 196, 15, 255), width=max(2, scale))
    buf = io.BytesIO()
    img.save(buf, format="PNG", optimize=True)
    return buf.getvalue()
