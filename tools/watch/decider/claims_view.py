"""DbsdwClaims: what staff look at to judge a base. The level a base lives on (the floor with most of its important
blocks), and a top-down picture of that level read from the saved world: for each column the highest block at or
under the level, so a base under trees, under a roof or in a cave shows its rooms instead of the surface. The 2D
staff map lays it over the base, Discord posts it, and the 3D view starts its level cut there.

Kept free of the web server so tests can call it with a fake world.
"""
from __future__ import annotations

import base64
import io

import detector

MARGIN_CHUNKS = 1      # chunks of ground shown around the base
MAX_SIDE_CHUNKS = 24   # a picture is at most this many chunks wide (huge merged bases are cropped around the centre)
DEPTH = 48             # blocks under the level that a column looks down before it gives up (shown as dark)
MAX_PLACED = 20000     # placed blocks of the base sent to the 3D see-through view
SKIP = {"air", "cave_air", "void_air", "?", "light", "structure_void", "barrier"}
WATERY = {"water", "bubble_column", "kelp", "kelp_plant", "seagrass", "tall_seagrass"}
MARKER_COLORS = {"BED": (239, 90, 75), "CHEST": (201, 154, 78), "TRAPPED_CHEST": (201, 154, 78),
                 "BARREL": (201, 154, 78), "SHULKER_BOX": (176, 123, 224), "FURNACE": (170, 180, 184),
                 "BLAST_FURNACE": (170, 180, 184), "SMOKER": (170, 180, 184), "CRAFTING_TABLE": (192, 133, 82),
                 "DOOR": (155, 118, 83), "ENCHANTING_TABLE": (108, 140, 255), "BREWING_STAND": (224, 184, 78)}


def bare(state: str) -> str:
    return state.split("[", 1)[0].removeprefix("minecraft:")


def floors(spots) -> list:
    """[(y, n)]: the heights that hold important blocks, the one with most first (lowest first on a tie)."""
    n = {}
    for s in spots or ():
        n[int(s[1])] = n.get(int(s[1]), 0) + 1
    return sorted(n.items(), key=lambda t: (-t[1], t[0]))


def proof_level(det: dict, spots) -> int | None:
    """The level that opens the rooms of a base: two blocks above the floor with most of its important blocks (the
    same rule as map3d.js proofLevel); without them just above the base's top block. None: nothing known."""
    got = floors(spots)
    if got:
        return got[0][0] + 2
    yr = det.get("yRange")
    return int(yr[1]) + 1 if yr else None


def bounds(det: dict) -> tuple:
    """(x0, z0, w, h) in blocks: the base's chunks plus a margin, at most MAX_SIDE_CHUNKS a side."""
    keys = [detector.dec(k) for k in detector.det_chunks(det)] or [detector.dec(k) for k in det.get("chunks") or []]
    xs, zs = [k[1] for k in keys], [k[2] for k in keys]
    cx0, cx1 = min(xs) - MARGIN_CHUNKS, max(xs) + MARGIN_CHUNKS
    cz0, cz1 = min(zs) - MARGIN_CHUNKS, max(zs) + MARGIN_CHUNKS
    if cx1 - cx0 + 1 > MAX_SIDE_CHUNKS:
        mid = (cx0 + cx1) // 2
        cx0, cx1 = mid - MAX_SIDE_CHUNKS // 2, mid - MAX_SIDE_CHUNKS // 2 + MAX_SIDE_CHUNKS - 1
    if cz1 - cz0 + 1 > MAX_SIDE_CHUNKS:
        mid = (cz0 + cz1) // 2
        cz0, cz1 = mid - MAX_SIDE_CHUNKS // 2, mid - MAX_SIDE_CHUNKS // 2 + MAX_SIDE_CHUNKS - 1
    return cx0 * 16, cz0 * 16, (cx1 - cx0 + 1) * 16, (cz1 - cz0 + 1) * 16


def slice_rgba(world, det: dict, level: int, colors) -> tuple:
    """A top-down picture of the level: (x0, z0, PIL RGBA image, 1 px a block). Each column shows its highest block
    at or under the level, darker the deeper it is; water is see-through blue over what is under it; a column with
    nothing in DEPTH blocks is dark. world: anvil.World (terrain.near_box reads it)."""
    import numpy as np
    from PIL import Image

    import terrain
    x0, z0, w, h = bounds(det)
    y1 = int(level)
    y0 = max(-64, y1 - DEPTH + 1)
    palette, box = terrain.near_box(world, x0, y0, z0, w, y1 - y0 + 1, h)  # [y][z][x]
    names = [bare(p) for p in palette]
    solid = np.array([n not in SKIP and n not in WATERY for n in names], bool)
    wet = np.array([n in WATERY for n in names], bool)
    unknown = np.array([p == "?" for p in palette], bool)
    rgb = np.array([colors.get(n) if colors is not None and n not in SKIP else (0, 0, 0) for n in names], np.float32)
    sy = box.shape[0]
    is_solid, is_wet = solid[box], wet[box]
    # the first solid block from the top (index 0 = the level itself)
    flipped = is_solid[::-1]
    has = flipped.any(axis=0)
    depth = np.where(has, flipped.argmax(axis=0), sy)
    top = np.clip(sy - 1 - depth, 0, sy - 1)
    zz, xx = np.indices((h, w))
    ids = box[top, zz, xx]
    col = rgb[ids]
    shade = 1.0 - 0.6 * np.clip(depth / 24.0, 0, 1)
    col = col * shade[..., None]
    # water above the block: tinted blue, the deeper the more
    above = np.arange(sy)[:, None, None] > top[None]
    water = (is_wet & above).sum(axis=0)
    a = np.clip(water / 6.0, 0, 0.75)[..., None]
    col = col * (1 - a) + np.array([47, 99, 205], np.float32) * a
    col[~has] = (22, 26, 24)
    col[unknown[box].all(axis=0)] = (14, 18, 16)
    img = np.dstack([np.clip(col, 0, 255).astype(np.uint8), np.full((h, w), 255, np.uint8)])
    return x0, z0, Image.fromarray(img, "RGBA")


