"""Summarize an HP courses run from the real player's samples and the Cadence trace."""
from collections import Counter
import csv
from itertools import groupby
import math
from pathlib import Path
import re
import sys

CHANGES = {'barrier', 'sinkhole', 'surge', 'slowzone', 'sprintlock', 'pausegap', 'cancelgap'}
DROPS = {'drop1', 'drop2', 'drop3', 'dropchain'}
VINES = {'vinegraze', 'vinebrush'}
OPEN_BENDS = {'purplelow', 'purplehigh', 'purplerise'}
TIGHT = {'tightl', 'tightvine', 'tighthead', 'tightfoot', 'tightstep', 'tightdiag', 'tightpillars'} | OPEN_BENDS
TURNS = {'cliffturn', 'snowturn', 'snowbend', 'snowlip'} | VINES
CONTACTS = {'graze', 'wallrub', 'wallslide', 'bankrun', 'ledgerun', 'bankturn', 'edgeturn'}
CARRY = {'gapcarry', 'gapup', 'brusharc', 'brushback'}
BUCKET_LANDINGS = {'bucketdrop', 'bucketdrift'}
CRUISE = CONTACTS | DROPS | VINES | CARRY | {'splice', 'riseflow', 'flowskip', 'flowhop'}
VAULTS = {'vault5', 'vault6', 'vault7', 'vaultbend'}
FREERUN = VAULTS | {'short8', 'short9', 'shortrock', 'rock9', 'shortbend', 'stonehop', 'capstone', 'rockskip'}
SHELVES = {'stump', 'stump4', 'shelfrun', 'terrace', 'hillside'}
STAIRS = FREERUN | SHELVES | {'stack3', 'stairrun', 'stairmirror', 'stairbend', 'stairrest'}
STACKS = STAIRS | {'stairshort', 'stack4', 'stackturn', 'choice4', 'scarce4'}
LINKS = {'linkrun', 'linkrock', 'linkhill', 'linkwater'}
STREAMS = {'flowstep', 'flowhop', 'flowskip', 'streamrise', 'streamy', 'streamlip', 'wildvault'}
INTERACTIONS = STACKS | LINKS | {'stepplace', 'stepshort', 'bucket3', 'bucket4', 'stepbucket', 'mirrorchain', 'bucketstop', 'bucketlip'}


def takeoff(before, after):
    # Also correct historical traces that used the *end* velocity, which
    # is negative after a low ceiling clips an otherwise successful jump.
    if 'keys' not in after:
        return after['jump'] == 'true'
    return (before['ground'] == 'true' and after['ground'] == 'false'
            and 'Jump' in after['keys'].split() and float(after['y']) > float(before['y']))


def trapped_on_turn(points, movement, arrival):
    # SPRINT/CENTER oscillations move several centimetres on every tick.
    # Watch a whole half-second of motion between departure and arrival.
    if not movement or not arrival:
        return False
    return any(all(math.dist(points[i], p) < .25 for p in points[i+1:i+11])
               for i in range(movement, arrival-10))


def traces(lines):
    counts = {}
    current = None
    for line in lines:
        begin = re.search(r'SOPRANO_COURSE_BEGIN course=(\w+) mode=(off|on)\b', line)
        if begin:
            current = counts[begin.groups()] = Counter()
        elif 'SOPRANO_COURSE_END ' in line:
            current = None
        elif current is not None:
            match = re.search(r'\bCADENCE (start|tick=\d+|RESUME|YIELD|REBASE|ARRIVED)\b', line)
            if match:
                current[match[1].split('=')[0]] += 1
    return counts


