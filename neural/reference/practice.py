"""Build a clean Minecraft 26.4 practice save with the same four test circuits."""

import argparse
from itertools import product
import json
from pathlib import Path
from queue import Empty, Queue
import re
import shutil
import subprocess
import tempfile
import threading
import time
import zipfile


NAME = "Cadence-1 Parkour"
MAPS = Path(__file__).with_name("circuits.txt")
LANES = (("Catwalk", "cyan", "Fences and panes"),
         ("Skylift", "orange", "Rising and falling jumps"),
         ("Glissade", "light_blue", "Ice and braking"),
         ("Encore", "magenta", "Wall jumps"))
CENTERS = (288, 304, 320, 336)
COLORS = ("#58f4e9", "#ffb26e", "#89ceff", "#f39fff")
FORMAT = 129


def lanes(source=MAPS):
    """Expand only the allowed materials and the space owned by each lane."""
    routes = {title.lower(): {} for title, _, _ in LANES}
    materials = {"smooth_quartz", "oak_fence", "glass_pane", "cobblestone_wall",
                 "packed_ice", "blue_ice", "stone_slab", "orange_concrete",
                 "cyan_concrete", "lime_concrete", "light_blue_concrete"}
    for row in source.read_text().splitlines():
        values = row.split("#")[0].split()
        if not values:
            continue
        if len(values) not in (5, 8) or values[0] not in routes or values[1] not in materials:
            raise ValueError(row)
        route = routes[values[0]]
        xyz = list(map(int, values[2:]))
        if len(xyz) == 3:
            xyz *= 2
        spans = []
        for axis, (lo, hi) in enumerate(((-5, 5), (-1, 6), (-3, 58))):
            start, end = xyz[axis], xyz[axis+3]
            if not lo <= start <= end <= hi:
                raise ValueError(row)
            spans.append(range(start, end+1))
        for block in product(*spans):
            route[block] = values[1]
    for name, route in routes.items():
        if route.get((0, -1, 0)) != "smooth_quartz" or route.get((0, -1, 56)) != "lime_concrete":
            raise ValueError(f"Missing start or finish on {name}")
    return routes


def build_commands():
    yield from ("difficulty peaceful", "gamerule spawn_mobs false", "gamerule advance_time false",
                "gamerule advance_weather false", "gamerule respawn_radius 0", "gamerule show_advancement_messages false",
                "gamerule send_command_feedback false", "gamerule random_tick_speed 0", "weather clear",
                "time set day", "setworldspawn 312 280 296 0 10")
    for key in ("lane", "state", "time", "sec", "frac", "pb1", "pb2", "pb3", "pb4"):
        yield f"scoreboard objectives add cd_{key} dummy"
    yield "scoreboard objectives add race trigger"
    yield "scoreboard players set #20 cd_time 20"
    yield "scoreboard players set #5 cd_time 5"

    # A recessed grid catches missed jumps. It never supports an alternate
    # path to an island. There are no gates or commands on the racing surface.
    yield "fill 281 274 290 343 274 367 gray_concrete"
    for z in range(302, 367, 8):
        yield f"fill 281 274 {z} 343 274 {z} polished_deepslate"
    for x in range(284, 342, 8):
        yield f"fill {x} 274 302 {x} 274 367 polished_deepslate"
    yield "fill 283 279 292 341 279 302 smooth_quartz"
    yield "fill 283 279 292 341 279 292 sea_lantern"
    yield "fill 283 279 302 341 279 302 polished_blackstone"
    yield "fill 310 279 294 314 279 298 polished_blackstone"
    yield "setblock 312 279 296 sea_lantern"
    routes = lanes()
    for x, (name, tint, _) in zip(CENTERS, LANES):
        yield f"fill {x-2} 279 293 {x+2} 279 302 {tint}_concrete"
        yield f"fill {x} 279 299 {x} 279 302 smooth_quartz"
        yield f"fill {x} 274 306 {x} 274 364 {tint}_concrete"
        for sign in (-1, 1):
            a = x + 3*sign
            yield f"fill {a} 279 294 {a} 279 302 sea_lantern"
            for z in (302, 363):
                yield f"fill {a} 275 {z} {a} 283 {z} {tint}_concrete"
                yield f"fill {a} 280 {z} {a} 282 {z} sea_lantern"
                yield f"setblock {a} 284 {z} {tint}_concrete"
        for z in (302, 363):
            yield f"fill {x-2} 284 {z} {x+2} 284 {z} {tint}_concrete"
            yield f"setblock {x} 284 {z} sea_lantern"
        for (dx, dy, dz), material in routes[name.lower()].items():
            block = material + ("[type=bottom]" if material == "stone_slab" else "")
            yield f"setblock {x+dx} {280+dy} {306+dz} {block}"