def slice_payload(world, det: dict, level: int, colors) -> dict:
    """The JSON the 2D map draws: {x0, z0, w, h, y, png (base64)}."""
    x0, z0, img = slice_rgba(world, det, level, colors)
    buf = io.BytesIO()
    img.save(buf, format="PNG", optimize=True)
    return {"x0": x0, "z0": z0, "w": img.width, "h": img.height, "y": int(level),
            "png": base64.b64encode(buf.getvalue()).decode()}


def placed_blocks(placements, state: dict, det: dict, limit: int = MAX_PLACED) -> dict:
    """{"names": [...], "blocks": [[x, y, z, name index], ...]}: every block the base's owners placed that still
    stands in its chunks, for the 3D see-through view (liquids are not in the index)."""
    if placements is None:
        return {"names": [], "blocks": []}
    owners = detector.Owners(state)
    mine = set(detector.owners_of(det))
    names, index, out = [], {}, []
    for k in detector.det_chunks(det):
        for packed, (uuid, _ms, material) in placements.entries(*detector.dec(k)).items():
            if owners.owner(uuid) not in mine:
                continue
            n = bare(material.lower())
            if n not in index:
                index[n] = len(names)
                names.append(n)
            out.append([*detector.unpack(packed), index[n]])
            if len(out) >= limit:
                return {"names": names, "blocks": out, "cut": True}
    return {"names": names, "blocks": out}


def picture(world, det: dict, spots, colors) -> bytes | None:
    """The Discord picture: the level slice, chunks outlined (yellow: the base, red hatch: not protected), the
    important blocks as coloured squares, the level written in a corner. None without a world."""
    from PIL import Image, ImageDraw
    level = proof_level(det, spots)
    if world is None or level is None:
        return None
    x0, z0, img = slice_rgba(world, det, level, colors)
    w, h = img.size
    scale = max(2, min(8, 768 // max(w, h)))
    img = img.convert("RGB").resize((w * scale, h * scale), Image.NEAREST)
    d = ImageDraw.Draw(img, "RGBA")
    for k in det.get("refused") or {}:
        _, cx, cz = detector.dec(k)
        bx, bz, s = (cx * 16 - x0) * scale, (cz * 16 - z0) * scale, 16 * scale
        for i in range(-s, s, max(4, s // 6)):
            d.line([(bx + max(0, i), bz + max(0, -i)), (bx + min(s, s + i), bz + min(s, s - i))], fill=(231, 76, 60, 150),
                   width=max(1, scale // 2))
        d.rectangle([bx, bz, bx + s - 1, bz + s - 1], outline=(231, 76, 60, 255), width=max(1, scale // 2))
    for k in detector.det_chunks(det):
        _, cx, cz = detector.dec(k)
        bx, bz = (cx * 16 - x0) * scale, (cz * 16 - z0) * scale
        d.rectangle([bx, bz, bx + 16 * scale - 1, bz + 16 * scale - 1], outline=(241, 196, 15, 230), width=max(2, scale // 2))
    r = max(3, scale)
    for x, y, z, name in spots or ():
        if not (x0 <= x < x0 + w and z0 <= z < z0 + h):
            continue
        c = MARKER_COLORS.get(name, (242, 246, 240))
        px, pz = (x - x0) * scale + scale / 2, (z - z0) * scale + scale / 2
        far = abs(int(y) - (level - 2)) > 3  # on another floor: hollow
        d.rectangle([px - r, pz - r, px + r, pz + r], fill=None if far else (*c, 255), outline=(14, 20, 16, 255) if not far else (*c, 255),
                    width=max(1, scale // 3))
    label = f"y {level - 2}..{level}"
    d.rectangle([4, 4, 12 + 7 * len(label), 22], fill=(14, 20, 16, 200))
    d.text((8, 7), label, fill=(242, 246, 240, 255))
    buf = io.BytesIO()
    img.save(buf, format="PNG", optimize=True)
    return buf.getvalue()
