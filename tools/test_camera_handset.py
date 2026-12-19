import argparse
from contextlib import redirect_stderr, redirect_stdout
import hashlib
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

import camera_handset as camera

SHA = 'a' * 40


def result(trigger='exit', elapsed='200000000', status='sample', code='-1'):
    return (f'INSTRUMENTATION_RESULT: olc_sample_status={status}\r\n'
            f'INSTRUMENTATION_RESULT: olc_trigger={trigger}\r\n'
            'INSTRUMENTATION_RESULT: olc_workload=preview\r\n'
            f'INSTRUMENTATION_RESULT: olc_elapsed_ns={elapsed}\r\n'
            f'INSTRUMENTATION_CODE: {code}\r\n')


class CameraHandsetTest(unittest.TestCase):
    def test_match_only_single_same_mode_result(self):
        self.assertEqual(camera.sample(result(), 'exit')['elapsed_ns'], 200_000_000)
        self.assertEqual(camera.sample(result('pause'), 'pause')['status'], 'pass')
        self.assertEqual(camera.sample(result(elapsed='200000001'), 'exit')['status'], 'fail')
        for text in [result('pause'), result() + result(), result(code='0'), result(elapsed='0'),
                     'INSTRUMENTATION_FAILED: crash\n' + result(),
                     result() + 'INSTRUMENTATION_ABORTED: aborted\n',
                     'INSTRUMENTATION_CODE: -1\n' + result().split('INSTRUMENTATION_CODE:')[0],
                     result(elapsed='5000000001'), result(elapsed='2e8'),
                     result().replace('workload=preview', 'workload=unknown')]:
            self.assertEqual(camera.sample(text, 'exit')['status'], 'inconclusive')

    def test_inconclusive_is_not_zero_or_pass(self):
        text = result(status='inconclusive').replace('olc_elapsed_ns=200000000', 'olc_reason=no_open')
        trial = camera.sample(text, 'exit')
        self.assertEqual(trial['status'], 'inconclusive')
        self.assertNotIn('elapsed_ns', trial)
        self.assertEqual(camera.summarize([trial, camera.sample(result(), 'exit')])['status'], 'incomplete')
        self.assertEqual(camera.summarize([trial, camera.sample(result(elapsed='300000000'), 'exit')])['status'], 'fail')

    def test_inconclusive_reason_must_match_runner_completion(self):
        for reason, code, expected in [
            ('camera_unavailable', '-1', 'camera_unavailable'),
            ('camera_unavailable', '0', 'invalid_instrumentation_result'),
            ('camera_unavailable', 'broken', 'invalid_instrumentation_result'),
            ('runner_timeout', '0', 'runner_timeout'),
            ('runner_timeout', '-1', 'invalid_instrumentation_result'),
        ]:
            with self.subTest(reason=reason, code=code):
                text = result(status='inconclusive', code=code).replace(
                    'olc_elapsed_ns=200000000', f'olc_reason={reason}')
                trial = camera.sample(text, 'exit')
                self.assertEqual(trial['status'], 'inconclusive')
                self.assertNotIn('elapsed_ns', trial)
                self.assertEqual(trial['reason'], expected)

    def test_eligible_device_requires_explicit_serial_and_rejects_emulators(self):
        invalid = Mock()
        with self.assertRaises(camera.HandsetError):
            camera.device_info(invalid, 'emulator-5572')
        invalid.assert_not_called()
        virtual = Mock(side_effect=['device', '1', ''])
        with self.assertRaises(camera.HandsetError):
            camera.device_info(virtual, 'virtual-transport')
        physical = Mock(side_effect=['device', '', '0', 'Test Model', '35'])
        self.assertEqual(camera.device_info(physical, 'ABC123'), {'model': 'Test Model', 'sdk': 35})

    def test_run_installs_pair_and_records_only_selected_trials(self):
        serial = 'fixture-serial-not-for-evidence'
        with tempfile.TemporaryDirectory() as tmp:
            base = Path(tmp)
            args = argparse.Namespace(artifact=base, commit=SHA, serial=serial, adb='adb',
                                      output=base / 'evidence.json', trials=1)
            apk_sha = {name: 'a' * 64 for name in camera.APK_NAMES}
            outputs = ['device', '', '', 'Test Model', '35', 'Performing Streamed Install\nSuccess',
                       'Performing Streamed Install\nSuccess', result(), result('pause', '200000001')]
            with patch.object(camera, 'check_artifact', return_value={'built_commit': SHA, 'apk_sha256': apk_sha}), \
                    patch.object(camera.subprocess, 'run', side_effect=[Mock(returncode=0, stdout=s) for s in outputs]) as process, \
                    redirect_stderr(io.StringIO()), redirect_stdout(io.StringIO()):
                self.assertEqual(camera.run(args), 1)
            commands = [c.args[0] for c in process.call_args_list]
            self.assertTrue(all(c[:3] == ['adb', '-s', serial] for c in commands))
            self.assertEqual(commands[5][3:], ['install', '-r', str(base.resolve() / camera.APK_NAMES[0])])
            self.assertEqual(commands[6][3:], ['install', '-r', '-t', str(base.resolve() / camera.APK_NAMES[1])])
            self.assertEqual([c[-2] for c in commands[7:]], ['exit', 'pause'])
            text = args.output.read_text()
            self.assertNotIn(serial, text)
            evidence = json.loads(text)
            self.assertEqual(evidence['apk_sha256'], apk_sha)
            self.assertEqual(evidence['preview'], {'status': 'fail', 'worst_ns': 200_000_001})
            self.assertEqual(evidence['pending_still'], 'not_tested')

    def test_packaged_commit_and_both_digests_required(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            for name in camera.APK_NAMES:
                (directory / name).write_bytes(name.encode())
            provenance = {
                'schema_version': 1, 'built_commit': SHA, 'source_commit': SHA,
                'repository': 'Melvin0070/one-last-cut', 'event': 'push',
                'ref': 'refs/heads/main', 'run_id': '123456', 'run_attempt': '1',
            }
            (directory / 'provenance.json').write_text(json.dumps(provenance))
            sums = ''.join(f'{hashlib.sha256(name.encode()).hexdigest()}  {name}\n' for name in camera.APK_NAMES)
            (directory / 'SHA256SUMS').write_text(sums)
            verified = camera.check_artifact(directory, SHA)
            self.assertEqual(verified['built_commit'], SHA)
            for key, bad in [('repository', 'other/repo'), ('event', 'pull_request'),
                             ('ref', 'refs/heads/topic'), ('run_id', ''), ('run_attempt', 0)]:
                for invalid in [dict(provenance, **{key: bad}), {k: v for k, v in provenance.items() if k != key}]:
                    (directory / 'provenance.json').write_text(json.dumps(invalid))
                    with self.subTest(key=key, value=invalid.get(key)), self.assertRaises(camera.HandsetError):
                        camera.check_artifact(directory, SHA)
            (directory / 'provenance.json').write_text(json.dumps(provenance))
            self.assertEqual(verified['ci_run_id'], '123456')
            self.assertEqual(verified['ci_run_attempt'], '1')
            with self.assertRaises(camera.HandsetError):
                camera.check_artifact(directory, 'b' * 40)
            (directory / 'SHA256SUMS').write_text(sums + sums)
            with self.assertRaises(camera.HandsetError):
                camera.check_artifact(directory, SHA)
            (directory / 'SHA256SUMS').write_text(sums)
            (directory / camera.APK_NAMES[1]).write_bytes(b'not the verified bytes')
            with self.assertRaises(camera.HandsetError):
                camera.check_artifact(directory, SHA)
