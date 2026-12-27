"""Generate vanilla atlas references for dialog labels from a Minecraft client JAR."""
import json
from pathlib import Path
import sys
from zipfile import ZipFile

client, output = map(Path, sys.argv[1:])
prefix = "assets/minecraft/"
overrides = {
    "grass_block": "block/grass_block_side",
    "compass": "item/compass_16",
    "recovery_compass": "item/recovery_compass_16",
    "clock": "item/clock_00",
    "player_head": "item/name_tag",
    "elytra": "item/elytra",
}
with ZipFile(client) as jar:
    files = set(jar.namelist())

    def local(name):
        return name.removeprefix("minecraft:") if ":" not in name or name.startswith("minecraft:") else ""

    def read(name):
        return json.loads(jar.read(prefix + name)) if prefix + name in files else {}

    def sprite(name):
        name = local(name)
        if name.startswith(("item/", "block/")) and prefix + "textures/" + name + ".png" in files:
            return name

    def textures(name, seen):
        name = local(name)
        if not name or name in seen:
            return {}
        entry = read("models/" + name + ".json")
        return {**textures(entry.get("parent", ""), seen | {name}), **entry.get("textures", {})}

    def model_sprite(name):
        tex = textures(name, set())
        for key in ("layer0", "front", "side", "all", "top", "texture", "particle", *tex):
            value = tex.get(key, "")
            seen = set()
            while value.startswith("#") and value not in seen:
                seen.add(value)
                value = tex.get(value[1:], "")
            if result := sprite(value):
                return result
        return None

    def item_sprite(model):
        if isinstance(model, list):
            return next((found for row in model if (found := item_sprite(row))), None)
        if not isinstance(model, dict):
            return None
        for key in ("model", "base"):
            value = model.get(key)
            if result := (model_sprite(value) if isinstance(value, str) else item_sprite(value)):
                return result
        for key in ("fallback", "on_false", "on_true", "models", "entries", "cases"):
            if result := item_sprite(model.get(key)):
                return result
        return None

    rows = ["# Minecraft vanilla atlas identifiers, generated with tools/generate-dialog-sprites.py."]
    for asset in sorted(files):
        if not asset.startswith(prefix + "items/") or not asset.endswith(".json"):
            continue
        path = asset.removeprefix(prefix)
        item = Path(path).stem
        result = (sprite(overrides.get(item, "")) or sprite("item/" + item)
                  or sprite("block/" + item) or item_sprite(read(path).get("model")))
        if result:
            rows.append(item + "=" + result)
    output.write_text("\n".join(rows) + "\n", encoding="ascii")
    print(f"{len(rows) - 1} item sprite references")
