"""Build the section 03.10 mode table (AI, CLASSIC, MANUAL) from a run log plus a reference file.

Timing and taps come only from READING log rows, through thimbleclock_log_triptych. Geometry the log does not
carry (each mode's confirmed outline or refusal, the second person's reference trace, the base guard and the
mat/bare condition) comes from a separate reference JSONL that the operator writes. Nothing is estimated here:
a missing value stays missing and blocks the capture instead of being filled.
"""

import argparse
import json
import math

from thimbleclock_log_triptych import MODES, median, tabulate, unique_members

SAMPLE_MM = 1.0
CONDITIONS = ('mat', 'bare')


def ring(value):
    if not isinstance(value, list) or len(value) < 3:
        raise ValueError('polygon needs at least 3 vertices')
    points = []
    for vertex in value:
        if (not isinstance(vertex, list) or len(vertex) != 2 or
                not all(type(c) in (int, float) and math.isfinite(c) for c in vertex)):
            raise ValueError('vertex must be [x_mm, y_mm]')
        points.append((float(vertex[0]), float(vertex[1])))
    return points


def edges(points):
    return [(points[i], points[(i + 1) % len(points)]) for i in range(len(points))]


def samples(points):
    for (ax, ay), (bx, by) in edges(points):
        steps = max(1, math.ceil(math.hypot(bx - ax, by - ay) / SAMPLE_MM))
        for k in range(steps):
            t = k / steps
            yield ax + (bx - ax) * t, ay + (by - ay) * t


def distance_to_boundary(point, points):
    px, py = point
    best = math.inf
    for (ax, ay), (bx, by) in edges(points):
        dx, dy = bx - ax, by - ay
        length = dx * dx + dy * dy
        t = 0.0 if length == 0 else max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / length))
        best = min(best, math.hypot(px - ax - t * dx, py - ay - t * dy))
    return best


def boundary_errors(outline, reference):
    """Symmetric: a missed corner of the reference counts as much as a spur on the outline."""
    distances = [distance_to_boundary(p, reference) for p in samples(outline)]
    distances += [distance_to_boundary(p, outline) for p in samples(reference)]
    distances.sort()
    p95 = distances[min(len(distances) - 1, math.ceil(0.95 * len(distances)) - 1)]
    return p95, distances[-1]


def read_references(lines):
    references = {}
    for number, line in enumerate(lines, 1):
        if not line.strip():
            continue
        try:
            row = json.loads(line, object_pairs_hook=unique_members)
            key = (row['order_id'], row['capture_id'])
            if key in references:
                raise ValueError('duplicate capture')
            guard = row['base_guard_mm']
            if type(guard) not in (int, float) or not guard > 0 or not math.isfinite(guard):
                raise ValueError('base_guard_mm must be positive')
            if row['condition'] not in CONDITIONS:
                raise ValueError('condition must be mat or bare')
            outcomes = {}
            for mode, outcome in row['modes'].items():
                if mode not in MODES:
                    raise ValueError('unknown mode')
                if outcome == 'refused':
                    outcomes[mode] = None
                else:
                    outcomes[mode] = ring(outcome['outline'])
            references[key] = dict(reference=ring(row['reference']), guard=float(guard),
                                   condition=row['condition'], outcomes=outcomes,
                                   synthetic=row.get('synthetic') is True)
        except (KeyError, TypeError, AttributeError, ValueError) as error:
            raise ValueError(f'reference line {number}: {error}') from None
    return references


def mode_row(entries):
    read = [e for e in entries if e['errors'] is not None]
    within = [e for e in read if e['errors'][1] <= e['guard']]
    return dict(
        photos=len(entries),
        photos_read=len(read),
        refused=len(entries) - len(read),
        median_seconds=median(e['seconds'] for e in entries) if entries else None,
        median_taps=median(e['taps'] for e in entries) if entries else None,
        p95_error_mm=round(median(e['errors'][0] for e in read), 2) if read else None,
        max_error_mm=round(max(e['errors'][1] for e in read), 2) if read else None,
        within_guard=len(within),
        guard_misses=len(read) - len(within),
    )


def compare(log_lines, reference_lines, source):
    log = tabulate(log_lines, source)
    references = read_references(reference_lines)
    per_mode = {mode: [] for mode in MODES}
    by_condition = {c: {mode: [] for mode in MODES} for c in CONDITIONS}
    skipped = []
    synthetic = False
    for capture in log['captures']:
        key = (capture['order_id'], capture['capture_id'])
        ref = references.get(key)
        if capture['status'] != 'comparable' or ref is None or set(ref['outcomes']) != set(MODES):
            reason = capture['status'] if capture['status'] != 'comparable' else 'no_complete_reference'
            skipped.append(dict(order_id=key[0], capture_id=key[1], reason=reason))
            continue
        synthetic = synthetic or ref['synthetic']
        for mode in MODES:
            seconds, taps = (capture['records'][mode][0][k] for k in ('seconds_total', 'taps'))
            outline = ref['outcomes'][mode]
            entry = dict(seconds=seconds, taps=taps, guard=ref['guard'],
                         errors=None if outline is None else boundary_errors(outline, ref['reference']))
            per_mode[mode].append(entry)
            by_condition[ref['condition']][mode].append(entry)
    return dict(
        scope=('SYNTHETIC FIXTURE, not evidence' if synthetic else
               'operator-supplied log and references; protocol adherence is not checked here'),
        error_definition='P95 column is the median over photos of each photo\'s P95 symmetric boundary distance',
        unlinked_reading_count=log['unlinked_reading_count'],
        skipped=skipped,
        modes={mode: mode_row(per_mode[mode]) for mode in MODES},
        by_condition={c: {mode: mode_row(rows[mode]) for mode in MODES} for c, rows in by_condition.items()},
    )


COLUMNS = ('photos_read', 'refused', 'median_seconds', 'median_taps', 'p95_error_mm', 'max_error_mm',
           'within_guard', 'guard_misses')


def markdown(result):
    def table(modes):
        header = '| Mode | Photos | Read | Refused | Median s | Median taps | P95 error mm | Max error mm | ' \
                 'Within guard | Guard misses |'
        lines = [header, '|' + '---|' * 10]
        for mode, row in modes.items():
            cells = ['n/a' if row[c] is None else str(row[c]) for c in COLUMNS]
            lines.append(f'| {mode} | {row["photos"]} | ' + ' | '.join(cells) + ' |')
        return '\n'.join(lines)
    parts = [f'Scope: {result["scope"]}', '', table(result['modes'])]
    for condition, modes in result['by_condition'].items():
        parts += ['', f'Condition: {condition}', '', table(modes)]
    if result['skipped']:
        parts += ['', f'Skipped captures: {len(result["skipped"])}']
    return '\n'.join(parts)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--format', required=True, choices=('flat', 'room-payload'))
    parser.add_argument('--output', choices=('json', 'markdown'), default='markdown')
    parser.add_argument('log', help='one local JSONL run log')
    parser.add_argument('references', help='JSONL: per capture reference trace, guard, condition, mode outcomes')
    args = parser.parse_args()
    try:
        with open(args.log, encoding='utf-8') as log, open(args.references, encoding='utf-8') as refs:
            result = compare(log, refs, args.format)
    except (OSError, UnicodeError):
        parser.exit(2, 'could not read inputs as UTF-8 JSONL\n')
    except ValueError as error:
        parser.exit(2, f'{error}\n')
    print(json.dumps(result, indent=2, allow_nan=False) if args.output == 'json' else markdown(result))


if __name__ == '__main__':
    main()