def component(text, color="white", lane=None, suggest=None):
    obj = {"text": text, "color": color}
    if lane is not None:
        obj["click_event"] = {"action": "run_command", "command": f"/trigger race set {lane}"}
    if suggest:
        obj["click_event"] = {"action": "suggest_command", "command": suggest}
    return obj


def chat(*parts):
    return "tellraw @s " + json.dumps(list(parts), separators=(",", ":"))


def score(key):
    return {"score": {"name": "@s", "objective": "cd_"+key}}


def functions():
    """Per-player timing. Nothing in the distributed pack edits a block."""
    tips = [chat(component("Cadence-1   /   Parkour", "aqua")),
            chat(component("Choose a lane in chat. Run it by hand or with #goto.", "gray"))]
    for i, ((name, _, detail), color) in enumerate(zip(LANES, COLORS), 1):
        tips.append(chat(component(f"[{i}  {name}]  ", color, i), component(detail, "gray", i)))
    tips.append(chat(component("For Cadence, turn on parkour and neos. Turn off breaking and placing.", "gray")))
    tips.append(chat(*[component(f"[{cmd}] ", "aqua", suggest="#"+cmd) for cmd in
                       ("allowParkour true", "allowNeos true", "allowBreak false", "allowPlace false")]))
    menu = chat(component("[Retry]  ", "green", 6), component("[Choose a lane]", "aqua", 5))
    yield "tick", ["execute as @a[gamemode=!spectator] at @s if dimension minecraft:overworld run function cadence:player"]
    # A player returning from the finish can use the menu or retry without
    # restarting the save. These commands have no effect on other players.
    player = ["execute unless score @s cd_lane matches 0..4 run function cadence:lobby",
              "scoreboard players enable @s race",
              "execute if score @s race matches 5 run function cadence:lobby",
              "execute if score @s race matches 6 run scoreboard players operation @s race = @s cd_lane"]
    for i in range(1, 5):
        player.append(f"execute if score @s race matches {i} run function cadence:select{i}")
    player += ["execute unless score @s race matches 0 run scoreboard players set @s race 0",
               "execute if entity @s[y=276,dy=-340] run function cadence:fall",
               "execute if score @s cd_lane matches 1..4 if score @s cd_state matches 0 if entity @s[x=281,y=278,z=306.92,dx=62,dy=9,dz=58] run scoreboard players set @s cd_state 1",
               "execute if score @s cd_state matches 1 run function cadence:time"]
    yield "player", player
    yield "lobby", ["scoreboard players set @s cd_lane 0", "scoreboard players set @s cd_state 0",
                    "tp @s 312.5 280 296.5 0 10", *tips]
    yield "fall", ["execute if score @s cd_lane matches 0 run function cadence:lobby",
                   *[f"execute if score @s cd_lane matches {i} run function cadence:start{i}" for i in range(1, 5)],
                   "title @s actionbar "+json.dumps(component("Missed landing    /    Back at the start", "gold"))]
    timer = ["scoreboard players add @s cd_time 1", "scoreboard players operation @s cd_sec = @s cd_time",
             "scoreboard players operation @s cd_sec /= #20 cd_time",
             "scoreboard players operation @s cd_frac = @s cd_time",
             "scoreboard players operation @s cd_frac %= #20 cd_time",
             "scoreboard players operation @s cd_frac *= #5 cd_time"]
    for check, dot in (("..9", ".0"), ("10..", ".")):
        face = [component("TIME    ", "aqua"), score("sec"), component(dot), score("frac"), component(" s", "gray")]
        timer.append(f"execute if score @s cd_frac matches {check} run title @s actionbar "+json.dumps(face))
    for i, (x, (name, _, _), color) in enumerate(zip(CENTERS, LANES, COLORS), 1):
        timer.append(f"execute if score @s cd_lane matches {i} if entity @s[x={x},y=279,z=362,dx=0,dy=1,dz=0] if block ~ ~-0.01 ~ lime_concrete run function cadence:finish{i}")
        yield f"start{i}", [f"tp @s {x+.5} 280 306.5 0 10", "scoreboard players set @s cd_state 0",
                            "scoreboard players set @s cd_time 0", f"scoreboard players set @s cd_lane {i}"]
        goto = f"#goto {x} 280 362"
        yield f"select{i}", [f"function cadence:start{i}", chat(component(f"{name}   /   ", color),
                                 component(goto, "white", suggest=goto)), menu]
        pb = f"cd_pb{i}"
        yield f"finish{i}", ["scoreboard players set @s cd_state 2",
                             f"execute unless score @s {pb} matches 1.. run scoreboard players operation @s {pb} = @s cd_time",
                             f"scoreboard players operation @s {pb} < @s cd_time",
                             chat(component(name+"   ", color), score("time"), component(" ticks    /    Best  ", "gray"),
                                  score(f"pb{i}"), component(" ticks", "gray")), menu]
    yield "time", timer


