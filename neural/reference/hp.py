"""Use HP's existing capped, localhost-only game runner, on this worktree only."""
from pathlib import Path
import hashlib
import importlib.util
import os
import re
import shutil
import subprocess
import sys
import zipfile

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
courses = '--scenario' in sys.argv and sys.argv[sys.argv.index('--scenario') + 1] == 'courses'

if courses:
    selection = os.getenv('SOPRANO_COURSES', 'all')
    practice = os.getenv('CADENCE_PRACTICE')
    fixed = os.getenv('CADENCE_SAME_TERRAIN', '0') == '1'
    write_server = pt.write_server_dir
    if fixed and practice:
        raise SystemExit('Use either the saved course region or the practice world')
    if practice:
        if selection != 'circuits' or not Path(practice).is_absolute() or not Path(practice).is_file():
            raise SystemExit('Use CADENCE_PRACTICE with the absolute practice zip and the circuits group')
    revisit = None
    lane = re.fullmatch(r'(validation|test|audit|reserve)([0-9]{1,7})', selection)
    if lane:
        # Keep the evaluation and real-game seed tied to one source of truth.
        # The client receives endpoints and effects only. It must plan its own route.
        split, number = 'cave_' + lane[1], str(int(lane[2]))
        line = subprocess.check_output([root / 'neural/run', 'locate', split, number],
                                       cwd=root, text=True, timeout=45).strip()
        case = re.fullmatch(rf'{split} {number} seed=(\d+) start=(-?\d+,-?\d+,-?\d+) '
                            r'goal=(-?\d+,-?\d+,-?\d+) low=(-?\d+) '
                            r'kit=(NORMAL|SPEED_II|SLOWNESS|JUMP_II|HUNGRY) sprint=(true|false)', line)
        if not case or '--seed' in sys.argv:
            raise SystemExit('Expected a single reproducible cave lane')
        print('Revisiting', line, flush=True)
        sys.argv.extend(['--seed', case[1]])
        revisit = ','.join([selection, *case.groups()[1:]])
        selection = 'revisit'
    elif not re.fullmatch('[a-z]+[0-9]*(,[a-z]+[0-9]*)*', selection) or 'revisit' in selection.split(','):
        raise SystemExit('Expected comma-separated course names')
    model = os.getenv('CADENCE_MODEL')
    choice = os.getenv('CADENCE_CHOICE', 'BUNDLED').upper()
    override = choice in ('DIRECT', 'CANDIDATE')
    if not override and choice not in ('BUNDLED', 'FULL', 'DISTILLED', 'BASELINE', 'MEDIUM', 'TAKEOFF', 'TAKEOFF_FULL'):
        raise SystemExit('Unknown CADENCE_CHOICE. Use a Cadence setting name, DIRECT or CANDIDATE')
    if choice != 'BUNDLED' and model:
        raise SystemExit('Use CADENCE_CHOICE or a development CADENCE_MODEL override')
    suffix = choice.title().replace('_', '-')
    installed = Path(pt.CLIENT_RUN) / 'baritone/cadence' / f'Cadence-1-{suffix}.bin'
    if choice != 'BUNDLED' and not installed.is_file():
        raise SystemExit(f'Install the model at {installed}')
    if model and (not Path(model).is_absolute() or not Path(model).is_file()):
        raise SystemExit('CADENCE_MODEL must point to a model file')
    artifact = os.getenv('CADENCE_JAR')
    if artifact and (model or not Path(artifact).is_absolute() or not Path(artifact).is_file()):
        raise SystemExit('CADENCE_JAR requires a built API jar and no model override')
    forecast = os.getenv('CADENCE_FORECAST', '0') == '1'
    if forecast and not artifact:
        raise SystemExit('CADENCE_FORECAST=1 requires a packaged CADENCE_JAR')
    if forecast:
        with zipfile.ZipFile(artifact) as jar:
            if any(f'baritone/pathing/{name}.class' not in jar.namelist() for name in
                   ('path/CadenceDriver', 'neural/MotionGuard', 'neural/MotionSim')):
                raise SystemExit('Use the unoptimized Fabric jar for probes of internal movement classes')
    for flag in ('CADENCE_FIRST', 'CADENCE_FAST', 'CADENCE_SPRINT_JUMPING', 'CADENCE_COMMANDS',
                 'CADENCE_SAME_TERRAIN', 'CADENCE_AIR_CLICK', 'CADENCE_SIDE'):
        if os.getenv(flag, '0') not in ('0', '1'):
            raise SystemExit(f'{flag} must be 0 or 1')
    if os.getenv('CADENCE_FAST') == '1' and os.getenv('CADENCE_SPRINT_JUMPING') == '1':
        raise SystemExit('Use Fast Mode or the sprint jumping control separately')
    record = os.getenv('CADENCE_RECORD', '0') == '1'
    chase = os.getenv('CADENCE_CHASE', '0') == '1'
    side = os.getenv('CADENCE_SIDE', '0') == '1'
    if side and not (artifact and record):
        raise SystemExit('CADENCE_SIDE=1 requires CADENCE_RECORD=1 and a packaged CADENCE_JAR')
    if side and chase:
        raise SystemExit('Use CADENCE_SIDE or CADENCE_CHASE separately')
    if chase and not record:
        raise SystemExit('CADENCE_CHASE=1 is only for video recording')
    if record and not all(shutil.which(t) for t in ('ffmpeg', 'ffprobe')):
        raise SystemExit('CADENCE_RECORD=1 needs ffmpeg and ffprobe')
    start_xvfb, send_cmd, shutdown = pt.start_xvfb, pt.send_cmd, pt.shutdown
    recorder = None


