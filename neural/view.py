"""Bundle a Soprano replay, training log, or both into a standalone HTML viewer."""

import argparse
import json
from pathlib import Path
import subprocess
import tempfile


def bundle(replay, metrics, output):
    template = Path(__file__).with_name("viewer.html")
    replays = ([replay] if isinstance(replay, Path) else replay) or []
    logs = ([(metrics.name, metrics)] if isinstance(metrics, Path) else metrics) or []
    for source in (*replays, *(p for _, p in logs), template, Path(__file__)):
        if source and (output.resolve() == source.resolve() or
                       (output.exists() and output.samefile(source))):
            raise ValueError("Choose an output path separate from the viewer and input files.")

    records = []
    for replay in replays:
        data = json.loads(replay.read_text(encoding="utf-8-sig"))
        if not isinstance(data, dict) or data.get("version") != 1 or not data.get("ticks"):
            raise ValueError(f"{replay} needs a version 1 replay with recorded ticks.")
        records.append({"name": replay.name, "data": data})
    for name, metrics in logs:
        rows = []
        with metrics.open(encoding="utf-8-sig") as stream:
            for i, line in enumerate(stream, 1):
                if not line.strip():
                    continue
                try:
                    row = json.loads(line)
                except json.JSONDecodeError as exc:
                    raise ValueError(f"{metrics} line {i} has invalid JSON.") from exc
                if not isinstance(row, dict) or "step" not in row:
                    raise ValueError(f"{metrics} line {i} needs a training step.")
                rows.append(row)
        if not rows:
            raise ValueError(f"{metrics} has no training records.")
        records.append({"name": name, "data": rows})

    # Escape '<' even inside JS strings so a recorded name cannot close the script tag.
    payload = json.dumps(records, allow_nan=False, separators=(",", ":")).replace("<", r"\u003c")
    html = template.read_text(encoding="utf-8")
    before, marker, after = html.partition('id="bundle">null</script>')
    if not marker:
        raise ValueError("Missing data placeholder in viewer.html.")
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(before + 'id="bundle">' + payload + "</script>" + after, encoding="utf-8")


def physics(output):
    """Run both checks first. Only the uninterrupted trajectory goes in the gallery."""
    root = Path(__file__).resolve().parent
    if output.suffix.lower() != ".html" or output.exists():
        raise ValueError("Choose a new HTML output for the physics gallery")
    with tempfile.TemporaryDirectory() as temp:
        trace = root / "reference/minecraft-26.4.tsv.gz"
        subprocess.run([root / "run", "verify", trace, temp], cwd=root.parent, check=True)
        files = sorted(Path(temp).glob("*.json"))
        if not files:
            raise ValueError("No verified simulations")
        bundle(files, None, output)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("replay", type=Path, nargs="*", help="One or more replay JSON files")
    parser.add_argument("--physics", action="store_true", help="Verify and replay the Minecraft 26.4 input scripts")
    parser.add_argument("--metrics", type=Path, help="Training progress JSONL")
    parser.add_argument("--log", action="append", nargs=2, metavar=("LABEL", "FILE"), default=[],
                        help="Attach a named training log, repeat for more runs")
    parser.add_argument("--out", type=Path, required=True, help="HTML file to write")
    args = parser.parse_args()
    supplied = args.replay or args.metrics or args.log
    if args.physics and supplied:
        parser.error("Use --physics on its own with --out.")
    if not args.physics and not supplied:
        parser.error("Provide a replay, --metrics, --log or --physics.")
    try:
        if args.physics:
            physics(args.out)
        else:
            logs = [(args.metrics.name, args.metrics)] if args.metrics else []
            bundle(args.replay, logs + [(label, Path(path)) for label, path in args.log], args.out)
    except (OSError, ValueError, subprocess.CalledProcessError) as exc:
        parser.error(str(exc))
    print(args.out)


if __name__ == "__main__":
    main()
