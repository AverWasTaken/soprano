"""Summarize an HP courses run from the real player's samples and the Cadence trace."""
from collections import Counter
import csv
from itertools import groupby
import math
from pathlib import Path
import re
import sys

CHANGES = {'barrier', 'sinkhole', 'surge', 'slowzone', 'sprintlock', 'pausegap', 'cancelgap'}
TURNS = {'cliffturn', 'snowturn', 'snowbend', 'snowlip'}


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
            if ' plannerPair=true' in line:
                current['planner_pair'] = 1
        elif 'SOPRANO_COURSE_END ' in line:
            current = None
        elif current is not None:
            match = re.search(r'\bCADENCE (start|tick=\d+|RESUME|YIELD|REBASE|ARRIVED|planner|momentum)\b', line)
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
                planner_pair = ' plannerPair=true' in line
            elif 'SOPRANO_COURSE_END ' in line:
                current = None
            elif current and 'CADENCE profile ' in line:
                m = re.search(r'actorNs=(\d+) controlNs=(\d+) playerTick=(\d+)', line)
                if not m or (current[1] != 'on' and not planner_pair):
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


def summarize(rows, trace):
    first, last = rows[0], rows[-1]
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
    )


def analyze(run):
    with (run / 'gradle.log').open(errors='replace') as log:
        counts = traces(log)
    planner_pair = any(c['planner_pair'] for c in counts.values())
    if planner_pair and not all(c['planner_pair'] for c in counts.values()):
        raise ValueError('Mixed planner and movement comparisons')
    pairs = {}
    with (run / 'course-ticks.tsv').open(newline='') as samples:
        reader = csv.DictReader(samples, delimiter='\t')
        for key, group in groupby(reader, lambda r: (r['course'], r['mode'])):
            course, mode = key
            if key not in counts or mode in pairs.setdefault(course, {}):
                raise ValueError(f'Missing marker or duplicate run for {course} {mode}')
            pairs[course][mode] = summarize(list(group), counts[key])
            if planner_pair:
                if mode == 'off' and counts[key]['planner']:
                    raise ValueError(f'Planner active in the off trial on {course}')
                pairs[course][mode].update(planner_enabled=mode == 'on',
                                           planner_choices=counts[key]['planner'],
                                           momentum_plans=counts[key]['momentum'])
    if not pairs or any(set(pair) != {'off', 'on'} for pair in pairs.values()):
        raise ValueError('Incomplete off/on pairs')

    results = [row for pair in pairs.values() for row in pair.values()]
    dest = run / 'courses.tsv'
    with dest.open('w', newline='') as output:
        writer = csv.DictWriter(output, fieldnames=results[0].keys(), delimiter='\t', lineterminator='\n')
        writer.writeheader()
        writer.writerows(results)
    if planner_pair:
        print('Cadence active in both trials. Off/on refers to the motion planner.')
    print('Course      off / ticks     on / ticks      on-off   actions')
    for course, pair in pairs.items():
        off, on = pair['off'], pair['on']
        delta = f"{on['ticks'] - off['ticks']:+d}" if on['result'] == off['result'] == 'success' else '-'
        print(f"{course:10}  {off['result']:8} {off['ticks']:3}     {on['result']:8} {on['ticks']:3}"
              f"     {delta:>4}     {on['cadence_actions']:4}")
    print(dest)
    measure_latency(run)
    if not planner_pair and any(pair['off']['cadence_actions'] for pair in pairs.values()):
        raise ValueError('Cadence acted during a baseline run')
    if planner_pair and not any(pair['off']['cadence_actions'] for pair in pairs.values()):
        raise ValueError('No Cadence actions with the planner disabled')
    for course in TURNS.intersection(pairs):
        if pairs[course]['on']['stalls']:
            raise ValueError(f'Cadence stopped or oscillated on {course}')
    if not any(pair['on']['cadence_actions'] for pair in pairs.values()):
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
