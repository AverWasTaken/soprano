"""Offline regression checks for turning game tick logs into paired replays."""

import base64
import csv
import gzip
from contextlib import redirect_stdout
import io
import json
from pathlib import Path
import shutil
from tempfile import TemporaryDirectory
import unittest

from neural.recording import changing_blocks, combined, replays, title, trial
from neural.reference.courses import change_report, measure_latency, takeoff
from neural.reference.tick_metrics import landings
from neural.view import bundle


class ChangeTest(unittest.TestCase):
    def test_ceiling_takeoff(self):
        before = dict(ground="true", y=280)
        jump = dict(ground="false", y=280.2, vy=-.078, keys="W Jump", jump="false")
        self.assertTrue(takeoff(before, jump))
        self.assertFalse(takeoff(before, jump | {"y":279.92}))
        self.assertFalse(takeoff(before, jump | {"keys":"W"}))
        self.assertFalse(takeoff(jump, jump | {"y":280.4}))

    def samples(self, course):
        return [dict(course=course, result="success", change_requested=2, change_applied=4, resumed=15,
                     z=306.5+(0 if tick==0 else 9 if tick<=3 else 12), vx=0, vz=0,
                     ground="false" if tick==2 else "true", sprint="true" if tick<4 else "false")
                for tick in range(20)]

    def test_airborne_request_and_held_pause(self):
        rows = self.samples("pausegap")
        self.assertEqual(change_report(rows)["applied_distance"], 12)
        rows[2]["ground"] = "true"
        with self.assertRaisesRegex(ValueError, "over the gap"):
            change_report(rows)
        rows = self.samples("pausegap")
        rows[12]["vz"] = .08
        with self.assertRaisesRegex(ValueError, "Still moving"):
            change_report(rows)

    def test_late_or_missing_update(self):
        rows = self.samples("sinkhole")
        rows[4]["z"] = 325
        with self.assertRaisesRegex(ValueError, "too late"):
            change_report(rows)
        rows[-1]["change_applied"] = 0
        with self.assertRaisesRegex(ValueError, "Unobserved"):
            change_report(rows)

    def test_sprint_permission(self):
        rows = self.samples("sprintlock")
        self.assertEqual(change_report(rows)["request_tick"], 2)
        rows[11]["sprint"] = "true"
        with self.assertRaisesRegex(ValueError, "without permission"):
            change_report(rows)


