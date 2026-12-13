"""Generate fresh local Java 26.4 regions in the HP lab. No saves are imported."""

import argparse
import hashlib
import importlib.util
from pathlib import Path
import queue
import shutil
import socket
import subprocess
import tempfile
import threading
import time

ROOT = Path(__file__).resolve().parents[2]
RAW = ROOT / "neural/build/terrain/raw"
SEEDS = {"train": range(26040101, 26040109), "validation": range(26040201, 26040203),
         "test": range(26040301, 26040303), "audit": range(26040401, 26040405),
         "reserve": range(26040501, 26040509)}
# The long live trips never go into a simulator or training bundle.
EXPEDITION_SEED = 26040601
# Playtest seeds never enter SEEDS or the anonymized simulator bundle.
LIVE = {"development": 4254578806446279791, "unseen": 2641202612, "expedition": EXPEDITION_SEED}
REGION = Path("world/dimensions/minecraft/overworld/region/r.0.0.mca")


def stage_region(server, seed, selection, raw=RAW):
    """Give a fresh server the original terrain, with no player, entity or planner data."""
    if selection == "revisit":
        split = next((name for name in ("validation", "test", "audit", "reserve") if seed in SEEDS[name]), None)
    elif selection == "risers":
        split = "test" if seed == 26040302 else None
    else:
        split = {"outside": "expedition", "expedition": "expedition", "unseen": "unseen",
                 "all": "development"}.get(selection)
        if LIVE.get(split) != seed:
            split = None
    if split is None:
        raise ValueError(f"No matching region for {selection} on seed {seed}")
    folder = raw / split / str(seed)
    if not (folder / "ready").is_file() or (folder / "ready").read_text().strip() != f"26.4 {seed}":
        raise ValueError(f"Generate the 26.4 terrain with neural/reference/hp.sh terrain {split}")
    source, target = folder / REGION, server / REGION
    target.parent.mkdir(parents=True, exist_ok=True)
    # Hard links could let a save by this server change future trials.
    with source.open("rb") as original, target.open("xb") as copy:
        shutil.copyfileobj(original, copy)
    with source.open("rb") as original, target.open("rb") as copy:
        digest = hashlib.file_digest(original, "sha256").hexdigest()
        if hashlib.file_digest(copy, "sha256").hexdigest() != digest:
            raise ValueError("Terrain copy changed")
    (server.parent / "region.sha256").write_text(f"{digest}  {seed}\n")
    return digest


def lab():
    spec = importlib.util.spec_from_file_location("pt", Path.home() / "pt/harness.py")
    pt = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(pt)
    pt.WT = str(ROOT)
    if pt.mc_version() != "26.4":
        raise RuntimeError("Expected a Java 26.4 checkout")
    return pt


def generate(pt, parent, seed):
    output = parent / str(seed)
    if (output / "ready").exists():
        return
    if output.exists():
        raise FileExistsError(output)
    parent.mkdir(parents=True, exist_ok=True)
    folder = Path(tempfile.mkdtemp(prefix=f"preparing-{seed}-", dir=parent))
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    pt.write_server_dir(str(folder), seed, port)
    command = [pt.JAVA, "-XX:ActiveProcessorCount=2", "-Xmx2G", "-jar", pt.find_server_jar(), "nogui"]
    started = time.monotonic()
    deadline = started + 270
    with subprocess.Popen(command, cwd=folder, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                          stderr=subprocess.STDOUT, text=True, errors="replace") as proc:
        lines = queue.Queue()

        def read():
            with (folder / "console.log").open("w") as log:
                for line in proc.stdout:
                    log.write(line)
                    log.flush()
                    lines.put(line)

        def send(command):
            proc.stdin.write(command + "\n")
            proc.stdin.flush()

        def wait_for(needle, check=None):
            again = 0
            while time.monotonic() < deadline:
                if proc.poll() is not None:
                    raise RuntimeError(f"Server exited. See {folder}/console.log")
                if check and time.monotonic() >= again:
                    send(check)
                    again = time.monotonic() + 2
                try:
                    line = lines.get(timeout=1)
                except queue.Empty:
                    continue
                if needle in line:
                    return
            raise TimeoutError(f"World generation timed out. See {folder}/console.log")

        reader = threading.Thread(target=read, daemon=True)
        reader.start()
        try:
            wait_for("]: Done (")
            send("forceload add 256 256 447 447")
            # The tile and its corners must actually be generated before saving.
            # All 144 chunk statuses are also checked during mask extraction.
            checks = " ".join(f"if loaded {x} 0 {z}" for x in (256, 352, 447) for z in (256, 352, 447))
            wait_for("[Server] CADENCE_TERRAIN_READY", f"execute {checks} run say CADENCE_TERRAIN_READY")
            send("save-all flush")
            wait_for("Saved the game")
        finally:
            if proc.poll() is None:
                send("stop")
                try:
                    proc.wait(timeout=45)
                except subprocess.TimeoutExpired:
                    proc.terminate()
                    try:
                        proc.wait(timeout=10)
                    except subprocess.TimeoutExpired:
                        proc.kill()
                        proc.wait()
            reader.join(timeout=3)
        if proc.returncode:
            raise RuntimeError(f"World generation failed. See {folder}/console.log")
    region = folder / REGION
    if not region.is_file():
        raise RuntimeError(f"World generation returned no region in {folder}")
    (folder / "ready").write_text(f"26.4 {seed}\n")
    folder.rename(output)
    print(f"{seed} ready in {time.monotonic()-started:.1f} s", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("split", choices=(*SEEDS, "all", *LIVE))
    parser.add_argument("--count", type=int, help="Limit seeds per split for a quick check")
    args = parser.parse_args()
    pt = lab()
    pt.take_lock()
    try:
        for split in SEEDS if args.split == "all" else [args.split]:
            worlds = [LIVE[split]] if split in LIVE else SEEDS[split]
            for seed in worlds[:args.count]:
                if any((Path.home() / "bt" / name).exists() for name in ("NO_BUILDS", "RELEASE_PRIORITY")):
                    raise SystemExit("Paused at a world boundary for release priority")
                mem = dict(line.split(":", 1) for line in Path("/proc/meminfo").read_text().splitlines())
                if int(mem["MemAvailable"].split()[0]) < 4200000:
                    raise SystemExit("Low memory before the next world")
                generate(pt, RAW / split, seed)
    finally:
        pt.release_lock()


if __name__ == "__main__":
    main()
