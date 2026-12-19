"""Tabulate paired READING totals from existing records without producing evidence."""

import argparse
import json
import math
from collections import Counter, defaultdict

MODES = ('AI', 'CLASSIC', 'MANUAL')
KINDS = dict(zip(
    ('CaptureGate', 'Rectify', 'Reading', 'Inference', 'Solve', 'StaleCheck', 'BackendSelfTest', 'Session'),
    ('CAPTURE_GATE', 'RECTIFY', 'READING', 'INFERENCE', 'SOLVE', 'STALE_CHECK', 'BACKEND_SELFTEST', 'SESSION'),
))
ROOM_TYPES = {f'com.onelastcut.core.model.LogEntry.{name}': kind for name, kind in KINDS.items()}


def unique_members(items):
    result = {}
    for name, value in items:
        if name in result:
            raise ValueError('duplicate JSON member')
        result[name] = value
    return result


def invalid_constant(_):
    raise ValueError('nonstandard JSON numeric constant')


def decode(line, source):
    row = json.loads(line, object_pairs_hook=unique_members, parse_constant=invalid_constant)
    if not isinstance(row, dict):
        raise ValueError('expected a JSON object')
    if source == 'flat':
        discriminator = row.get('kind')
        kind = discriminator if isinstance(discriminator, str) and discriminator in KINDS.values() else None
        fields = ('order_id', 'capture_id', 'seconds_total', 'taps_n')
        other_fields = {'type', 'orderId', 'captureId', 'secondsTotal', 'taps'}
    else:
        discriminator = row.get('type')
        kind = ROOM_TYPES.get(discriminator) if isinstance(discriminator, str) else None
        fields = ('orderId', 'captureId', 'secondsTotal', 'taps')
        other_fields = {'kind', 'order_id', 'capture_id', 'seconds_total', 'taps_n'}
    if kind is None or row.keys() & other_fields:
        raise ValueError('unrecognized or mixed log encoding')
    if kind == 'READING':
        order, capture, seconds, taps = (row.get(key) for key in fields)
        return order, capture, row.get('mode'), seconds, taps
    return None


def is_id(value):
    return isinstance(value, str) and bool(value.strip())


def valid_seconds(value):
    try:
        return type(value) in (int, float) and 0 <= value and math.isfinite(value)
    except OverflowError:
        return False


def median(values):
    values = sorted(values)
    middle = len(values) // 2
    if len(values) % 2:
        return values[middle]
    low, high = values[middle - 1:middle + 1]
    return low + (high - low) / 2


def tabulate(lines, source):
    if source not in ('flat', 'room-payload'):
        raise ValueError('unsupported log encoding')
    groups = defaultdict(list)
    unlinked = 0
    for number, line in enumerate(lines, 1):
        if not line.strip():
            continue
        try:
            record = decode(line, source)
        except (ValueError, RecursionError) as error:
            reason = str(error) if type(error) is ValueError and str(error) in {
                'duplicate JSON member', 'nonstandard JSON numeric constant', 'expected a JSON object',
                'unrecognized or mixed log encoding',
            } else 'invalid JSON'
            raise ValueError(f'line {number}: {reason}') from None
        if record is None:
            continue
        order, capture, mode, seconds, taps = record
        if not is_id(order) or not is_id(capture):
            unlinked += 1
            continue
        groups[order, capture].append((mode, seconds, taps))

    captures, paired = [], []
    for (order, capture), rows in sorted(groups.items()):
        measurements = {mode: [] for mode in MODES}
        seen = Counter()
        issues = set()
        for mode, seconds, taps in rows:
            if mode not in MODES:
                issues.add('invalid_mode')
                continue
            seen[mode] += 1
            seconds_ok = valid_seconds(seconds)
            taps_ok = type(taps) is int and 0 <= taps <= 2**31 - 1
            if not seconds_ok:
                issues.add('invalid_seconds_total')
            if not taps_ok:
                issues.add('invalid_taps')
            if seconds_ok and taps_ok:
                measurements[mode].append((float(seconds) if seconds else 0.0, taps))
        missing = [mode for mode in MODES if not seen[mode]]
        issues.update(f'duplicate_{mode}' for mode in MODES if seen[mode] > 1)
        if issues or missing:
            status = 'incomplete'
        elif unlinked:
            status = 'unverified_identity'
        else:
            status = 'comparable'
            paired.append(measurements)
        captures.append(dict(order_id=order, capture_id=capture, status=status, missing_modes=missing,
                             issues=sorted(issues), records={
                                 mode: [dict(seconds_total=seconds, taps=taps)
                                        for seconds, taps in sorted(values)]
                                 for mode, values in measurements.items()
                             }))
    return dict(scope='recorded READING totals only, not protocol acceptance evidence',
                unlinked_reading_count=unlinked, comparable_capture_count=len(paired), captures=captures,
                paired_medians={mode: dict(median_seconds_total=median(row[mode][0][0] for row in paired),
                                           median_taps=median(row[mode][0][1] for row in paired))
                                for mode in MODES} if paired else None)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--format', required=True, choices=('flat', 'room-payload'))
    parser.add_argument('input', help='one local JSONL file from one run-log namespace')
    args = parser.parse_args()
    try:
        with open(args.input, encoding='utf-8') as lines:
            result = tabulate(lines, args.format)
    except (OSError, UnicodeError):
        parser.exit(2, 'could not read input as UTF-8 JSONL\n')
    except ValueError as error:
        parser.exit(2, f'{error}\n')
    print(json.dumps(result, indent=2, allow_nan=False))


if __name__ == '__main__':
    main()