class RecordingTest(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.run_dir = Path(folder.name)
        scenes = self.run_dir / "scenes"
        scenes.mkdir()
        common = "P 0 1 0\nP 0 1 1\nB 0 0 0 1 1 1 STONE\n"
        (scenes / "flat-off.txt").write_text(common + "B 2 0 0 3 1 1 ICE\n")
        (scenes / "flat-on.txt").write_text(common)
        (self.run_dir / "gradle.log").write_text(
            "[STDOUT] CADENCE tick=1 action=BOUND index=0 yaw=-122.57 jump=true playerTick=53\n")
        self.samples = self.run_dir / "course-ticks.tsv"
        with self.samples.open("w", newline="") as stream:
            writer = csv.writer(stream, delimiter="\t")
            writer.writerow("course mode tick player_tick x y z vx vy vz yaw pitch height ground sprint keys result".split())
            for mode, start in [("off", 20), ("on", 53)]:
                for i in range(2):
                    jump = mode == "on" and i == 1
                    writer.writerow(["flat", mode, i, start+i, 0, 1+i*0.42 if jump else 1, i, 0, 0, 0,
                                     0, 0, 1.8, str(not jump).lower(), "true", "W Jump" if jump else "W",
                                     "success" if i else ""])

    def test_key_tick_alignment_and_paired_geometry(self):
        [(name, data)] = list(replays(self.run_dir, []))
        self.assertEqual(name, "flat")
        self.assertEqual(len(data["boxes"]), 2)
        self.assertEqual(data["ticks"][0]["controller"], "Soprano")
        self.assertEqual(data["ticks"][1]["controller"], "Cadence · BOUND")
        self.assertEqual(data["ticks"][1]["steeringYaw"], -122.57)
        self.assertEqual(data["ticks"][1]["yaw"], 0)
        self.assertNotIn("steeringYaw", data["comparison"]["ticks"][1])
        self.assertFalse(data["ticks"][1]["ground"])
        self.assertEqual(data["comparison"]["ticks"][1]["action"], "W")
        self.assertEqual(data["comparison"]["ticks"][1]["controller"], "Soprano")
        self.assertEqual(data["route"], data["comparison"]["route"])

    def test_downhill_playback_separates_running_from_jumping(self):
        with self.samples.open() as stream:
            seed = next(csv.DictReader(stream, delimiter="\t"))
        rows = [dict(seed, tick=i, y=y, keys="W Jump" if i in (1, 5) else "W",
                     sprint="true" if i != 4 else "false", ground=str(i in (0, 3, 4, 6)).lower(),
                     result="success" if i == 6 else "")
                for i, y in enumerate((2, 2.42, 1.8, 1, 1, .92, 0))]
        ticks, _, _ = trial(iter(rows), {}, {}, {})
        self.assertEqual(ticks[1]["descent"], dict(end=3, jump=True, sprintJump=True, held=True))
        self.assertEqual(ticks[5]["descent"], dict(end=6, jump=False, sprintJump=False, held=False))

    def test_replay_marks_climb_contacts_and_live_path_distance(self):
        with self.samples.open() as stream:
            seed = next(csv.DictReader(stream, delimiter="\t"))
        rows = []
        for tick, y in enumerate((1, 1.42, 1.78, 2.1, 2, 2.42, 3.01, 3, 3.42)):
            ground = tick in (0, 4, 7)
            rows.append(dict(seed, tick=tick, y=y, keys="W" if ground else "W Jump",
                             ground=str(ground).lower(), horizontal=str(tick in (0, 1, 2, 3, 6)).lower(),
                             minor=str(tick == 2).lower(), result="timeout" if tick == 8 else "",
                             deviation="" if not tick else str((tick-1)*1.24678)))
        rows[2]["player_tick"] = 211
        ticks, _, _ = trial(iter(rows), {211: "FLIGHT"}, {}, {})
        self.assertEqual([i for i, t in enumerate(ticks) if t.get("controlled")], [2])
        self.assertTrue(ticks[0]["contactsRecorded"])
        self.assertNotIn("deviation", ticks[0])
        self.assertEqual(ticks[1]["deviation"], 0)
        self.assertEqual(ticks[2]["deviation"], 1.2468)
        self.assertEqual(ticks[1]["climb"], {"end": 4, "rise": 1, "contacts": 2})
        self.assertEqual(ticks[5]["climb"], {"end": 7, "rise": 1, "contacts": 0})
        self.assertNotIn("climb", ticks[8])
        self.assertEqual([t["contact"] for t in ticks if "contact" in t], ["wall", "minor", "wall", "wall"])
        summary = landings(rows)
        self.assertEqual(sum(t.get("climb", {}).get("contacts", 0) for t in ticks), summary["climb_contacts"])
        self.assertEqual(summary["clean_ascents"], 1)
        self.assertEqual(summary["unfinished_jumps"], 1)
        for row in rows:
            del row["horizontal"]
        old, _, _ = trial(rows, {}, {}, {})
        self.assertNotIn("contactsRecorded", old[0])
        self.assertIsNone(old[1]["climb"]["contacts"])

    def test_intent_uses_only_the_remaining_in_game_forecast(self):
        with (self.run_dir / "gradle.log").open("a") as log:
            log.write("[STDOUT] CADENCE_PROJECTION 53 0 1 0 0 1.42 1 0.125 1.92 2 -0.75 1.42 3\n")
        [(_, data)] = list(replays(self.run_dir, []))
        self.assertNotIn("preview", data["ticks"][0])
        self.assertEqual(data["ticks"][1]["preview"], [32, 128, 256, -192, 0, 512])
        self.assertFalse(any("preview" in t for t in data["comparison"]["ticks"]))
        with (self.run_dir / "gradle.log").open("a") as log:
            log.write("CADENCE_PROJECTION 54 1 2 3 4 5\n")
        with self.assertRaisesRegex(ValueError, "projection"):
            list(replays(self.run_dir, []))

    def test_waiting_and_coasting_are_not_reported_as_stock_handoffs(self):
        with self.samples.open() as source:
            rows = list(csv.DictReader(source, delimiter="\t"))[:2]
        rows[0]["keys"] = ""
        rows[1].update(keys="", vz="0.18")
        frames, *_ = trial(rows, {54: "BOUND"}, {}, {})
        self.assertEqual([t["controller"] for t in frames], ["Idle", "Coasting"])

    def test_first_ice_correction_is_marked(self):
        with self.samples.open() as source:
            template = next(csv.DictReader(source, delimiter="\t"))
        rows = [dict(template, course="turnlow", tick=i, player_tick=100+i,
                     result="success" if i==5 else "") for i in range(6)]
        actions = {101:"LINE", 102:"goal-align", 103:"goal-align", 104:"goal-coast"}
        frames, *_ = trial(rows, actions, {}, {})
        self.assertEqual([(i,t["event"]) for i,t in enumerate(frames) if "event" in t],
                         [(2,"Steering on ice")])
        self.assertEqual(frames[3]["controller"], "Cadence · goal-align")

    def test_live_changes_follow_the_watched_player(self):
        with self.samples.open() as source:
            template = next(csv.DictReader(source, delimiter="\t"))
        rows = [dict(template, course="pausegap", tick=i, player_tick=i,
                     change_requested=1 if i else 0, change_applied=3 if i>=3 else 0,
                     resumed=5 if i>=5 else 0, result="success" if i==6 else "") for i in range(7)]
        frames, *_ = trial(rows, {}, {}, {})
        self.assertEqual([(i,t["event"]) for i,t in enumerate(frames) if "event" in t],
                         [(1,"Pause requested"), (3,"Landed and paused"), (5,"Movement resumed")])
        self.assertEqual([i for i,t in enumerate(frames) if t.get("applied")], [3])
        self.assertEqual(title("pausegap"), "Pause over gap")
        floor = []
        changing_blocks("sinkhole", floor, frames)
        self.assertEqual(len(floor), 12)
        self.assertTrue(all(b[1] == 0 and b[-1] == "before" for b in floor))
        wall = [[x,y,z,x+1,y+1,z+1,"STONE"] for x in range(-1,2)
                for y in range(1,5) for z in range(16,19)]
        changing_blocks("barrier", wall, frames)
        self.assertEqual(sum(b[-1]=="after" for b in wall), 36)
        with self.assertRaisesRegex(ValueError, "geometry"):
            changing_blocks("barrier", [], frames)

    def test_partial_path_preserves_the_requested_goal(self):
        lines = self.samples.read_text().splitlines()
        lines[0] += "\tgoal_x\tgoal_y\tgoal_z"
        self.samples.write_text(lines[0]+"\n"+"".join(line+"\t0\t7\t4\n" for line in lines[1:]))
        [(_, data)] = list(replays(self.run_dir, []))
        self.assertEqual(data["goal"], [0,7,4])
        self.assertEqual(data["route"][-1], [0,1,1])
        self.assertNotIn("target", data["ticks"][0])
        (self.run_dir / "scenes/flat-on.txt").unlink()
        [(_, lost)] = list(replays(self.run_dir, []))
        self.assertEqual(lost["route"], [])
        self.assertEqual(lost["goal"], data["goal"])
        self.samples.write_text(self.samples.read_text().replace("\t7\t4\n","\t6\t4\n",2))
        with self.assertRaisesRegex(ValueError, "Different requested goals"):
            list(replays(self.run_dir, []))

    def test_numbered_cave_replay(self):
        self.samples.write_text(self.samples.read_text().replace("flat", "audit7023"))
        for path in (self.run_dir / "scenes").glob("flat-*.txt"):
            path.rename(path.with_name(path.name.replace("flat", "audit7023")))
        [(name, _)] = list(replays(self.run_dir, []))
        self.assertEqual(name, "audit7023")
        self.samples.write_text(self.samples.read_text().replace("audit7023", "../audit7023"))
        with self.assertRaisesRegex(ValueError, "Invalid course"):
            list(replays(self.run_dir, []))

    def test_decision_times_follow_the_inputs_and_include_vetoes(self):
        with (self.run_dir / "gradle.log").open("a") as log:
            log.write("CADENCE profile actorNs=1000000 controlNs=2300000 playerTick=53\n"
                      "CADENCE profile actorNs=500000 controlNs=700000 playerTick=53\n"
                      "CADENCE profile actorNs=2000000 controlNs=3200000 playerTick=52\n")
        [(_, data)] = list(replays(self.run_dir, []))
        self.assertEqual([t["actorMs"] for t in data["ticks"]], [2.0, 1.5])
        self.assertEqual([t["controlMs"] for t in data["ticks"]], [3.2, 3.0])
        self.assertEqual(data["ticks"][0]["controller"], "Soprano")
        self.assertFalse(any("actorMs" in t for t in data["comparison"]["ticks"]))

    def test_incomplete_or_duplicate_attempts_rejected(self):
        lines = self.samples.read_text().splitlines(keepends=True)
        for records in [lines[:-2], lines[:-1], lines + lines[1:3]]:
            self.samples.write_text("".join(records))
            with self.assertRaises(ValueError):
                list(replays(self.run_dir, []))

    def test_veto_requires_a_profile_and_matching_previous_position(self):
        log = self.run_dir / "gradle.log"
        for action, x, flagged in (("LINE",0,True), ("goal-brake",0,False), ("BOUND",.04,False)):
            log.write_text(f"CADENCE veto t=1 action={action} index=0 xyz={x},1.000,0.000 speed=0.1\n"
                           "CADENCE RESUME reason=veto ticks=1\n"
                           "CADENCE profile actorNs=111 controlNs=222 playerTick=53\n")
            [(_, data)] = list(replays(self.run_dir, []))
            tick = data["ticks"][1]
            self.assertEqual(tick.get("guard") == "REJECT",flagged)
            if flagged:
                self.assertEqual(tick["controller"],"Vetoed LINE · Soprano")
            self.assertNotIn("guard", data["comparison"]["ticks"][1])

    def test_compare_actual_model_choices(self):
        marker = "SOPRANO_COURSE_BEGIN course=flat mode=on tick=0 playerTick=53 model=FULL fastMode=false"
        log = self.run_dir / "gradle.log"
        log.write_text(marker + "\n" + log.read_text())
        with TemporaryDirectory() as temp:
            second = Path(temp) / "distilled"
            shutil.copytree(self.run_dir, second)
            with self.assertRaisesRegex(ValueError, "Duplicate"):
                list(combined([self.run_dir, second], []))
            [(_, race)] = list(combined([self.run_dir], [], previous=[second]))
            self.assertEqual(race["alternatives"][0]["policy"], "Earlier Cadence")
            self.assertEqual(race["paired"]["Earlier Cadence"]["policy"], "Stock Soprano")
            with self.assertRaisesRegex(ValueError, "itself"):
                list(combined([self.run_dir], [], previous=[self.run_dir]))
            (second / "gradle.log").write_text(marker.replace("FULL", "DISTILLED"))
            with (second / "scenes/flat-on.txt").open("a") as scene:
                scene.write("B 3 0 0 4 1 1 OAK_LOG\n")
            [(name, result)] = list(combined([self.run_dir, second], []))
            self.assertEqual(name, "flat")
            self.assertEqual(result["policy"], "Cadence-1 Full")
            self.assertEqual(result["comparison"]["policy"], "Stock Soprano")
            self.assertEqual(result["alternatives"][0]["policy"], "Cadence-1 Distilled")
            self.assertEqual(result["paired"]["Cadence-1 Distilled"]["policy"], "Stock Soprano")
            self.assertIsNot(result["paired"]["Cadence-1 Distilled"]["ticks"], result["comparison"]["ticks"])
            self.assertEqual(len(result["boxes"]), 2)
            self.assertEqual(len(result["scenes"]["Cadence-1 Distilled"]), 3)
            self.assertNotIn("OAK_LOG", {b[-1] for b in result["boxes"]})
            self.assertNotIn("Cadence-1 Full", result["scenes"])
            (second / "gradle.log").write_text(marker.replace("FULL", "DISTILLED").replace("false", "true"))
            with self.assertRaisesRegex(ValueError, "Fast Mode"):
                list(combined([self.run_dir, second], []))
            fast = Path(temp) / "direct"
            shutil.copytree(second, fast)
            (fast / "gradle.log").write_text(marker.replace("FULL", "DIRECT").replace("false", "true"))
            gallery = dict(combined([self.run_dir, second, fast], [], both_presets=True))
            self.assertEqual(list(gallery), ["flat", "fast-flat"])
            self.assertEqual(gallery["fast-flat"]["profile"], "Fast Mode")
            self.assertEqual(gallery["fast-flat"]["comparison"]["policy"], "Soprano Fast")
            self.assertEqual(gallery["fast-flat"]["alternatives"][0]["policy"], "Direct control")
            self.assertEqual(gallery["fast-flat"]["paired"]["Direct control"]["policy"], "Soprano Fast")
            self.assertFalse(gallery["flat"]["alternatives"])
            (second / "summary.md").write_text("- seed: `264`")
            (fast / "summary.md").write_text("- seed: `13`")
            with self.assertRaisesRegex(ValueError, "world seeds"):
                list(combined([second, fast], [], both_presets=True))

    def test_sprint_jumping_keeps_its_own_replay(self):
        log = self.run_dir / "gradle.log"
        marker = "SOPRANO_COURSE_BEGIN course=flat mode=on tick=0 playerTick=53 model=DISTILLED fastMode=false"
        log.write_text(marker + "\n" + log.read_text())
        with TemporaryDirectory() as temp:
            second = Path(temp) / "jumps"
            shutil.copytree(self.run_dir, second)
            (second / "gradle.log").write_text(log.read_text().replace(
                "fastMode=false","fastMode=false sprintJumping=true sprintPreset=true allowSprint=true"))
            races = dict(combined([self.run_dir, second], [], both_presets=True))
            self.assertEqual(races["sprint-flat"]["profile"], "Sprint jumping")
            self.assertEqual(races["sprint-flat"]["comparison"]["policy"], "Soprano + sprint jumps")
            self.assertEqual(races["flat"]["comparison"]["policy"], "Stock Soprano")

    def test_real_tick_latency(self):
        log = self.run_dir / "gradle.log"
        marker = "SOPRANO_COURSE_BEGIN course=flat mode=on tick=0 playerTick=53 model=FULL fastMode=false"
        sample = "CADENCE profile actorNs=1550000 controlNs=2100000 playerTick=53"
        log.write_text(f"{marker}\n{sample}\nSOPRANO_COURSE_END course=flat mode=on\n{sample}\n")
        output = io.StringIO()
        with redirect_stdout(output):
            measure_latency(self.run_dir)
        self.assertIn("p95 1.550", output.getvalue())
        with (self.run_dir / "latency.tsv").open() as stream:
            [row] = list(csv.DictReader(stream, delimiter="\t"))
        self.assertEqual(row["model"], "FULL")
        self.assertEqual(row["control_ns"], "2100000")
        log.write_text(f"{marker.replace('mode=on', 'mode=off')}\n{sample}\n")
        with self.assertRaises(ValueError):
            measure_latency(self.run_dir)
        log.write_text(f"{marker.replace('mode=on', 'mode=off')} plannerPair=true\n{sample}\n")
        with redirect_stdout(io.StringIO()):
            measure_latency(self.run_dir)
        with (self.run_dir / "latency.tsv").open() as stream:
            [row] = list(csv.DictReader(stream, delimiter="\t"))
        self.assertEqual(row["mode"], "off")

    def test_portable_file_contains_both_runs_and_metrics(self):
        _, data = next(replays(self.run_dir, ["flat"]))
        path = self.run_dir / "flat.json"
        data["course"] = "flat</script><script>bad()"
        path.write_text(json.dumps(data))
        metrics = self.run_dir / "progress.jsonl"
        metrics.write_text('{"step": 120, "loss": 0.08}\n')
        output = self.run_dir / "viewer.html"
        bundle([path], metrics, output)
        html = output.read_text()
        self.assertNotIn(data["course"], html)
        packed = json.loads(html.split('id="bundle">')[1].split('</script>')[0])
        self.assertEqual(packed[0]["data"], data)
        self.assertEqual(packed[1]["data"], [{"step": 120, "loss": 0.08}])
        with self.assertRaises(ValueError):
            bundle([path], metrics, path)

    def test_named_training_runs(self):
        files = [(name, self.run_dir / name) for name in ("Full", "Distilled")]
        for i, (_, path) in enumerate(files):
            path.write_text(json.dumps(dict(step=i+1, success=0.97))+"\n")
        output = self.run_dir / "training.html"
        bundle([], files, output)
        saved = json.loads(output.read_text().split('id="bundle">')[1].split('</script>')[0])
        self.assertEqual([(r["name"], r["data"][0]["step"]) for r in saved],
                         [("Full", 1), ("Distilled", 2)])
        with self.assertRaises(ValueError):
            bundle([], files, files[-1][1])

    def test_lazy_races_retain_scores_and_round_trip_the_original(self):
        _, data = next(replays(self.run_dir, ["flat"]))
        data["alternatives"] = [dict(data["comparison"], policy="Medium")]
        data["paired"] = {"Medium": data["comparison"]}
        data["ticks"].extend([data["ticks"][-1]] * 100)
        path, output = self.run_dir / "flat.json", self.run_dir / "viewer.html"
        path.write_text(json.dumps(data))
        bundle([path], [], output, lazy=True)
        [item] = json.loads(output.read_text().split('id="bundle">')[1].split('</script>')[0])
        index = item["data"]
        self.assertEqual(index["duration"], 101)
        self.assertEqual(index["comparison"]["duration"], 1)
        self.assertEqual(index["paired"]["Medium"]["duration"], 1)
        self.assertEqual(index["alternatives"][0]["policy"], "Medium")
        self.assertNotIn("ticks", index)
        self.assertNotIn("boxes", index)
        self.assertLess(len(item["compressed"]), path.stat().st_size // 2)
        self.assertEqual(json.loads(gzip.decompress(base64.b64decode(item["compressed"]))), data)


if __name__ == "__main__":
    unittest.main()
