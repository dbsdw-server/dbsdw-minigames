"""The real Minecraft block textures for the 3D replay, baked into one texture atlas.

Mojang's assets are not ours to publish: they are never in git or in the image. On first start the decider
downloads the official client jar of WATCH_MC_VERSION from Mojang (checked against the sha1 in Mojang's manifest),
bakes data/mc/atlas.png + atlas.json from it and the site serves both only to logged-in staff (/mc/...).

Per block (and per blockstate variant where it changes the look) atlas.json gives six baked tiles, one per world
direction (+x, -x, +y, -y, +z, -z), plus a "cross" tile for plants. Baking resolves the block model chain,
applies the variant's x/y rotation, layers overlays (grass block sides) and multiplies tinted faces by a fixed
plains colour (grass, foliage, water), so the browser only maps tiles. Each tile also has its average colour, used
for the far terrain and the coarse levels of detail.
"""
from __future__ import annotations

import hashlib
import io
import json
import os
import sys
import urllib.request
import zipfile
from pathlib import Path

import numpy as np
from PIL import Image

MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
TILE = 16
CELL = 32  # each tile is padded with a wrapped copy of itself, so mipmaps do not bleed from neighbours
COLS = 64
# world directions in the order the viewer uses: +x east, -x west, +y up, -y down, +z south, -z north
DIRS = ["east", "west", "up", "down", "south", "north"]
VEC = {"east": (1, 0, 0), "west": (-1, 0, 0), "up": (0, 1, 0), "down": (0, -1, 0), "south": (0, 0, 1), "north": (0, 0, -1)}
NAME_OF = {v: k for k, v in VEC.items()}

GRASS = (0x91, 0xBD, 0x59)
FOLIAGE = (0x77, 0xAB, 0x2F)
TINTS = {
    "spruce_leaves": (0x61, 0x99, 0x61), "birch_leaves": (0x80, 0xA7, 0x55), "water": (0x3F, 0x76, 0xE4),
    "lily_pad": (0x20, 0x80, 0x30), "redstone_wire": (0xB0, 0x10, 0x00), "melon_stem": (0xE0, 0xC7, 0x1C),
    "pumpkin_stem": (0xE0, 0xC7, 0x1C), "attached_melon_stem": (0xE0, 0xC7, 0x1C),
    "attached_pumpkin_stem": (0xE0, 0xC7, 0x1C), "mangrove_leaves": (0x8D, 0xB1, 0x27),
}
FOLIAGE_BLOCKS = ("oak_leaves", "jungle_leaves", "acacia_leaves", "dark_oak_leaves", "vine")


def tint_of(name: str) -> tuple[int, int, int]:
    if name in TINTS:
        return TINTS[name]
    if name in FOLIAGE_BLOCKS:
        return FOLIAGE
    return GRASS


# ------------------------------------------------------------------ download
def fetch_client(dest_dir: Path, version: str) -> Path:
    dest_dir.mkdir(parents=True, exist_ok=True)
    jar = dest_dir / f"client-{version}.jar"
    if jar.is_file():
        return jar
    def get(url: str) -> bytes:
        req = urllib.request.Request(url, headers={"User-Agent": "dbsdw-watch"})
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.read()
    manifest = json.loads(get(MANIFEST))
    entry = next((v for v in manifest["versions"] if v["id"] == version), None)
    if entry is None:
        raise RuntimeError(f"Minecraft {version} is not in Mojang's manifest")
    client = json.loads(get(entry["url"]))["downloads"]["client"]
    data = get(client["url"])
    if hashlib.sha1(data).hexdigest() != client["sha1"]:
        raise RuntimeError("client jar sha1 mismatch")
    tmp = jar.with_suffix(".tmp")
    tmp.write_bytes(data)
    tmp.replace(jar)
    return jar


# ------------------------------------------------------------------ models
def _rx(v):  # x rotation by 90: up -> north, north -> down
    x, y, z = v
    return (x, z, -y)


def _ry(v):  # y rotation by 90: north -> east, east -> south
    x, y, z = v
    return (-z, y, x)