def measure_latency(run):
    """Preserve individual on-client timings so percentiles can be pooled across courses."""
    current, timings = None, []
    with (run / 'gradle.log').open(errors='replace') as log:
        for line in log:
            begin = re.search(r'SOPRANO_COURSE_BEGIN course=(\w+) mode=(off|on) .*?model=(\w+) fastMode=(\w+)', line)
            if begin:
                current = begin.groups()
            elif 'SOPRANO_COURSE_END ' in line:
                current = None
            elif current and 'CADENCE profile ' in line:
                m = re.search(r'actorNs=(\d+) controlNs=(\d+) playerTick=(\d+)', line)
                if not m or (current[1] != 'on' and current[0] not in INTERACTIONS | STREAMS):
                    raise ValueError(f'Invalid decision timing for {current[0]} {current[1]}')
                timings.append((*current, int(m[3]), int(m[1]), int(m[2])))
    if not timings:
        return
    with (run / 'latency.tsv').open('w', newline='') as stream:
        out = csv.writer(stream, delimiter='\t', lineterminator='\n')
        out.writerow(('course','mode','model','fast_mode','player_tick','actor_ns','control_ns'))
        out.writerows(timings)
    for name, column in [('Actor', -2), ('Controller', -1)]:
        times = sorted(t[column]/1e6 for t in timings if name != 'Actor' or t[column] > 0)
        n = len(times)
        if not n:
            continue
        stats = '  '.join(f'p{p} {times[math.ceil(p*n/100)-1]:.3f}' for p in (50, 95, 99))
        print(f'{name}  {n} samples  {stats} ms  over 50 ms {sum(t>50 for t in times)}')


def change_report(rows):
    first, last = rows[0], rows[-1]
    course = first['course']
    requested, applied, resumed = (int(last.get(k, 0)) for k in ('change_requested', 'change_applied', 'resumed'))
    def distance(index):
        return round(float(rows[index]['z']) - float(first['z']), 3) if index else None

    if course in CHANGES and last['result'] == 'success':
        if not 0 < requested < applied < len(rows):
            raise ValueError(f"Unobserved change on {course}")
        if course in ('pausegap', 'cancelgap'):
            if rows[requested]['ground'] != 'false' or not 8.5 <= distance(requested) < 10.5:
                raise ValueError(f"{course} command must be sent over the gap")
            stop = resumed if course == 'pausegap' else len(rows)-1
            if course == 'pausegap' and stop-applied < 11:
                raise ValueError('Pause did not hold for 12 ticks')
            if not applied <= stop < len(rows) or not 10.5 <= distance(applied) <= 16.5:
                raise ValueError(f"Unverified landing on {course}")
            for row in rows[applied:stop+1]:
                if row['ground'] != 'true' or math.hypot(float(row['vx']), float(row['vz'])) >= .01:
                    raise ValueError(f"Still moving after {course} took effect")
        elif course == 'sprintlock':
            if (rows[requested]['ground'], rows[requested]['sprint']) != ('false', 'true'):
                raise ValueError('Sprint must be disabled in the middle of a sprint jump')
            if any(row['sprint'] == 'true' for row in rows[applied:]):
                raise ValueError('Resumed sprinting without permission')
        elif distance(applied) >= 14:
            raise ValueError(f"Change happened too late on {course}")
    return dict(request_tick=requested or None, applied_tick=applied or None, resumed_tick=resumed or None,
                request_distance=distance(requested), applied_distance=distance(applied))


