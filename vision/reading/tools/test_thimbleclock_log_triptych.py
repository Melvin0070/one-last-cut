"""Contract-only synthetic inputs, never benchmark evidence."""

import io
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from thimbleclock_log_triptych import tabulate


def reading(mode, seconds=2, taps=0, order='o', capture='c'):
    return dict(kind='READING', order_id=order, capture_id=capture, mode=mode,
                seconds_total=seconds, taps_n=taps)


def report(*records, source='flat'):
    return tabulate(io.StringIO(''.join(json.dumps(row) + '\n' for row in records)), source)


class TriptychTest(unittest.TestCase):
    def test_paired_medians_use_the_same_comparable_captures(self):
        rows = [reading('AI', 2, 1), reading('CLASSIC', 4, 2), reading('MANUAL', 6, 3),
                reading('MANUAL', 10, 6, order='p'), reading('AI', 4, 2, order='p'),
                reading('CLASSIC', 8, 4, order='p'), reading('AI', 100, capture='partial')]
        actual = report(*rows)
        self.assertEqual(actual, report(*reversed(rows)))
        self.assertEqual(2, actual['comparable_capture_count'])
        self.assertEqual({'AI': [3, 1.5], 'CLASSIC': [6, 3], 'MANUAL': [8, 4.5]}, {
            mode: [values['median_seconds_total'], values['median_taps']]
            for mode, values in actual['paired_medians'].items()
        })
        partial = actual['captures'][1]
        self.assertEqual('incomplete', partial['status'])
        self.assertEqual(['CLASSIC', 'MANUAL'], partial['missing_modes'])
        self.assertEqual([{'seconds_total': 100, 'taps': 0}], partial['records']['AI'])

    def test_no_runs_are_not_counted(self):
        actual = report({'kind': 'SESSION', 'event': 'START'}, {'kind': 'SESSION', 'event': 'STOP'},
                        {'kind': 'INFERENCE', 'mode': 'AI', 'run_ms': 5},
                        {'kind': 'RECTIFY', 'result': 'REFUSED'})
        self.assertEqual(0, actual['comparable_capture_count'])
        self.assertEqual([], actual['captures'])
        self.assertIsNone(actual['paired_medians'])

    def test_never_pair_across_order_or_capture_ids(self):
        actual = report(reading('AI'), reading('CLASSIC', order='other'),
                        reading('MANUAL', capture='other'))
        self.assertEqual(3, len(actual['captures']))
        self.assertIsNone(actual['paired_medians'])

    def test_duplicate_conflicting_missing_and_invalid_readings_are_excluded(self):
        base = [reading('AI'), reading('MANUAL'), reading('CLASSIC')]
        for extra, reason in [(reading('AI'), 'duplicate_AI'), (reading('AI', 3), 'duplicate_AI'),
                              (reading('MODEL'), 'invalid_mode'), (reading('AI', True), 'invalid_seconds_total'),
                              (reading('AI', 10**400), 'invalid_seconds_total'),
                              (reading('AI', -1), 'invalid_seconds_total'), (reading('AI', None), 'invalid_seconds_total'),
                              (reading('AI', taps='2'), 'invalid_taps'), (reading('AI', taps=-1), 'invalid_taps'),
                              (reading('AI', taps=2**31), 'invalid_taps')]:
            with self.subTest(extra=extra):
                actual = report(*base, extra)
                self.assertIn(reason, actual['captures'][0]['issues'])
                self.assertIsNone(actual['paired_medians'])
        missing = reading('AI')
        del missing['taps_n']
        actual = report(missing, *base[1:])
        self.assertIn('invalid_taps', actual['captures'][0]['issues'])
        self.assertEqual([], actual['captures'][0]['records']['AI'])

    def test_signed_zero_cannot_make_serialized_diagnostics_order_dependent(self):
        rows = [reading('AI', 0), reading('AI', -0.0)]
        self.assertEqual(json.dumps(report(*rows)), json.dumps(report(*reversed(rows))))

    def test_unlinked_reading_blocks_paired_summary(self):
        actual = report(reading('AI'), reading('CLASSIC'), reading('MANUAL'), reading('AI', capture=None))
        self.assertEqual(1, actual['unlinked_reading_count'])
        self.assertEqual('unverified_identity', actual['captures'][0]['status'])
        self.assertIsNone(actual['paired_medians'])

    def test_room_payloads_use_explicit_type_and_same_metrics(self):
        rows = [dict(type='com.onelastcut.core.model.LogEntry.Reading', orderId='o', captureId='c',
                     mode=mode, secondsTotal=2, taps=0) for mode in ['AI', 'CLASSIC', 'MANUAL']]
        self.assertEqual(1, report(*rows, source='room-payload')['comparable_capture_count'])
        with self.assertRaises(ValueError):
            report(*rows, reading('AI'), source='room-payload')

    def test_invalid_json_supplies_no_partial_stdout(self):
        for text in ('{', '[]', '{"kind":"READING","mode":"AI","mode":"MANUAL"}',
                     '{"kind":"READING","seconds_total":NaN}', '{"kind":"UNKNOWN"}'):
            with self.subTest(text=text), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / 'bad.jsonl'
                path.write_text(json.dumps(reading('AI')) + '\n' + text + '\n', encoding='utf-8')
                process = subprocess.run([sys.executable, str(Path(__file__).with_name('thimbleclock_log_triptych.py')),
                                          '--format', 'flat', str(path)], capture_output=True, text=True, timeout=5)
                self.assertEqual(2, process.returncode)
                self.assertEqual('', process.stdout)
                self.assertIn('line 2', process.stderr)
                if len(text) > 10:
                    self.assertNotIn(text, process.stderr)


if __name__ == '__main__':
    unittest.main()