def rotate(d: str, rx: int, ry: int) -> str:
    v = VEC[d]
    for _ in range((rx // 90) % 4):
        v = _rx(v)
    for _ in range((ry // 90) % 4):
        v = _ry(v)
    return NAME_OF[v]


class Assets:
    def __init__(self, jar: Path):
        self.zip = zipfile.ZipFile(jar)
        self.names = set(self.zip.namelist())
        self._models: dict[str, dict] = {}
        self._img: dict[str, Image.Image | None] = {}

    def json(self, path: str):
        return json.loads(self.zip.read(path))

    @staticmethod
    def _id(ref: str) -> str:
        ref = ref.split(":", 1)[-1]
        return ref if "/" in ref else "block/" + ref

    def model(self, ref: str) -> dict:
        """The model with its parent chain merged: textures (child wins) and the nearest elements."""
        ref = self._id(ref)
        if ref in self._models:
            return self._models[ref]
        path = f"assets/minecraft/models/{ref}.json"
        raw = self.json(path) if path in self.names else {}
        out = {"textures": {}, "elements": None}
        if raw.get("parent"):
            p = self.model(raw["parent"])
            out["textures"].update(p["textures"])
            out["elements"] = p["elements"]
        out["textures"].update(raw.get("textures") or {})
        if raw.get("elements") is not None:
            out["elements"] = raw["elements"]
        self._models[ref] = out
        return out

    @staticmethod
    def resolve(textures: dict, ref: str | None) -> str | None:
        seen = 0
        if isinstance(ref, dict):  # 26.x: {"sprite": "...", "force_translucent": true}
            ref = ref.get("sprite")
        while isinstance(ref, str) and ref.startswith("#") and seen < 10:
            ref = textures.get(ref[1:])
            if isinstance(ref, dict):
                ref = ref.get("sprite")
            seen += 1
        if not isinstance(ref, str) or not ref or ref.startswith("#"):
            return None
        return Assets._id(ref)

    def image(self, tex: str) -> Image.Image | None:
        if tex in self._img:
            return self._img[tex]
        path = f"assets/minecraft/textures/{tex}.png"
        img = None
        if path in self.names:
            img = Image.open(io.BytesIO(self.zip.read(path))).convert("RGBA")
            w, h = img.size
            if h > w:  # animated strip: the first frame
                img = img.crop((0, 0, w, w))
            if img.size != (TILE, TILE):
                img = img.resize((TILE, TILE), Image.NEAREST)
        self._img[tex] = img
        return img


def face_layers(assets: Assets, model: dict, world_dir: str, rx: int, ry: int) -> list[tuple[str, bool]]:
    """(texture, tinted) layers for the face of the model that ends up facing world_dir."""
    want = next((d for d in DIRS if rotate(d, rx, ry) == world_dir), world_dir)
    out = []
    for el in model.get("elements") or []:
        f = (el.get("faces") or {}).get(want)
        if not f:
            continue
        tex = assets.resolve(model["textures"], f.get("texture"))
        if tex:
            out.append((tex, "tintindex" in f))
    return out


def cross_layer(assets: Assets, model: dict) -> tuple[str, bool] | None:
    t = model["textures"]
    for key in ("cross", "plant", "texture", "flowerbed", "particle"):
        if key in t:
            tex = assets.resolve(t, "#" + key)
            if tex:
                tinted = any("tintindex" in f for el in model.get("elements") or [] for f in (el.get("faces") or {}).values())
                return tex, tinted
    return None


# ------------------------------------------------------------------ baking
class Atlas:
    def __init__(self, assets: Assets):
        self.assets = assets
        self.tiles: list[Image.Image] = []
        self.colours: list[list[int]] = []
        self.alpha: list[int] = []  # 0 opaque, 1 cutout, 2 translucent
        self.index: dict[tuple, int] = {}
        self.by_pixels: dict[bytes, int] = {}
        # tile 0 is plain white: blocks without a model texture get their flat colour through it
        white = Image.new("RGBA", (TILE, TILE), (255, 255, 255, 255))
        self.tiles.append(white)
        self.colours.append([255, 255, 255])
        self.alpha.append(0)
        self.by_pixels[white.tobytes()] = 0

    def tile(self, layers: tuple, tint: tuple[int, int, int], fill: bool = False) -> int:
        key = (layers, tint, fill)
        if key in self.index:
            return self.index[key]
        img = Image.new("RGBA", (TILE, TILE), (0, 0, 0, 0))
        for tex, tinted in layers:
            src = self.assets.image(tex)
            if src is None:
                continue
            if tinted:
                r, g, b, a = src.split()
                r = r.point(lambda v, k=tint[0]: v * k // 255)
                g = g.point(lambda v, k=tint[1]: v * k // 255)
                b = b.point(lambda v, k=tint[2]: v * k // 255)
                src = Image.merge("RGBA", (r, g, b, a))
            img = Image.alpha_composite(img, src)
        if fill:  # leaves like Minecraft's "fast" graphics: the holes get a dark shade of the leaf colour
            px = np.asarray(img, dtype=np.float64).reshape(-1, 4)
            w = px[:, 3]
            avg = (px[:, :3] * w[:, None]).sum(0) / max(1.0, w.sum())
            back = Image.new("RGBA", img.size, tuple(int(v * 0.55) for v in avg) + (255,))
            img = Image.alpha_composite(back, img)
        raw = img.tobytes()
        if raw in self.by_pixels:  # the same picture from another layer combination
            self.index[key] = self.by_pixels[raw]
            return self.index[key]
        i = len(self.tiles)
        self.by_pixels[raw] = i
        self.tiles.append(img)
        px = np.asarray(img, dtype=np.float64).reshape(-1, 4)
        w = px[:, 3]
        self.colours.append([int(round(v)) for v in (px[:, :3] * w[:, None]).sum(0) / max(1.0, w.sum())])
        partial = int(((w > 0) & (w < 255)).sum())
        self.alpha.append(2 if partial > 20 else 0 if w.min() == 255 else 1)
        self.index[key] = i
        return i

    def image(self) -> Image.Image:
        rows = (len(self.tiles) + COLS - 1) // COLS
        out = Image.new("RGBA", (COLS * CELL, max(1, rows) * CELL), (0, 0, 0, 0))
        pad = (CELL - TILE) // 2
        for i, t in enumerate(self.tiles):
            cell = Image.new("RGBA", (CELL, CELL), (0, 0, 0, 0))
            for dy in (-1, 0, 1):  # a wrapped 3x3 copy, cropped to the cell
                for dx in (-1, 0, 1):
                    cell.paste(t, (pad + dx * TILE, pad + dy * TILE))
            out.paste(cell, ((i % COLS) * CELL, (i // COLS) * CELL))
        return out


def variant_list(state: dict) -> list[tuple[dict, dict]]:
    """[(conditions, {model, x, y})] for a blockstate file."""
    out = []
    if "variants" in state:
        for key, v in state["variants"].items():
            v = v[0] if isinstance(v, list) else v
            cond = dict(kv.split("=", 1) for kv in key.split(",") if "=" in kv)
            out.append((cond, v))
    elif "multipart" in state:
        parts = state["multipart"]
        base = next((p for p in parts if "when" not in p), parts[0] if parts else None)
        if base:
            a = base["apply"]
            out.append(({}, a[0] if isinstance(a, list) else a))
    return out


def reduce_variants(entries: list[tuple[dict, list]]) -> list[dict]:
    """Drops properties that do not change the tiles, then duplicates."""
    keys = sorted({k for c, _ in entries for k in c})
    for k in keys:
        groups: dict[tuple, set] = {}
        for c, f in entries:
            rest = tuple(sorted((kk, vv) for kk, vv in c.items() if kk != k))
            groups.setdefault(rest, set()).add(json.dumps(f))
        if all(len(s) == 1 for s in groups.values()):
            entries = [({kk: vv for kk, vv in c.items() if kk != k}, f) for c, f in entries]
    out, seen = [], set()
    for c, f in entries:
        key = json.dumps([sorted(c.items()), f])
        if key not in seen:
            seen.add(key)
            out.append({"when": c, "f": f[:6], "x": f[6]} if c else {"f": f[:6], "x": f[6]})
    return out


AXES = {"x": 0, "y": 1, "z": 2}


class Models:
    """The real block models for the viewer: every element box with its per-face tile, uv, texture rotation and
    cullface, unrotated (the viewer applies a variant's x/y rotation). Elements with the same box and no rotation
    (grass block and its tinted overlay) are merged into one baked tile per face, so no two quads overlap."""

    def __init__(self, assets: Assets, atlas: "Atlas"):
        self.assets = assets
        self.atlas = atlas
        self.list: list = []
        self.index: dict[tuple, int] = {}

    def get(self, ref: str, tint, fill: bool) -> int:
        key = (Assets._id(ref), tint, fill)
        if key in self.index:
            return self.index[key]
        model = self.assets.model(ref)
        merged: list[tuple] = []  # (from, to, rotation, {dir: [layers, uv, rot, cull]})
        for el in model.get("elements") or []:
            fr, to, rot = tuple(el.get("from", (0, 0, 0))), tuple(el.get("to", (16, 16, 16))), el.get("rotation")
            faces = {}
            for d, f in (el.get("faces") or {}).items():
                if d not in VEC:
                    continue
                tex = self.assets.resolve(model["textures"], f.get("texture"))
                if not tex:
                    continue
                faces[d] = [[(tex, "tintindex" in f)], f.get("uv"), int(f.get("rotation", 0)), f.get("cullface")]
            target = next((m for m in merged if m[0] == fr and m[1] == to and not rot and not m[2]), None)
            if target is None:
                merged.append((fr, to, rot, faces))
            else:
                for d, f in faces.items():
                    if d in target[3]:
                        target[3][d][0] += f[0]
                    else:
                        target[3][d] = f
        out = []
        for fr, to, rot, faces in merged:
            r = None
            if rot and rot.get("angle"):
                o = rot.get("origin", (8, 8, 8))
                r = [o[0], o[1], o[2], AXES.get(rot.get("axis", "y"), 1), float(rot["angle"]), 1 if rot.get("rescale") else 0]
            fl = []
            for d, (layers, uv, frot, cull) in faces.items():
                tile = self.atlas.tile(tuple(layers), tint, fill)
                if uv is None:
                    uv = default_uv(d, fr, to)
                fl.append([DIRS.index(d), tile, *[round(float(v), 3) for v in uv], frot,
                           DIRS.index(cull) if cull in VEC else (DIRS.index("down") if cull == "bottom" else -1)])
            out.append([*[round(float(v), 3) for v in fr], *[round(float(v), 3) for v in to], r, fl])
        i = len(self.list)
        self.list.append(out)
        self.index[key] = i
        return i


def default_uv(d: str, fr, to) -> list[float]:
    x1, y1, z1 = fr
    x2, y2, z2 = to
    return {"up": [x1, z1, x2, z2], "down": [x1, 16 - z2, x2, 16 - z1], "north": [16 - x2, 16 - y2, 16 - x1, 16 - y1],
            "south": [x1, 16 - y2, x2, 16 - y1], "west": [z1, 16 - y2, z2, 16 - y1],
            "east": [16 - z2, 16 - y2, 16 - z1, 16 - y1]}[d]


def shapes_of(state: dict, models: Models, tint, fill: bool) -> dict:
    """{"v": [[when, [[model, x, y], ...]], ...]} for variants, {"m": [[when, model, x, y], ...]} for multipart."""
    def ref(a):
        a = a[0] if isinstance(a, list) else a
        return [models.get(a.get("model", ""), tint, fill), int(a.get("x", 0)), int(a.get("y", 0))]
    if "variants" in state:
        out = []
        for key, v in state["variants"].items():
            cond = dict(kv.split("=", 1) for kv in key.split(",") if "=" in kv)
            out.append([cond, [ref(v)]])
        return {"v": out}
    out = []
    for part in state.get("multipart") or []:
        out.append([part.get("when"), *ref(part["apply"])])
    return {"m": out}


def bake(jar: Path, out_dir: Path) -> dict:
    assets = Assets(jar)
    atlas = Atlas(assets)
    models = Models(assets, atlas)
    blocks = {}
    shapes = {}
    for path in sorted(n for n in assets.names if n.startswith("assets/minecraft/blockstates/") and n.endswith(".json")):
        name = path.rsplit("/", 1)[1][:-5]
        tint = tint_of(name)
        fill = name.endswith("_leaves")
        if name in ("water", "lava"):
            t = atlas.tile(((f"block/{name}_still", name == "water"),), tint)
            blocks[name] = [{"f": [t] * 6, "x": t}]
            continue
        entries = []
        state = assets.json(path)
        shapes[name] = shapes_of(state, models, tint, fill)
        for cond, v in variant_list(state):
            model = assets.model(v.get("model", ""))
            rx, ry = int(v.get("x", 0)), int(v.get("y", 0))
            particle = assets.resolve(model["textures"], "#particle")
            f = []
            for d in DIRS:
                layers = face_layers(assets, model, d, rx, ry)
                if not layers and particle:
                    layers = [(particle, False)]
                f.append(atlas.tile(tuple(layers), tint, fill) if layers else 0)
            cl = cross_layer(assets, model)
            f.append(atlas.tile((cl,), tint) if cl else f[2])
            entries.append((cond, f))
        if entries:
            blocks[name] = reduce_variants(entries)
    out_dir.mkdir(parents=True, exist_ok=True)
    img = atlas.image()
    img.save(out_dir / "atlas.png.tmp", format="PNG", optimize=True)
    (out_dir / "atlas.png.tmp").replace(out_dir / "atlas.png")
    meta = {"tile": TILE, "cell": CELL, "cols": COLS, "size": list(img.size), "colours": atlas.colours,
            "alpha": atlas.alpha, "blocks": blocks, "models": models.list, "shapes": shapes}
    (out_dir / "atlas.json.tmp").write_text(json.dumps(meta, separators=(",", ":")))
    (out_dir / "atlas.json.tmp").replace(out_dir / "atlas.json")
    return meta


def ensure(data_dir: Path, version: str | None = None) -> bool:
    """Builds data/mc/atlas.* when missing. Returns True when the atlas is there."""
    version = version or os.environ.get("WATCH_MC_VERSION", "26.3")
    out = data_dir / "mc"
    if (out / "atlas.json").is_file() and (out / "atlas.png").is_file():
        return True
    try:
        jar = fetch_client(out, version)
        meta = bake(jar, out)
        print(f"mc: atlas for {version}: {len(meta['colours'])} tiles, {len(meta['blocks'])} blocks", file=sys.stderr)
        return True
    except Exception as e:
        print(f"mc: no block textures ({e!r}); the replay uses flat colours", file=sys.stderr)
        return False


if __name__ == "__main__":
    m = bake(Path(sys.argv[1]), Path(sys.argv[2]))
    print(len(m["colours"]), "tiles", len(m["blocks"]), "blocks")
