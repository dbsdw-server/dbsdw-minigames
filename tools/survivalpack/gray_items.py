#!/usr/bin/env python3
"""Bake a gray copy of every museum exhibit's item into survivalpack/ for the /collections menu.

An exhibit not on display yet shows in /collections as its item, but with the item model ``dbsdw:gray/<item>``: the
same vanilla model chain (block shapes, layers, display transforms) with every texture turned gray. Needs Pillow and
the vanilla assets of the 26.3 client jar (assets/minecraft/items, models and textures, extracted once):

    docker run --rm -u "$(id -u):$(id -g)" -v "$PWD:/src" -v "$HOME/.cache/mcclient/assets:/mc:ro" -w /src dbsdw-pillow \\
        python tools/survivalpack/gray_items.py /mc/assets/minecraft

Writes (and first clears) assets/dbsdw/items/gray, models/gray, textures/block/gray, textures/item/gray and
textures/entity/gray. Texture ``minecraft:block/x`` becomes ``dbsdw:block/gray/x`` (and item/ likewise) so each copy
lands in the same atlas as its original. Tints are dropped (grass, leaves: their textures are gray already).
Item definitions are reduced to the model the inventory shows: display_context selects take the ``gui`` case,
other selects and range dispatches their fallback (or first entry), conditions ``on_false``. Mob heads keep their
special renderer with a gray texture override; the shield (no texture override) becomes a flat gray front.
Exhibits that take any tier (``slot:head``, ``suffix:_SWORD``, ``tool``) use an iron one: once gray, no tier shows.
To keep the pack small: grayscale PNGs (LA), shared textures once, animated textures only their first frame.
Same input, same output.
"""

from __future__ import annotations

import json
import re
import shutil
import sys
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
PACK = ROOT / "survivalpack" / "assets" / "dbsdw"
EXHIBITS = ROOT / "museum" / "src" / "main" / "resources" / "exhibits.yml"
OUT_DIRS = ["items/gray", "models/gray", "textures/block/gray", "textures/item/gray", "textures/entity/gray"]
# Keep in step with Accepts.icon in the museum plugin.
ICONS = {"slot:head": "iron_helmet", "slot:chest": "iron_chestplate", "slot:legs": "iron_leggings",
         "slot:feet": "iron_boots", "tool": "iron_sword"}
HEAD_TEXTURES = {
    "skeleton": "skeleton/skeleton",
    "wither_skeleton": "skeleton/wither_skeleton",
    "zombie": "zombie/zombie",
    "creeper": "creeper/creeper",
    "piglin": "piglin/piglin",
    "dragon": "enderdragon/dragon",
}
# Gray range: dark enough to read as "not yet", light enough to see the shape on the slots.
LOW, HIGH = 46, 168


def strip(ref: str) -> str:
    return ref.split(":", 1)[1] if ":" in ref else ref


