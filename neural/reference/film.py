"""Align pairs from the HP lab's own 10 or 20 fps Xvfb recording. Real time until finish, then freeze."""

import argparse
import csv
from dataclasses import dataclass
import math
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

if __package__:
    from .courses import CRUISE, takeoff
else:
    from courses import CRUISE, takeoff


@dataclass(frozen=True)
class Attempt:
    start: float
    seconds: float
    ticks: int
    result: str
    title: str
    sprint_jumps: tuple[float, ...] | None = None
    sprint_changes: tuple[tuple[float, bool], ...] = ()


def pairs(run):
    """Both timestamps use the wall clock. Check against the monotonic tick samples."""
    jar = run / "soprano-under-test.jar"
    interaction_title = "Cadence-2 experimental"
    if jar.is_file():
        with zipfile.ZipFile(jar) as archive:
            if "assets/soprano/cadence/Cadence-3-Stair.bin" in archive.namelist():
                interaction_title = "Cadence-3 experimental"
    log = (run / "ffmpeg.log").read_text(errors="replace")
    video = re.search(r"Input #0, x11grab,.*?start: (\d+\.\d+)", log, re.S)
    if not video:
        raise ValueError("Need the original X11 capture clock")
    start = float(video[1])
    marks = {}
    with (run / "gradle.log").open(errors="replace") as game:
        for line in game:
            event = re.search(r"SOPRANO_COURSE_BEGIN course=(\w+) mode=(on|off) .* model=(\w+) fastMode=(\w+).* wallMs=(\d+)", line)
            if not event:
                continue
            course, mode, model, fast, stamp = event.groups()
            title = "Soprano Fast" if fast == "true" else "Soprano"
            if " sprintPreset=true " in line:
                title = "Soprano + sprint jumps"
            if mode == "on" or " cadenceInteractions=" in line:
                title = "Cadence-1" if model == "BUNDLED" else "Cadence-1 " + model.title()
                if " cadenceInteractions=true " in line:
                    title = interaction_title
            marks[course, mode] = int(stamp)/1000 - start, title
    result = {}
    with (run / "course-ticks.tsv").open() as file:
        previous, last = None, None
        for row in csv.DictReader(file, delimiter="\t"):
            name, mode = row["course"], row["mode"]
            if last != (name, mode):
                previous = None
                sprint_changes = []
                jumps = [] if row["tick"] == "0" and "sprint" in row and "jump" in row else None
                last = name, mode
            if jumps is not None and previous and row["sprint"] == "true" and takeoff(previous, row):
                jumps.append(int(row["elapsed_ns"])/1e9)
            if name in CRUISE and (previous is None or previous["sprint"] != row["sprint"]):
                sprint_changes.append((int(row["elapsed_ns"])/1e9, row["sprint"] == "true"))
            previous = row
            if not row["result"]:
                continue
            offset, title = marks[name, mode]
            length = int(row["elapsed_ns"])/1e9
            ticks = int(row["tick"])
            if offset < .3 or abs(length-ticks/20) > max(.5, length*.1):
                raise ValueError(f"Check recording alignment for {name}")
            result.setdefault(name, {})[mode] = Attempt(
                offset, length, ticks, row["result"], title, None if jumps is None else tuple(jumps),
                tuple(sprint_changes))
    if not result or any(set(pair) != {"on","off"} for pair in result.values()):
        raise ValueError("Missing paired recordings")
    return result


def timestamp(frame, fps=10):
    centiseconds = frame * 100 // fps
    seconds, fraction = divmod(centiseconds, 100)
    return f"{seconds//3600}:{seconds//60%60:02}:{seconds%60:02}.{fraction:02}"


def captions(index, name, players, frames, fps=10):
    text = """[Script Info]
ScriptType: v4.00+
PlayResX: 1280
PlayResY: 480
ScaledBorderAndShadow: yes
[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Line,DejaVu Sans,24,&H00FFFFFF,&H00FFFFFF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,0,0,4,0,0,0,1
[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
"""
    def title(x,y,label,color,size=24,anchor=4,first=0,until=None):
        last = frames if until is None else until
        return (f"Dialogue: 0,{timestamp(first, fps)},{timestamp(last, fps)},Line,,0,0,0,,"
                rf"{{\an{anchor}\pos({x},{y})\fs{size}\c&H{color}&}}{label}" + "\n")
    solo = len(players) == 1
    if solo:
        text = text.replace("PlayResY: 480", "PlayResY: 840")
    text += title(22,28,f"{index:02}", "BCC5A0", 21)
    text += title(78,28,name,"FFFFFF",27)
    text += title(1258,28,"Minecraft Java 26.4     /     Live course test","DFD5BA",20,6)
    for i, player in enumerate(players):
        x = 640*i
        color = "BDFFD6" if solo or i else "DBCEB7"
        y = 810 if solo else 450
        text += title(x+22,y,player.title,color)
        if solo and player.sprint_changes:
            states = [(round(.3*fps)+round(t*fps), sprint) for t, sprint in player.sprint_changes]
            states.append((round(.3*fps)+round(player.seconds*fps), False))
            for (start, sprint), (end, _) in zip(states, states[1:]):
                if end > start:
                    text += title(510,y,"Sprint on" if sprint else "Sprint off",
                                  "BDFFD6" if sprint else "DBCEB7",24,5,start,end)
        if player.sprint_jumps is not None and not solo:
            # Match the same pre-roll and capture clock as the real video.
            # A held key in midair never counts as another takeoff.
            changes = [0] + [round(.3*fps)+round(t*fps) for t in player.sprint_jumps]
            for count, (start, end) in enumerate(zip(changes, changes[1:] + [frames])):
                if start < end:
                    text += title(x+350,y,f"Sprint jumps  {count}",color,19,5,start,end)
        if player.result != "success":
            color = "87B3FF"
        outcome = f"{player.ticks} ticks" if player.result == "success" else f"{player.result}  /  {player.ticks} ticks"
        if solo:
            outcome = "Goal request to stop    /    " + outcome
        text += title(1258 if solo else x+617,y,outcome,color,24 if player.result=="success" else 20,6,round(player.seconds*fps)+round(.3*fps))
    return text