def write_pack(root):
    base = root / "data/cadence/function"
    base.mkdir(parents=True)
    (root / "pack.mcmeta").write_text(json.dumps({"pack": {"min_format": FORMAT, "max_format": FORMAT,
                                     "description": "Cadence-1 parkour timer"}}))
    tags = root / "data/minecraft/tags/function"
    tags.mkdir(parents=True)
    (tags / "tick.json").write_text(json.dumps({"values": ["cadence:tick"]}))
    for name, commands in functions():
        (base / (name+".mcfunction")).write_text("\n".join(commands)+"\n")
    builder = base / "build.mcfunction"
    builder.write_text("\n".join(build_commands())+"\n")
    return builder


def open_server(folder, java, jar, log):
    command = [str(java), "-XX:ActiveProcessorCount=2", "-Xmx1500m", "-jar", str(jar), "nogui"]
    lines = Queue()
    proc = subprocess.Popen(command, cwd=folder, text=True, encoding="utf-8", errors="replace",
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, stdin=subprocess.PIPE)

    def collect():
        for line in proc.stdout:
            log.write(line)
            log.flush()
            lines.put(line)
        lines.put(None)

    reader = threading.Thread(target=collect, daemon=True)
    reader.start()

    def expect(pattern, timeout=45):
        end = time.monotonic()+timeout
        while time.monotonic() < end:
            try:
                line = lines.get(timeout=max(.01, end-time.monotonic()))
            except Empty:
                break
            if line is None:
                raise RuntimeError("Server exited during map assembly")
            if re.search(r"/ERROR\]|Failed to load function|Unknown or incomplete command", line):
                raise RuntimeError(line.strip())
            if re.search(pattern, line):
                return line
        raise TimeoutError(pattern)

    def send(command):
        proc.stdin.write(command+"\n")
        proc.stdin.flush()

    try:
        expect(r"Done \(.*\)! For help", 100)
        send("forceload add 280 288 344 368")
        # Check loaded chunks at the four boundaries before issuing any fills.
        bounds = " ".join(f"if loaded {x} 280 {z}" for x, z in product((280, 344), (288, 368)))
        for _ in range(60):
            send("execute "+bounds+" run say CD_READY")
            send("say CD_CHECK")
            if "CD_READY" in expect(r"CD_READY|CD_CHECK"):
                break
            time.sleep(.25)
        else:
            raise RuntimeError("Course area did not load")
        send("function cadence:build")
        send("say CD_BUILT")
        expect("CD_BUILT")
        for x in CENTERS:
            send(f"execute if block {x} 279 306 smooth_quartz if block {x} 279 362 lime_concrete run say CD_FINISH_{x}")
            expect(f"CD_FINISH_{x}", 5)
        send("forceload remove all")
        send("save-all flush")
        expect("Saved the game")
        send("stop")
        if proc.wait(timeout=60):
            raise RuntimeError("Server did not close cleanly")
    finally:
        if proc.poll() is None:
            try:
                send("stop")
                proc.wait(timeout=20)
            except (BrokenPipeError, subprocess.TimeoutExpired):
                proc.kill()
                proc.wait(timeout=10)
        reader.join(timeout=5)
        proc.stdin.close()
        proc.stdout.close()