def fixed_server(folder, seed, port):
    """Only the pre-generated region enters the server. The client must find a route."""
    spec = importlib.util.spec_from_file_location("terrain_worlds", lab / "terrain_worlds.py")
    terrain = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(terrain)
    write_server(folder, seed, port)
    digest = terrain.stage_region(Path(folder), seed, selection)
    print(f"Copied Minecraft 26.4 region for {seed} sha256={digest}", flush=True)


def practice_server(folder, seed, port):
    """Open a new copy of the generated save in the disposable loopback lab."""
    write_server(folder, seed, port)
    world = Path(folder) / 'world'
    world.mkdir()
    with zipfile.ZipFile(practice) as archive:
        for entry in archive.infolist():
            path = Path(entry.filename)
            if (len(path.parts) < 2 or path.parts[0] != 'Cadence-1 Parkour' or '..' in path.parts
                    or path.parts[1] not in ('level.dat', 'data', 'datapacks', 'dimensions')):
                raise ValueError('Unexpected practice file')
            target = world.joinpath(*path.parts[1:])
            target.parent.mkdir(parents=True, exist_ok=True)
            with archive.open(entry) as source, target.open('xb') as dest:
                shutil.copyfileobj(source, dest)
    if not (world / 'level.dat').is_file():
        raise ValueError('No practice world')
    (Path(folder).parent / 'practice.sha256').write_text(hashlib.sha256(Path(practice).read_bytes()).hexdigest()+'\n')


def course_display(rdir):
    global run_dir, xvfb, display
    run_dir = Path(rdir)
    if selection == 'catches':
        shutil.copyfile(root / 'neural/clutch/Catch.bin', run_dir / 'Catch.bin')
    if set(selection.split(',')) & {'circuits', 'catwalk', 'skylift', 'glissade', 'encore'}:
        shutil.copyfile(lab / 'circuits.txt', run_dir / 'circuits.txt')
    if choice != 'BUNDLED':
        digest = hashlib.sha256()
        with installed.open('rb') as weights:
            while chunk := weights.read(1024 * 1024):
                digest.update(chunk)
        (run_dir / 'model.sha256').write_text(digest.hexdigest() + '  ' + installed.name + '\n')
    if artifact:
        target = run_dir / 'soprano-under-test.jar'
        shutil.copyfile(artifact, target)
        digest = hashlib.sha256(target.read_bytes()).hexdigest()
        (run_dir / 'jar.sha256').write_text(digest + '  ' + target.name + '\n')
    xvfb, display = start_xvfb(rdir)
    return xvfb, display


def course_command(cmd_path, cmd):
    global recorder
    # The first scenario command arrives after join. Never fall back to $DISPLAY.
    if record and recorder is None and cmd == 'difficulty peaceful':
        if xvfb.poll() is not None or not re.fullmatch(r':\d+', display):
            raise RuntimeError('No live harness Xvfb')
        # Capture the jumps and placements at one frame per game tick.
        rate = '20' if chase or side else '10'
        with (run_dir / 'ffmpeg.log').open('wb') as log:
            recorder = subprocess.Popen([
                'nice', '-n', '10', 'taskset', '-c', str(min(os.sched_getaffinity(0))),
                # The X11 input start time aligns the two attempts with the client clock.
                'ffmpeg', '-hide_banner', '-loglevel', 'info', '-nostats',
                '-f', 'x11grab', '-framerate', rate, '-video_size', '1280x720',
                '-draw_mouse', '0', '-i', display + '.0', '-an', '-filter_threads', '1',
                '-vf', 'crop=854:480:exact=1', '-r', rate, '-fps_mode', 'cfr', '-c:v', 'libx264',
                '-threads', '1', '-pix_fmt', 'yuv420p', '-preset', 'ultrafast',
                '-crf', '21', '-g', '20', '-movflags', 'frag_keyframe+empty_moov+default_base_moof',
                '-t', '700', str(run_dir / 'courses.mp4')
            ], stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=log,
                start_new_session=True)
    if practice and cmd == 'fill 307 279 300 317 279 312 minecraft:stone':
        # Only the isolated staging cell. Never rebuild a practice lane.
        cmd = 'setblock 312 279 306 minecraft:stone'
    send_cmd(cmd_path, cmd)