def interaction_report(rows):
    """The switch in these pairs controls interactions. Both players run Cadence."""
    first = rows[0]
    if first['course'] not in INTERACTIONS:
        return {}
    enabled = 'true' if first['mode'] == 'on' else 'false'
    if any(r['policy_enabled'] != 'true' or r['interactions'] != enabled for r in rows):
        raise ValueError(f"Wrong Cadence settings for {first['course']} {first['mode']}")

    def observed(predicate):
        return next((i for i, r in enumerate(rows) if predicate(r)), None)

    step = observed(lambda r: r['step_block'])
    jumps = [i for i, (a, b) in enumerate(zip(rows, rows[1:]), 1) if takeoff(a, b)]
    airborne = rows[step]['ground'] == 'false' if step is not None else None
    launch = None
    if airborne:
        # Only report a jump from this flight, not an earlier runway jump.
        start = step
        while start > 0 and rows[start-1]['ground'] == 'false':
            start -= 1
        if start in jumps:
            launch = start
    pour = observed(lambda r: r['water_source'])
    empty = observed(lambda r: r['empty_buckets'] == '1' and r['full_buckets'] == '0')
    pickup = None
    if pour is not None and empty is not None:
        pickup = observed(lambda r: int(r['tick']) > max(pour, empty) and not r['water_source']
                          and r['full_buckets'] == '1' and r['empty_buckets'] == '0')
    stack = {}
    if first['course'] in LINKS:
        dry = [r for r in rows if r['link_dry'] == 'true']
        def timeline(key):
            return ';'.join(f"{r[key]}@{r['tick']}" for r in rows if r[key])
        stack.update(link_places=timeline('link_place'), link_landings=timeline('link_land'),
                     link_crossings=timeline('link_cross'), link_fault=rows[-1]['link_fault'],
                     link_min_forward=min((float(r['link_forward']) for r in dry), default=None),
                     link_sprint_gaps=sum(r['sprint'] != 'true' for r in dry),
                     link_contacts=sum(r['horizontal'] == 'true' for r in dry),
                     source_air=rows[-1]['source_air'] if first['course'] == 'linkwater' else None)
    if first['course'] in STACKS:
        places = [i for i, r in enumerate(rows) if r['stack_place']]
        stairs = first['course'] in STAIRS and 'stair_start' in first
        levels = (1 if first['course'] in VAULTS else 2) if stairs else len(places)
        lands = [observed(lambda r: r['stack_ground'] == str(level)) for level in range(1, levels+1)]
        stack = dict(stack_place_ticks=','.join(map(str, places)),
                     stack_land_ticks=','.join(str(i) if i is not None else '-' for i in lands),
                     stack_lip_tick=observed(lambda r: r['stack_lip'] == 'true'))
        if stairs:
            start = int(rows[-1]['stair_start'])
            if first['course'] in FREERUN or first['course'] in SHELVES:
                # Include approach samples after the initial acceleration.
                start = next((i for i, row in enumerate(rows) if row['stair_forward']), 0)
            chain = [r for r in rows[start:] if r['stair_forward']] if start else []
            stack.update(stair_min_forward=min((float(r['stair_forward']) for r in chain), default=None),
                         stair_sprint_gaps=sum(r['sprint'] != 'true' for r in chain),
                         stair_contacts=sum(r['horizontal'] == 'true' for r in chain))
    return dict(
        **stack,
        elapsed_ms=round(int(rows[-1]['elapsed_ns']) / 1e6, 3),
        jump_ticks=','.join(map(str, jumps)),
        cobble_used=int(first['cobble']) - int(rows[-1]['cobble']),
        step_launch_tick=launch, step_airborne=airborne,
        step_tick=step, step_xyz=rows[step]['step_block'] if step is not None else None,
        step_land_tick=observed(lambda r: r['on_step'] == 'true'),
        pour_tick=pour, pour_xyz=rows[pour]['water_source'] if pour is not None else None,
        empty_tick=empty, pickup_tick=pickup,
        sprint_swim_tick=observed(lambda r: r['sprint_swim'] == 'true'),
        sprint_swim_ticks=sum(r['sprint_swim'] == 'true' for r in rows),
    )


def check_movement_setting(rows):
    first = rows[0]
    enabled = 'true' if first['mode'] == 'on' else 'false'
    if any(r['policy_enabled'] != enabled for r in rows):
        raise ValueError(f"Wrong cadenceMovement setting for {first['course']} {first['mode']}")


def vine_report(rows, gaps=None):
    brush = [r for r in rows if r['in_vine'] == 'true']
    entry = int(brush[0]['tick']) if brush else None
    return dict(vines_intact=all(r['vines_intact'] == 'true' for r in rows),
                vine_entry_tick=entry,
                vine_approach_gaps=sum(int(t) < entry for t in gaps) if gaps is not None and entry is not None else None,
                vine_ticks=len(brush), vine_sprint_gaps=sum(r['sprint'] != 'true' for r in brush),
                vine_peak_height=round(max(float(r['y']) for r in brush) - float(rows[0]['y']), 3) if brush else None)


