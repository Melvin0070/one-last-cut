"""Contract-only SYNTHETIC inputs. None of these numbers are readings, timings or field evidence."""

import io
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from compare_modes import boundary_errors, compare, markdown

SQUARE = [[0, 0], [100, 0], [100, 100], [0, 100]]


def jsonl(*rows):
    return io.StringIO(''.join(json.dumps(row) + '\n' for row in rows))


def reading(mode, seconds, taps, capture):
    return dict(kind='READING', order_id='o', capture_id=capture, mode=mode, seconds_total=seconds, taps_n=taps)


def shifted(dx):
    return [[x + dx, y] for x, y in SQUARE]


def reference(capture, condition='mat', guard=5, ai=0, classic=0, manual=0):
    def outcome(value):
        return 'refused' if value is None else dict(outline=shifted(value))
    return dict(order_id='o', capture_id=capture, synthetic=True, reference=SQUARE, base_guard_mm=guard,
                condition=condition, modes=dict(AI=outcome(ai), CLASSIC=outcome(classic), MANUAL=outcome(manual)))


def log(capture, ai=(10, 1), classic=(20, 2), manual=(60, 12)):
    return [reading('AI', *ai, capture), reading('CLASSIC', *classic, capture), reading('MANUAL', *manual, capture)]


class CompareModesTest(unittest.TestCase):
    def test_boundary_error_is_symmetric_and_exact_for_a_shift(self):
        same = boundary_errors([tuple(p) for p in SQUARE], [tuple(p) for p in SQUARE])
        self.assertAlmostEqual(0.0, same[0])
        self.assertAlmostEqual(0.0, same[1])
        p95, worst = boundary_errors([tuple(p) for p in shifted(3)], [tuple(p) for p in SQUARE])
        self.assertAlmostEqual(3.0, worst)
        self.assertLessEqual(p95, worst)

    def test_guard_misses_and_refusals_are_separate_and_refusals_keep_their_time(self):
        result = compare(
            jsonl(*log('a'), *log('b', classic=(30, 4)), *log('c', ai=(12, 0))),
            jsonl(reference('a', ai=2), reference('b', classic=None, ai=8), reference('c', condition='bare')),
            'flat',
        )
        self.assertTrue(result['scope'].startswith('SYNTHETIC'))
        ai, classic = result['modes']['AI'], result['modes']['CLASSIC']
        self.assertEqual((3, 0, 2, 1), (ai['photos_read'], ai['refused'], ai['within_guard'], ai['guard_misses']))
        self.assertEqual(8.0, ai['max_error_mm'])
        self.assertEqual((2, 1, 2, 0), (classic['photos_read'], classic['refused'], classic['within_guard'],
                                       classic['guard_misses']))
        self.assertEqual(20, classic['median_seconds'])
        self.assertEqual(1, result['by_condition']['bare']['AI']['photos'])
        self.assertIn('| CLASSIC | 3 | 2 | 1 |', markdown(result))

    def test_incomplete_logs_and_missing_references_are_skipped_not_filled(self):
        result = compare(jsonl(*log('a'), reading('AI', 5, 0, 'half'), *log('noref')),
                         jsonl(reference('a'), reference('half')), 'flat')
        self.assertEqual({'half': 'incomplete', 'noref': 'no_complete_reference'},
                         {s['capture_id']: s['reason'] for s in result['skipped']})
        self.assertEqual(1, result['modes']['MANUAL']['photos'])

    def test_bad_reference_fails_loudly(self):
        bad = reference('a')
        bad['base_guard_mm'] = 0
        with self.assertRaisesRegex(ValueError, 'reference line 1'):
            compare(jsonl(*log('a')), jsonl(bad), 'flat')
        with self.assertRaisesRegex(ValueError, 'duplicate capture'):
            compare(jsonl(*log('a')), jsonl(reference('a'), reference('a')), 'flat')

    def test_ten_synthetic_cloths_produce_a_table_from_the_cli(self):
        with tempfile.TemporaryDirectory() as tmp:
            logs, refs = Path(tmp, 'log.jsonl'), Path(tmp, 'refs.jsonl')
            ids = [f'cloth{i}' for i in range(10)]
            logs.write_text(''.join(json.dumps(r) + '\n' for c in ids for r in log(c)))
            refs.write_text(''.join(json.dumps(reference(c, 'mat' if i < 5 else 'bare')) + '\n'
                                    for i, c in enumerate(ids)))
            out = subprocess.run([sys.executable, str(Path(__file__).with_name('compare_modes.py')),
                                  '--format', 'flat', str(logs), str(refs)],
                                 capture_output=True, text=True, check=True).stdout
        self.assertIn('SYNTHETIC FIXTURE', out)
        self.assertIn('| AI | 10 | 10 | 0 |', out)


if __name__ == '__main__':
    unittest.main()