def world_files(world):
    # Never archive a server directory or a player's files.
    for path in sorted(world.rglob("*")):
        if not path.is_file() or path.is_symlink():
            continue
        member = path.relative_to(world)
        if member.as_posix() == "level.dat" or member.parts[0] in ("data", "dimensions", "datapacks"):
            if path.suffix in (".dat", ".mca", ".mcmeta", ".json", ".mcfunction"):
                yield path, f"{NAME}/{member.as_posix()}"


def build(args):
    dest = args.out.resolve()
    if dest.suffix != ".zip" or dest.exists():
        raise ValueError("Choose a new .zip name")
    if not re.search(r"^eula=true\s*$", args.eula.read_text(), re.M):
        raise ValueError("Expected the previously accepted EULA file from the local lab")
    if args.server.name != "minecraft-26.4-server.jar":
        raise ValueError("Expected the 26.4 server bundle")
    dest.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=dest.parent) as temp:
        folder = Path(temp)
        world = folder / NAME
        builder = write_pack(world / "datapacks/cadence")
        settings = {"level-name": NAME, "level-type": "minecraft:flat", "generate-structures": "false",
                    "generator-settings": json.dumps({"biome": "minecraft:plains",
                        "layers": [{"block": "minecraft:bedrock", "height": 1}]}),
                    "level-seed": "26041312", "gamemode": "adventure", "server-ip": "127.0.0.1", "server-port": "0",
                    "difficulty": "peaceful", "spawn-protection": "0", "view-distance": "5", "simulation-distance": "4",
                    "online-mode": "false", "enforce-secure-profile": "false", "enable-rcon": "false",
                    "enable-query": "false", "white-list": "true", "max-players": "1"}
        (folder / "server.properties").write_text("".join(f"{k}={v}\n" for k, v in settings.items()))
        shutil.copyfile(args.eula, folder/"eula.txt")
        with dest.with_suffix(".log").open("x") as log:
            open_server(folder, args.java, args.server.resolve(strict=True), log)
        builder.unlink()
        if not (world / "level.dat").is_file():
            raise RuntimeError("No 26.4 save")
        with zipfile.ZipFile(folder/"arena.zip", "x", zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
            for path, member in world_files(world):
                archive.write(path, member)
        (folder / "arena.zip").rename(dest)
    print(dest, dest.stat().st_size, "bytes")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--server", type=Path, required=True)
    cli.add_argument("--java", default="java")
    cli.add_argument("--eula", type=Path, required=True, help="An already accepted EULA from the lab")
    cli.add_argument("--out", type=Path, required=True)
    build(cli.parse_args())