def drop_report(rows, run, speeds):
    first = rows[0]
    check_movement_setting(rows)
    gaps = [r['tick'] for r in run if r['sprint'] != 'true']
    report = dict(cruise_gap_ticks=','.join(gaps), cruise_min_speed=round(min(speeds), 4) if speeds else None)
    if first['course'] in VINES:
        return dict(**report, **vine_report(rows, gaps))

    # A sprint jump may start well before the lip. Use the floor under the
    # player's centre for the crossing and actual grounded feet for landing.
    depth = [int(r['drop_depth']) for r in rows]
    edges, landings, approach_gaps, flight_gaps = [], [], [], []
    for i in range(1, len(rows)):
        if depth[i] <= depth[i-1]:
            continue
        lip = math.floor(float(rows[i]['z']))
        floor = round(float(first['y'])) - depth[i]
        landed = next((j for j in range(i, len(rows)) if rows[j]['ground'] == 'true'
                       and abs(float(rows[j]['y']) - floor) < .01), None)
        edges.append(str(i))
        landings.append(str(landed) if landed is not None else '-')
        approach_gaps.append(str(sum(r['sprint'] != 'true' for r in rows[:i] if lip - 3 <= float(r['z']) < lip)))
        flight_gaps.append(str(sum(r['sprint'] != 'true' for r in rows[i:landed+1])) if landed is not None else '-')
    return dict(**report, drop_edge_ticks=','.join(edges), drop_landing_ticks=','.join(landings),
                approach_sprint_gaps=','.join(approach_gaps), drop_sprint_gaps=','.join(flight_gaps))


def landing_report(rows):
    course = rows[0]['course']
    if course not in CARRY | BUCKET_LANDINGS | {'gapbrake'}:
        return {}
    # The test starts looking 67 degrees away from the path. Sample the
    # player's own view, including the ticks just before and after touchdown.
    moved = sum(abs(math.remainder(float(r['yaw']) - 67, 360)) > .1
                or abs(float(r['pitch']) - float(rows[0]['pitch'])) > .1 for r in rows)
    touches = [b for a, b in zip(rows, rows[1:]) if a['ground'] == 'false' and b['ground'] == 'true'
               and float(b['z']) < float(b['goal_z']) - 2.5]
    report = dict(view_change_ticks=moved, through_landings=len(touches),
                  landing_sprint_gaps=sum(r['sprint'] != 'true' for r in touches))
    if course in BUCKET_LANDINGS:
        # The platform ends 10.5 blocks from the start. Walking off and
        # pouring straight down must not pass the running-jump test.
        edge = float(rows[0]['z']) + 10.5
        report['cliff_launch'] = any(r['jump'] == 'true' and r['sprint'] == 'true'
                                     and abs(float(r['z']) - edge) < .6 and float(r['vy']) > 0 for r in rows)
        report['cliff_reach'] = next((float(r['z']) - edge for r in rows if r['in_water'] == 'true'), 0)
    return report


def contact_report(rows):
    course = rows[0]['course']
    if course not in CRUISE:
        return {}
    # Exclude the first block of acceleration and the final 2.5 blocks of goal braking.
    start, end = float(rows[0]['z']) + 1, float(rows[0]['goal_z']) - 2.5
    run = [r for r in rows if start <= float(r['z']) < end]
    speeds = [math.hypot(float(b['x']) - float(a['x']), float(b['z']) - float(a['z']))
              for a, b in zip(run, run[1:])]
    return dict(segment_plans=sum('NEXT_SEGMENT_CALC_FINISHED' in r['events'] for r in rows),
                cruise_samples=len(run),
                cruise_sprint_gaps=sum(r['sprint'] != 'true' for r in run),
                cruise_contacts=sum(r['horizontal'] == 'true' for r in run),
                cruise_slow_ticks=sum(speed < .1 for speed in speeds),
                **(drop_report(rows, run, speeds) if course in DROPS | VINES else {}))


