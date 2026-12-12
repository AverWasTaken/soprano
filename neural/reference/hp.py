"""Use HP's existing capped, localhost-only game runner, on this worktree only."""
from pathlib import Path
import importlib.util
import os
import subprocess
import sys

lab = Path(__file__).resolve().parent
root = lab.parents[1]
out = root / 'neural/build/game'
out.mkdir(parents=True, exist_ok=True)
spec = importlib.util.spec_from_file_location("pt", Path.home() / "pt/harness.py")
pt = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pt)
pt.WT = str(root)
pt.RUNS = str(out / "runs")
pt.STOP_FILE = str(out / "stop")
pt.CLIENT_RUN = str(root / "fabric/run/client")
pt.SCEN_STATE = pt.CLIENT_RUN + "/baritone/pt-scenario-state.json"
pt.CLIENT_LOG = pt.CLIENT_RUN + "/logs/latest.log"
pt.SHOT_REQ = pt.CLIENT_RUN + "/pt-shot.txt"
pt.SHOT_SRC = pt.CLIENT_RUN + "/screenshots"
pt.HERE = str(lab)
pt.__file__ = str(lab / 'hp.py')
original_gradle = pt.gradle_cmd


def gradle(extra, heap):
    options = ['--offline', '--max-workers=2', '-I', str(lab / 'init.gradle')]
    for item in extra:
        if item.startswith('-Ppt.jvmExtra='):
            item += ' -Dsoprano.lab.reference=' + str(out / 'client.tsv')
        options.append(item)
    return original_gradle(options, heap)


def verify_head(commit):
    sha = subprocess.check_output(['git', '-C', root, 'rev-parse', 'HEAD'], text=True).strip()
    if commit != sha or pt.mc_version() != '26.4':
        raise RuntimeError("Wrong worktree or Minecraft version")
    return sha


pt.gradle_cmd = gradle
pt.prep_worktree = verify_head  # Never checkout or alter an existing branch.
pt.main()