def course_shutdown(run, *args):
    try:
        if recorder is not None:
            if recorder.poll() is None:
                # X11 capture can stay inside a read when interrupted with a signal.
                # Ask ffmpeg to finish its muxer before the harness removes Xvfb.
                try:
                    recorder.communicate(input=b'q\n', timeout=8)
                except subprocess.TimeoutExpired:
                    recorder.kill()
                    recorder.communicate()
            probe = subprocess.run([
                'ffprobe', '-v', 'error', '-select_streams', 'v:0', '-show_entries',
                'stream=codec_name', '-of', 'csv=p=0', str(run_dir / 'courses.mp4')
            ], capture_output=True, text=True, timeout=10)
            if recorder.returncode or probe.returncode or probe.stdout.strip() != 'h264':
                run.problems.append('Course recording failed, see ffmpeg.log')
    finally:
        shutdown(run, *args)


def gradle(extra, heap):
    options = ['--offline', '--max-workers=2', '-I', str(lab / 'init.gradle')]
    if courses and artifact:
        options.append(f'-Pcadence.jar={run_dir / "soprano-under-test.jar"}')
        if forecast:
            options.append('-Pcadence.forecast=true')
        if side:
            options.append('-Pcadence.side=true')
    for item in extra:
        if item.startswith('-Ppt.jvmExtra='):
            if courses:
                port = next(arg.split('=', 1)[1] for arg in extra if arg.startswith('-Ppt.port='))
                world_seed = sys.argv[sys.argv.index('--seed') + 1] if '--seed' in sys.argv else 'default'
                item += (f' -Dsoprano.lab.courses={selection} -Dsoprano.lab.run={run_dir} -Dsoprano.lab.seed={world_seed}'
                         f' -Dsoprano.lab.port={port} -Dsoprano.cadence.trace=true'
                         f' -Dsoprano.lab.choice={choice} -Dsoprano.cadence.profile=true')
                # The separate physics recorder already emits this line from send().
                if not forecast and os.getenv('CADENCE_LINE', '1') != '0':
                    item += ' -Dsoprano.cadence.recordLine=true'
                if os.getenv('CADENCE_FIRST') == '1':
                    item += ' -Dsoprano.lab.cadenceFirst=true'
                if os.getenv('CADENCE_FAST') == '1':
                    item += ' -Dsoprano.lab.fast=true'
                if os.getenv('CADENCE_SPRINT_JUMPING') == '1':
                    item += ' -Dsoprano.lab.sprintJumping=true'
                if os.getenv('CADENCE_AUTOCLUTCH') == '1':
                    item += ' -Dsoprano.lab.autoClutch=true'
                if os.getenv('CADENCE_AIR_CLICK') == '1':
                    item += ' -Dsoprano.lab.airClick=true'
                if os.getenv('CADENCE_COMMANDS') == '1':
                    item += ' -Dsoprano.lab.checkCommands=true'
                if practice:
                    item += ' -Dsoprano.lab.practice=true'
                if revisit:
                    item += ' -Dsoprano.lab.revisit=' + revisit
                if chase:
                    item += ' -Dsoprano.lab.chase=true'
                if side:
                    item += ' -Dsoprano.lab.side=true'
                if model or override:
                    # Snapshot the tested weights. pt.jvmExtra also splits paths on spaces.
                    # Research actors live outside the production model menu.
                    weights = run_dir / 'cadence.bin'
                    shutil.copyfile(installed if override else model, weights)
                    item += ' -Dsoprano.cadence.model=' + str(weights)
            else:
                item += ' -Dsoprano.lab.reference=' + str(out / 'client.tsv')
                approach = os.getenv('CADENCE_APPROACHES')
                if approach in ('1', 'setup'):
                    files = ("setup.tsv",) if approach == 'setup' else ("approaches.tsv", "tunnels.tsv", "covered.tsv")
                    for capture in files:
                        if (out / capture).exists():
                            raise FileExistsError(f"Archive the previous {capture} before another check")
                    item += ' -Dsoprano.lab.approaches=true'
                    if approach == 'setup':
                        item += ' -Dsoprano.lab.setup=true'
                    if 'CADENCE_APPROACH_SEED' in os.environ:
                        seed = os.environ['CADENCE_APPROACH_SEED']
                        if not re.fullmatch('[1-9][0-9]{0,17}', seed):
                            raise ValueError('Use a positive seed of at most 18 digits')
                        item += ' -Dsoprano.lab.approachSeed=' + seed
        options.append(item)
    return original_gradle(options, heap)


def verify_head(commit):
    sha = subprocess.check_output(['git', '-C', root, 'rev-parse', 'HEAD'], text=True).strip()
    if commit != sha or pt.mc_version() != '26.4':
        raise RuntimeError("Wrong worktree or Minecraft version")
    return sha


pt.gradle_cmd = gradle
pt.prep_worktree = verify_head  # Never checkout or alter an existing branch.
if courses:
    if practice:
        pt.write_server_dir = practice_server
    elif fixed:
        pt.write_server_dir = fixed_server
    pt.start_xvfb = course_display
    pt.send_cmd = course_command
    pt.shutdown = course_shutdown
pt.main()