def tight_report(rows, points, arrival):
    if rows[0]['course'] not in TIGHT:
        return {}
    check_movement_setting(rows)
    # The renderer includes future turns. Keep the full set and count nearby
    # highlights separately. The movement window also covers unmarked turns.
    blocks = set()
    near = highlighted = 0
    back, hard, slow, reversals, flips = [], [], [], [], []
    goal = float(rows[0]['goal_x']), float(rows[0]['goal_z'])
    prev = None
    for i, row in enumerate(rows):
        x, y, z = points[i]
        if row['walk_into']:
            targets = row['walk_into'].split(';')
            blocks.update(targets)
            highlighted += 1
            near += any(math.hypot(x-bx-.5, z-bz-.5) <= 2 and abs(y-by) < 2
                        for bx, by, bz in (map(int, target.split(',')) for target in targets))
        if i >= (arrival or len(rows)) or math.dist((x, z), goal) <= 2.5:
            continue
        if math.hypot(x-points[0][0], z-points[0][2]) < 1:
            continue
        dx, dz = x-points[i-1][0], z-points[i-1][2]
        speed = math.hypot(dx, dz)
        if 'S' in row['keys'].split():
            back.append(i)
        if row['horizontal'] == 'true' and row['minor'] != 'true':
            hard.append(i)
        if speed < .1:
            slow.append(i)
        # A 90 degree turn is legitimate. Count a reversal only when two
        # real strides point more than 120 degrees apart, even across a pause.
        if speed >= .02:
            if prev and i-prev[0] <= 3 and dx*prev[1] + dz*prev[2] < -.5 * speed:
                if reversals and i-reversals[-1] <= 6:
                    flips.append(i)
                reversals.append(i)
            prev = i, dx/speed, dz/speed

    def longest(ticks):
        return max((len(list(g)) for _, g in groupby(enumerate(ticks), lambda t: t[1]-t[0])), default=0)

    # A diagonal can leave the overlay while the player's back is still passing the corner.
    airborne_near = 0
    if rows[0]['course'] in OPEN_BENDS:
        corners = {(bx+.5, bz+.5) for bx, _, bz in (map(int, b.split(',')) for b in blocks)}
        x0, _, z0 = points[0]
        if (math.floor(x0)+1.5, math.floor(z0)+5.5) not in corners:
            raise ValueError(f"Missing the inside corner on {rows[0]['course']} {rows[0]['mode']}")
        airborne_near = sum(row['ground'] != 'true' and any(max(abs(x-bx), abs(z-bz)) < 1.15 for bx, bz in corners)
                            for row, (x, _, z) in zip(rows, points))
    return dict(walk_into_ticks=highlighted, walk_into_near_ticks=near, walk_into_air_ticks=airborne_near,
                walk_into_blocks=';'.join(sorted(blocks)),
                backward_ticks=len(back), backward_input_ticks=','.join(map(str, back)),
                hard_contacts=len(hard), longest_hard=longest(hard),
                slow_ticks=len(slow), longest_slow=longest(slow), reversals=len(reversals), flip_flops=len(flips),
                reversal_ticks=','.join(map(str, reversals)),
                **(vine_report(rows) if rows[0]['course'] == 'tightvine' else {}))


