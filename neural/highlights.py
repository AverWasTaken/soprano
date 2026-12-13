"""Make a small, offline sampler from the Minecraft and simulator galleries."""

import argparse
import base64
import gzip
import json
from pathlib import Path
import tempfile

if __package__:
    from .view import bundle
else:
    from view import bundle


GAME = ("widelane", "terraces", "descenders", "rightgrade", "stepnear", "steproof", "bendroof", "meadow",
        "catwalk", "encore", "glissade", "railneo", "floe", "millrace", "basin")
SIM = ("Brake before takeoff", "Uphill cave turn", "Jump Boost in a tunnel",
       "Covered staircase", "One more stride under a beam", "natural ascent", "natural descent")
RESULTS = Path(__file__).parent / "results"


def records(page):
    """The viewer writes one record per line. Yield replay entries only."""
    with page.open(encoding="utf-8") as source:
        for line in source:
            _, start, current = line.partition('id="bundle">[')
            if start:
                break
        else:
            raise ValueError(f"No replay gallery at {page}")
        # Older galleries have the entire array on a single line.
        while current:
            content, end, _ = current.partition("]</script>")
            for entry in json.loads("[" + content.rstrip().removesuffix(",") + "]"):
                if isinstance(entry.get("data"), dict):
                    yield entry
            if end:
                return
            current = source.readline()
    raise ValueError(f"Incomplete gallery at {page}")


def select(page, keys, live, *, sprint=False):
    chosen = {}
    for item in records(page):
        info = item["data"]
        key = info["course"] if live else info.get("label", info["course"])
        if key not in keys or info.get("profile") == "Fast Mode" or (info.get("profile") == "Sprint jumping") != sprint:
            continue
        if key in chosen:
            raise ValueError(f"Duplicate replay for {key}")
        data = (json.loads(gzip.decompress(base64.b64decode(item["compressed"], validate=True)))
                if "compressed" in item else info)
        if live:
            if (data["policy"] != "Cadence-1 Distilled"
                    or data["comparison"]["policy"] != ("Soprano + sprint jumps" if sprint else "Stock Soprano")
                    or data.get("source") in ("simulator", "reference")):
                raise ValueError(f"Expected the paired Distilled race for {key}")
        elif data.get("source") != "simulator":
            raise ValueError(f"Expected simulation for {key}")
        # Keep the small gallery focused on the bundled policy and stock.
        # When available, include the earlier build and its own control.
        prior = "Earlier Cadence"
        others = data.pop("alternatives", [])
        paired = data.pop("paired", {})
        scenes = data.pop("scenes", {})
        previous = [r for r in others if r["policy"] == prior]
        if live and previous:
            if len(previous) != 1 or paired.get(prior, {}).get("policy") != "Stock Soprano":
                raise ValueError(f"Expected matching stock run for the earlier build on {key}")
            data["alternatives"] = previous
            data["paired"] = {prior: paired[prior]}
            if prior in scenes:
                data["scenes"] = {prior: scenes[prior]}
        label = data.get("label") or key.replace("_", " ").capitalize()
        data["label"] = ("Minecraft · " if live else "Simulator · ") + label
        chosen[key] = data
    missing = set(keys) - chosen.keys()
    if missing:
        raise ValueError(f"Missing replays in {page}: {', '.join(sorted(missing))}")
    return [chosen[key] for key in keys]


def sampler(game, simulator, output, game_keys=GAME, sim_keys=SIM, logs=None, *, sprint=False):
    if output.suffix.lower() != ".html" or output.exists():
        raise ValueError("Choose a new HTML output")
    if logs is None:
        logs = [("Large teacher", RESULTS / "full/progress.jsonl"),
                ("Distilled", RESULTS / "student/progress.jsonl"),
                ("Flight Approach", RESULTS / "parkour/approach/progress.jsonl")]
    with tempfile.TemporaryDirectory() as folder:
        files, charts = [], []
        races = select(game, ("flat", *game_keys), True, sprint=True) if sprint else []
        for race in races + select(game, game_keys, True) + select(simulator, sim_keys, False):
            path = Path(folder) / f"race-{len(files)}.json"
            path.write_text(json.dumps(race, allow_nan=False))
            files.append(path)
        for name, log in logs:
            path = Path(folder) / f"run-{len(charts)}.jsonl"
            with path.open("w") as out, log.open() as src:
                for line in src:
                    row = json.loads(line)
                    # The chart reads aggregate measures only. Keep every step.
                    out.write(json.dumps({k: v for k, v in row.items() if not isinstance(v, (list, dict))}) + "\n")
            charts.append((name, path))
        bundle(files, charts, output, lazy=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path, help="Folder with Minecraft.html and Simulator.html")
    parser.add_argument("--sprint", action="store_true", help="Include the extra runs with Soprano sprint jumps enabled")
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    sampler(args.folder / "Minecraft.html", args.folder / "Simulator.html", args.out, sprint=args.sprint)
    print(args.out.resolve())