def gray_image(image: Image.Image) -> Image.Image:
    image = image.convert("RGBA")
    gray = Image.new("LA", image.size)
    out, pixels = gray.load(), image.load()
    for y in range(image.height):
        for x in range(image.width):
            r, g, b, a = pixels[x, y]
            lum = (299 * r + 587 * g + 114 * b) // 1000
            out[x, y] = (LOW + (HIGH - LOW) * lum // 255, a)
    return gray


class Baker:
    def __init__(self, vanilla: Path):
        self.vanilla = vanilla
        self.models_done: set[str] = set()
        self.textures_done: set[str] = set()
        self.problems: list[str] = []

    # ---- textures ----
    def gray_texture(self, ref: str) -> str:
        path = strip(ref)
        top, _, rest = path.partition("/")
        if top not in ("block", "item") or not rest:
            self.problems.append(f"texture {ref} kept (not block/ or item/)")
            return ref
        self.write_gray_png(self.vanilla / "textures" / f"{path}.png", PACK / "textures" / top / "gray" / f"{rest}.png", path)
        return f"dbsdw:{top}/gray/{rest}"

    def write_gray_png(self, source: Path, target: Path, key: str) -> None:
        if key in self.textures_done:
            return
        self.textures_done.add(key)
        if not source.exists():
            self.problems.append(f"missing texture {source}")
            return
        image = Image.open(source)
        if source.with_suffix(".png.mcmeta").exists() and image.height > image.width:
            image = image.crop((0, 0, image.width, image.width))  # animated: the first frame only
        target.parent.mkdir(parents=True, exist_ok=True)
        gray_image(image).save(target, optimize=True)

    def gray_value(self, value):
        """A model texture value: "#var", a texture id, or {"sprite": id, ...} (26.x)."""
        if isinstance(value, dict):
            return {**value, "sprite": self.gray_value(value["sprite"])}
        return value if value.startswith("#") else self.gray_texture(value)

    # ---- models ----
    def load_model(self, ref: str) -> dict:
        return json.loads((self.vanilla / "models" / f"{strip(ref)}.json").read_text())

    def write_model(self, path: str, model: dict) -> str:
        target = PACK / "models" / "gray" / f"{path}.json"
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(model, indent=2, sort_keys=True) + "\n")
        return f"dbsdw:gray/{path}"

    def gray_model(self, ref: str) -> str:
        path = strip(ref)
        if path.startswith("builtin/"):
            return ref
        if path in self.models_done:
            return f"dbsdw:gray/{path}"
        self.models_done.add(path)
        model = self.load_model(path)
        textures: dict = {}
        chain = [model]
        parent = model.get("parent")
        while parent and not strip(parent).startswith("builtin/"):
            parent_model = self.load_model(parent)
            chain.append(parent_model)
            parent = parent_model.get("parent")
        for m in reversed(chain):  # child overrides parent
            textures.update(m.get("textures", {}))
        copy = dict(model)
        if "parent" in copy:
            parent_ref = copy["parent"]
            copy["parent"] = parent_ref if ":" in parent_ref else f"minecraft:{parent_ref}"
        copy["textures"] = {k: self.gray_value(v) for k, v in sorted(textures.items())}
        return self.write_model(path, copy)

    def flat_shield(self) -> dict:
        """The shield has no texture override: a flat item of its gray front (12 x 22 at 1,1 of the entity texture)."""
        source = self.vanilla / "textures" / "entity" / "shield" / "shield_base_nopattern.png"
        front = Image.open(source).convert("RGBA").crop((1, 1, 13, 23)).resize((9, 16), Image.NEAREST)
        icon = Image.new("RGBA", (16, 16))
        icon.paste(front, (4, 0))
        target = PACK / "textures" / "item" / "gray" / "shield_front.png"
        target.parent.mkdir(parents=True, exist_ok=True)
        gray_image(icon).save(target, optimize=True)
        self.textures_done.add("item/shield_front")
        model = self.write_model("item/shield_flat", {"parent": "minecraft:item/generated",
                                                      "textures": {"layer0": "dbsdw:item/gray/shield_front"}})
        return {"type": "minecraft:model", "model": model}

    # ---- item definitions ----
    def simplify(self, node: dict, item: str) -> dict:
        kind = strip(node["type"])
        if kind == "model":
            out = {"type": "minecraft:model", "model": self.gray_model(node["model"])}
            if "transformation" in node:
                out["transformation"] = node["transformation"]
            return out
        if kind == "composite":
            return {"type": "minecraft:composite", "models": [self.simplify(m, item) for m in node["models"]]}
        if kind == "select":
            if strip(node.get("property", "")) == "display_context":
                for case in node.get("cases", []):
                    when = case["when"] if isinstance(case["when"], list) else [case["when"]]
                    if "gui" in when:
                        return self.simplify(case["model"], item)
            if "fallback" in node:
                return self.simplify(node["fallback"], item)
            return self.simplify(node["cases"][0]["model"], item)
        if kind == "range_dispatch":
            if "fallback" in node:
                return self.simplify(node["fallback"], item)
            return self.simplify(node["entries"][0]["model"], item)
        if kind == "condition":
            return self.simplify(node["on_false"], item)
        if kind == "special":
            special = dict(node["model"])
            if strip(special["type"]) == "shield":
                return self.flat_shield()
            if strip(special["type"]) == "head" and special.get("kind") in HEAD_TEXTURES:
                source = HEAD_TEXTURES[special["kind"]]
                name = source.rsplit("/", 1)[1]
                self.write_gray_png(self.vanilla / "textures" / "entity" / f"{source}.png",
                                    PACK / "textures" / "entity" / "gray" / f"{name}.png", "entity/" + source)
                special["texture"] = f"dbsdw:gray/{name}"
            else:
                self.problems.append(f"{item}: special {special['type']} kept in colour")
            out = dict(node)
            out["model"] = special
            out["base"] = self.gray_model(node["base"])
            return out
        self.problems.append(f"{item}: unknown model type {kind}")
        return node

    def bake(self, item: str) -> None:
        definition = json.loads((self.vanilla / "items" / f"{item}.json").read_text())
        out = {k: v for k, v in definition.items() if k != "model"}
        out["model"] = self.simplify(definition["model"], item)
        target = PACK / "items" / "gray" / f"{item}.json"
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(out, indent=2, sort_keys=True) + "\n")


def exhibit_items() -> list[str]:
    """One item per exhibit rule in exhibits.yml (as Accepts.icon picks it), without repeats, in file order."""
    names: list[str] = []
    for rule in re.findall(r'accepts: "([^"]+)"', EXHIBITS.read_text()):
        if rule.startswith("item:"):
            name = rule[5:].split(",")[0].lower()
        elif rule.startswith("suffix:"):
            name = "iron" + rule[7:].lower()
        else:
            name = ICONS.get(rule, "iron_sword")
        if name not in names:
            names.append(name)
    return names


def main() -> None:
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    vanilla = Path(sys.argv[1])
    for d in OUT_DIRS:
        shutil.rmtree(PACK / d, ignore_errors=True)
    baker = Baker(vanilla)
    items = exhibit_items()
    for item in items:
        baker.bake(item)
    for p in baker.problems:
        print("note:", p)
    print(f"{len(items)} items, {len(baker.models_done)} models, {len(baker.textures_done)} textures")


if __name__ == "__main__":
    main()