def summarize(rows, trace):
    first, last = rows[0], rows[-1]
    if first['course'] in STREAMS:
        expected = 'true' if first['mode'] == 'on' else 'false'
        if any(r['policy_enabled'] != 'true' or r['interaction_setting'] != expected for r in rows):
            raise ValueError(f"Wrong interaction settings for {first['course']} {first['mode']}")
    if not last['result'] or any(int(r['tick']) != i for i, r in enumerate(rows)):
        raise ValueError(f"Incomplete samples for {first['course']} {first['mode']}")
    points = [(float(r['x']), float(r['y']), float(r['z'])) for r in rows]
    distances = [math.dist(a, b) for a, b in zip(points, points[1:])]
    movement = next((i for i, d in enumerate(distances, 1) if d > .01), None)
    arrival = next((i for i, r in enumerate(rows) if r['in_goal'] == 'true'), None)
    # One episode per second or longer nearly stationary, excluding initial planning and final coast.
    still = stalls = 0
    for d in distances[(movement or len(rows)) - 1:arrival]:
        still = still + 1 if d < .01 else 0
        if still == 20:
            stalls += 1
    if first['course'] in TURNS and not stalls and trapped_on_turn(points, movement, arrival):
        stalls = 1
    if first['course'] in TIGHT and not stalls and trapped_on_turn([(x, z) for x, y, z in points], movement, arrival or len(rows)):
        stalls = 1
    dx, dz = int(last.get('approach_x', 0)), int(last.get('approach_z', 1))
    gx, gz = float(first['goal_x']), float(first['goal_z'])
    # Count leaving the far side of the goal in the direction of the final edge.
    # A winding cave can also visit that half-plane much earlier in the run.
    beyond = [((x-gx)*dx + (z-gz)*dz - .5*(abs(dx)+abs(dz))) / max(1, math.hypot(dx, dz))
              for x, y, z in points[max(0, (arrival or len(rows))-2):]]
    deviations = [float(r['deviation']) for r in rows if r['deviation']]
    events = Counter(e for r in rows for e in r['events'].split(',') if e)
    result = last['result']
    ticks = len(rows) - 1
    return dict(
        course=first['course'], mode=first['mode'], result=result, ticks=ticks,
        motion_tick=movement, arrival_tick=arrival,
        travel_ticks=arrival - movement + 1 if arrival and movement else None,
        settle_ticks=ticks - arrival if result == 'success' and arrival is not None else None,
        travel_blocks=round(sum(distances), 3),
        final_error=(round(math.dist(points[-1], tuple(float(last['goal_' + axis]) for axis in 'xyz')), 3)
                     if first['course'] != 'cancelgap' else None),
        overshoots=sum(a < 0 <= b for a, b in zip(beyond, beyond[1:])),
        overshoot_blocks=round(max(0, max(beyond)), 3),
        goal_exits=sum(a['in_goal'] == 'true' and b['in_goal'] == 'false' for a, b in zip(rows, rows[1:])),
        gate_open_tick=next((i for i, r in enumerate(rows) if r['gate_opened'] == 'true'), None),
        disable_tick=next((i for i, r in enumerate(rows) if first['mode'] == 'on'
                           and r.get('policy_enabled') == 'false'), None),
        min_health=min((float(r['health']) for r in rows if 'health' in r), default=None),
        stalls=stalls, falls=int(result == 'fall'), timeouts=int(result == 'timeout'),
        replans=max(0, events['CALC_STARTED'] - 1), calc_failures=events['CALC_FAILED'],
        jumps=sum(takeoff(a,b) for a,b in zip(rows,rows[1:])),
        sprint_ticks=sum(r['sprint'] == 'true' for r in rows),
        water_ticks=sum(r.get('in_water') == 'true' for r in rows),
        mean_deviation=round(sum(deviations) / len(deviations), 3) if deviations else None,
        max_deviation=round(max(deviations), 3) if deviations else None,
        cadence_starts=trace['start'], cadence_actions=trace['tick'],
        cadence_resumes=trace['RESUME'], cadence_yields=trace['YIELD'],
        **change_report(rows),
        **landing_report(rows),
        **contact_report(rows),
        **tight_report(rows, points, arrival),
        **interaction_report(rows),
    )