def save_clip(src, folder, index, name, pair, solo=False, fps=10):
    players = (pair["on"],) if solo else (pair["off"], pair["on"])
    size = "1280:720" if solo else "640:360"
    frames = math.ceil(max(p.seconds for p in players)*fps)+round(1.5*fps)
    (folder/"titles.ass").write_text(captions(index,name,players,frames,fps))
    args = ["ffmpeg","-hide_banner","-loglevel","error","-nostdin","-filter_complex_threads","1"]
    filters = []
    for i, p in enumerate(players):
        # Start 0.3 seconds before the goal request. Hold the last measured
        # view while the other player finishes. Never show the next teleport.
        count = max(1,round(fps*p.seconds)+round(.3*fps))
        # Keep input durations open. FFmpeg can apply an input -t again
        # after the freeze, cutting the results and the end of the race.
        args.extend(["-threads","1","-ss",f"{p.start-.3:.3f}","-i",str(src)])
        filters.append(f"[{i}:v]trim=end_frame={count},setpts=N/({fps}*TB),scale={size},setsar=1,"
                       f"tpad=stop_mode=clone:stop={frames},trim=end_frame={frames},setpts=N/({fps}*TB)[v{i}]")
    if solo:
        filters.append("[v0]pad=1280:840:0:56:color=0x102C3E,ass=titles.ass[v]")
    else:
        filters.append("[v0][v1]hstack=inputs=2,pad=1280:480:0:56:color=0x102C3E,"
                       "drawbox=x=639:y=56:w=2:h=360:color=0x102C3E:t=fill,ass=titles.ass[v]")
    target = f"clip{index}.mp4"
    args.extend(["-filter_complex",";".join(filters),"-map","[v]","-an","-r",str(fps),"-c:v","libx264",
                 "-preset","veryfast","-crf","18","-pix_fmt","yuv420p","-threads","2",target])
    subprocess.run(args, cwd=folder, check=True, timeout=360)
    return target, frames


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("run", type=Path)
    cli.add_argument("--clip", nargs=2, action="append", metavar=("COURSE","TITLE"), required=True)
    cli.add_argument("--out", type=Path, required=True)
    cli.add_argument("--solo", action="store_true", help="Show only the Cadence run at full resolution")
    args = cli.parse_args()
    if args.out.exists() or args.out.suffix != ".mp4":
        cli.error("Choose a new mp4 file")
    if "scenario passed" not in (args.run/"summary.md").read_text():
        cli.error("Expected a completed recording")
    video = (args.run/"courses.mp4").resolve(strict=True)
    attempts = pairs(args.run)
    rate = subprocess.check_output(["ffprobe","-v","error","-select_streams","v:0","-show_entries",
                                    "stream=r_frame_rate","-of","csv=p=0",video],text=True,timeout=30).strip()
    if rate not in ("10/1", "20/1"):
        cli.error("Expected an original 10 or 20 fps lab recording")
    fps = int(rate.split("/")[0])
    seconds = float(subprocess.check_output(["ffprobe","-v","error","-show_entries","format=duration",
                                              "-of","csv=p=0",video],text=True,timeout=30))
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=args.out.parent) as temp:
        folder = Path(temp).resolve()
        names, total = [], 0
        for i,(course, title) in enumerate(args.clip,1):
            if not re.fullmatch(r"[\w /,.–+-]{1,48}",title) or course not in attempts:
                cli.error("Choose a recorded course and a short title")
            pair = attempts[course]
            if any(p.start+p.seconds>seconds+.05 for p in pair.values()):
                cli.error(f"Incomplete footage for {course}")
            print(timestamp(total, fps), course, pair["off"].ticks, pair["on"].ticks, flush=True)
            filename, frames = save_clip(video,folder,i,title,pair,args.solo,fps)
            names.append(f"file '{filename}'\n")
            total += frames
        (folder/"clips.txt").write_text("".join(names))
        subprocess.run(["ffmpeg","-hide_banner","-loglevel","error","-nostdin","-f","concat","-i","clips.txt",
                        "-c","copy","-movflags","+faststart","comparison.mp4"],cwd=folder,check=True,timeout=90)
        output = folder / "comparison.mp4"
        actual = int(subprocess.check_output(["ffprobe","-v","error","-show_entries","stream=nb_frames",
                                              "-of","csv=p=0",output],text=True,timeout=30))
        if actual != total:
            raise RuntimeError(f"Expected {total} frames, got {actual}")
        output.rename(args.out)
    print(args.out, f"{total/fps:.2f} seconds")


if __name__ == "__main__":
    main()