def analyze(run):
    counts = {}
    if (run / 'gradle.log').exists():
        with (run / 'gradle.log').open(errors='replace') as log:
            counts = traces(log)
    pairs = {}
    with (run / 'course-ticks.tsv').open(newline='') as samples:
        reader = csv.DictReader(samples, delimiter='\t')
        for key, group in groupby(reader, lambda r: (r['course'], r['mode'])):
            course, mode = key
            if course in SHELVES:
                counts.setdefault(key, Counter())
            if key not in counts or mode in pairs.setdefault(course, {}):
                raise ValueError(f'Missing marker or duplicate run for {course} {mode}')
            pairs[course][mode] = summarize(list(group), counts[key])
    if not pairs or any(set(pair) != {'off', 'on'} for pair in pairs.values()):
        raise ValueError('Incomplete off/on pairs')

    results = [row for pair in pairs.values() for row in pair.values()]
    dest = run / 'courses.tsv'
    with dest.open('w', newline='') as output:
        columns = dict.fromkeys(k for row in results for k in row)
        writer = csv.DictWriter(output, fieldnames=columns, delimiter='\t', lineterminator='\n')
        writer.writeheader()
        writer.writerows(results)
    print('Course      off / ticks     on / ticks      on-off   actions')
    for course, pair in pairs.items():
        off, on = pair['off'], pair['on']
        delta = f"{on['ticks'] - off['ticks']:+d}" if course != 'bucketstop' and on['result'] == off['result'] == 'success' else '-'
        print(f"{course:10}  {off['result']:8} {off['ticks']:3}     {on['result']:8} {on['ticks']:3}"
              f"     {delta:>4}     {on['cadence_actions']:4}")
        if course in TIGHT:
            for trial in (off, on):
                vine = (f" vines intact={trial['vines_intact']} in vine={trial['vine_ticks']}"
                        if course == 'tightvine' else '')
                print(f"  {trial['mode']} walk_into={trial['walk_into_ticks']} near={trial['walk_into_near_ticks']}"
                      f" back={trial['backward_ticks']} reversals={trial['reversals']} flips={trial['flip_flops']}"
                      f" hard={trial['hard_contacts']} slow={trial['slow_ticks']} stalls={trial['stalls']}{vine}")
            if on['backward_ticks']:
                print(f"  Warning: Cadence pressed S on {course} at ticks {on['backward_input_ticks']}. "
                      "Check for braking or a reversal.")
        if course in DROPS | VINES:
            for trial in (off, on):
                detail = (f"edges={trial['drop_edge_ticks']} landings={trial['drop_landing_ticks']}"
                          f" approach gaps={trial['approach_sprint_gaps']} drop gaps={trial['drop_sprint_gaps']}"
                          if course in DROPS else
                          f"vines intact={trial['vines_intact']} entry={trial['vine_entry_tick']}"
                          f" approach gaps={trial['vine_approach_gaps']} vine ticks={trial['vine_ticks']}"
                          f" vine gaps={trial['vine_sprint_gaps']} peak={trial['vine_peak_height']}")
                print(f"  {trial['mode']} sprint gaps={trial['cruise_sprint_gaps']} contacts={trial['cruise_contacts']}"
                      f" min speed={trial['cruise_min_speed']} {detail}")
        if course in INTERACTIONS:
            for trial in (off, on):
                print(f"  Cadence interactions={trial['mode']} {trial['elapsed_ms']}ms"
                      f" jumps={trial['jump_ticks'] or '-'} cobble={trial['cobble_used']}"
                      f" launch={trial['step_launch_tick']} step={trial['step_xyz']}@{trial['step_tick']}"
                      f" airborne={trial['step_airborne']} landed={trial['step_land_tick']}"
                      f" pour={trial['pour_xyz']}@{trial['pour_tick']} pickup={trial['pickup_tick']}"
                      f" sprintSwim={trial['sprint_swim_ticks']} actions={trial['cadence_actions']}")
                if course in LINKS:
                    print(f"    placed={trial['link_places']} landed={trial['link_landings']}"
                          f" crossed={trial['link_crossings']} min forward={trial['link_min_forward']}"
                          f" sprint gaps={trial['link_sprint_gaps']} contacts={trial['link_contacts']}"
                          f" replans={trial['replans']} air={trial['source_air']} fault={trial['link_fault'] or '-'}")
                if course in STACKS:
                    print(f"    stack={trial['stack_place_ticks'] or '-'} landed={trial['stack_land_ticks'] or '-'}"
                          f" lip={trial['stack_lip_tick']}")
                if 'stair_min_forward' in trial:
                    print(f"    min forward={trial['stair_min_forward']} sprint gaps={trial['stair_sprint_gaps']}"
                          f" contacts={trial['stair_contacts']}")
    print(dest)
    if (run / 'gradle.log').exists():
        measure_latency(run)
    if any(pair['off']['cadence_actions'] for name, pair in pairs.items() if name not in INTERACTIONS | STREAMS):
        raise ValueError('Cadence acted during a baseline run')
    if 'splice' in pairs and pairs['splice']['on']['segment_plans'] < 3:
        raise ValueError('Missing consecutive splices. Run the packaged JAR with the segment recorder.')
    for course in sorted(TIGHT.intersection(pairs)):
        for mode, trial in pairs[course].items():
            if not trial['walk_into_near_ticks']:
                raise ValueError(f'No nearby toWalkInto highlight on {course} {mode}. Check Fast Mode and the path.')
        on = pairs[course]['on']
        if course == 'tightvine' and not all(t['vines_intact'] and t['vine_ticks'] for t in pairs[course].values()):
            raise ValueError('Missing, detached or bypassed vine on tightvine')
        if course in OPEN_BENDS and on['walk_into_air_ticks']:
            raise ValueError(f'Cadence jumped beside the highlighted corner on {course}')
        if on['result'] != 'success' or not on['cadence_actions'] or on['min_health'] < 20:
            raise ValueError(f'Cadence did not complete {course} at full health')
        if on['stalls'] or on['flip_flops'] or on['longest_hard'] >= 5 or on['longest_slow'] >= 10:
            raise ValueError(f'Cadence stalled, reversed repeatedly or scraped the wall on {course}. Check courses.tsv')
    for course in sorted((CARRY | BUCKET_LANDINGS | {'gapbrake'}).intersection(pairs)):
        on = pairs[course]['on']
        if on['result'] != 'success' or not on['cadence_actions'] or on['min_health'] < 20 or on['view_change_ticks']:
            raise ValueError(f'Failed to finish {course} with free look and full health')
        if course in BUCKET_LANDINGS and any(t['result'] != 'success' or not t['cliff_launch'] or t['cliff_reach'] < 4
                                             or t['replans'] or t['view_change_ticks'] for t in pairs[course].values()):
            raise ValueError(f'Missed running bucket jump, replan or view change on {course}')
        if course in {'gapcarry', 'gapup'} and (on['through_landings'] < (3 if course == 'gapcarry' else 1)
                                               or on['landing_sprint_gaps']):
            raise ValueError(f'Missing sprint landing on {course}')
        if course == 'gapbrake' and (on['overshoots'] or on['goal_exits']):
            raise ValueError('Ran off the single-block landing')
    for course in sorted(CRUISE.intersection(pairs)):
        on = pairs[course]['on']
        if (not on['cruise_samples'] or not on['cadence_actions'] or on['water_ticks']
                or on['cruise_sprint_gaps'] or on['cruise_contacts'] or on['cruise_slow_ticks']):
            raise ValueError(f'Lost a dry sprint on {course}. Check the cruise columns in courses.tsv')
    for course in sorted((DROPS | VINES).intersection(pairs)):
        on = pairs[course]['on']
        if course in VINES and not all(trial['vines_intact'] for trial in pairs[course].values()):
            raise ValueError(f'Missing or detached vine on {course}')
        if on['result'] != 'success' or on['min_health'] < 20:
            raise ValueError(f'Failed to reach the goal at full health on {course}')
        if course in DROPS:
            landings = on['drop_landing_ticks'].split(',')
            if len(landings) != (3 if course == 'dropchain' else 1) or not all(t.isdigit() for t in landings):
                raise ValueError(f'Missed a landing on {course}')
    for course in TURNS.intersection(pairs):
        if pairs[course]['on']['stalls']:
            raise ValueError(f'Cadence stopped or oscillated on {course}')
    if pairs.keys() - SHELVES and not any(pair['on']['cadence_actions'] for pair in pairs.values()):
        raise ValueError('No Cadence actions observed. Check the model and trace in gradle.log.')
    if any(row['course'] == 'nosprint' and row['sprint_ticks'] for row in results):
        raise ValueError('Sprinting while the setting was disabled')
    if 'handoff' in pairs:
        handoff = pairs['handoff']['on']
        if not handoff['disable_tick'] or not handoff['cadence_actions'] or not handoff['jumps']:
            raise ValueError('The airborne switch back to Soprano did not happen')
    if any(row['course'] in ('water', 'depth') and row['result'] == 'success' and not row['water_ticks']
           for row in results):
        raise ValueError('The player bypassed the water test')
    return int(any(row['result'] != 'success' for row in results))


if __name__ == '__main__':
    if len(sys.argv) != 2:
        raise SystemExit('Usage: courses.py RUN_DIRECTORY')
    try:
        sys.exit(analyze(Path(sys.argv[1])))
    except (ValueError, OSError) as error:
        print(error, file=sys.stderr)
        sys.exit(2)
