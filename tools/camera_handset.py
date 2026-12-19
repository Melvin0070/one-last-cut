#!/usr/bin/env python3
"""Run the One Last Cut debug camera diagnostic on an explicitly selected handset."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys

APK_NAMES = ('app-debug.apk', 'app-debug-androidTest.apk')
RUNNER = 'com.onelastcut.app.test/com.onelastcut.app.DebugPreviewInstrumentation'
TRIGGERS = ('exit', 'pause')
LIMIT_NS = 200_000_000
DEADLINE_NS = 5_000_000_000
KEYS = {'olc_sample_status', 'olc_trigger', 'olc_workload', 'olc_elapsed_ns', 'olc_reason'}


class HandsetError(ValueError):
    """Failure before collecting trustworthy handset evidence."""


def check_artifact(directory, commit):
    if not re.fullmatch(r'[a-f0-9]{40}', commit):
        raise HandsetError('Provide the exact 40-character main commit SHA.')
    provenance = json.loads((directory / 'provenance.json').read_text(encoding='utf-8'))
    if (not isinstance(provenance, dict) or type(provenance.get('schema_version')) is not int
            or provenance['schema_version'] != 1
            or provenance.get('built_commit') != commit or provenance.get('source_commit') != commit
            or provenance.get('repository') != 'Melvin0070/one-last-cut'
            or provenance.get('event') != 'push' or provenance.get('ref') != 'refs/heads/main'
            or any(not isinstance(provenance.get(key), str) or not re.fullmatch(r'[1-9][0-9]{0,19}', provenance[key])
                   for key in ('run_id', 'run_attempt'))):
        raise HandsetError('Artifact must be built from the exact main commit, not a PR merge preview.')
    recorded = {}
    for line in (directory / 'SHA256SUMS').read_text(encoding='utf-8').splitlines():
        entry = re.fullmatch(r'([a-f0-9]{64}) [ *](app-debug(?:-androidTest)?\.apk)', line)
        if not entry or entry[2] in recorded:
            raise HandsetError('Malformed or duplicate APK checksum.')
        recorded[entry[2]] = entry[1]
    if set(recorded) != set(APK_NAMES):
        raise HandsetError('Both matching APKs must have checksums.')
    for name in APK_NAMES:
        digest = hashlib.sha256()
        with (directory / name).open('rb') as apk:
            for block in iter(lambda: apk.read(1024 * 1024), b''):
                digest.update(block)
        if digest.hexdigest() != recorded[name]:
            raise HandsetError(f'Checksum mismatch for {name}.')
    return {'built_commit': commit, 'apk_sha256': recorded,
            'ci_run_id': provenance['run_id'], 'ci_run_attempt': provenance['run_attempt']}


def device_info(adb, serial):
    if not serial or serial.startswith(('emulator-', '-')) or any(ch.isspace() for ch in serial):
        raise HandsetError('Select a physical handset explicitly with --serial.')
    if adb('get-state') != 'device':
        raise HandsetError('Selected handset is not ready in ADB.')
    qemu = adb('shell', 'getprop', 'ro.kernel.qemu')
    boot_qemu = adb('shell', 'getprop', 'ro.boot.qemu')
    if qemu not in ('', '0') or boot_qemu not in ('', '0'):
        raise HandsetError('Virtual Android devices cannot provide handset evidence.')
    model = adb('shell', 'getprop', 'ro.product.model')
    sdk = adb('shell', 'getprop', 'ro.build.version.sdk')
    if not model or not re.fullmatch(r'[0-9]{2,3}', sdk):
        raise HandsetError('Missing handset model or Android API evidence.')
    return {'model': model, 'sdk': int(sdk)}


def sample(output, trigger):
    def missing(reason):
        return {'trigger': trigger, 'workload': 'preview', 'status': 'inconclusive', 'reason': reason}

    fields = {}
    codes = []
    for line in output.splitlines():
        if line.startswith(('INSTRUMENTATION_FAILED:', 'INSTRUMENTATION_ABORTED:')) or (codes and line.strip()):
            return missing('invalid_instrumentation_result')
        if line.startswith('INSTRUMENTATION_CODE: '):
            codes.append(line.removeprefix('INSTRUMENTATION_CODE: '))
        if line.startswith('INSTRUMENTATION_RESULT: '):
            name, separator, value = line.removeprefix('INSTRUMENTATION_RESULT: ').partition('=')
            if name in KEYS:
                if not separator or name in fields:
                    return missing('invalid_instrumentation_result')
                fields[name] = value
    if (fields.get('olc_trigger') != trigger or fields.get('olc_workload') != 'preview'
            or len(codes) != 1):
        return missing('invalid_instrumentation_result')
    reason = fields.get('olc_reason', '')
    if fields.get('olc_sample_status') == 'inconclusive' and 'olc_elapsed_ns' not in fields:
        # With a matching trigger, only a runner timeout finishes with RESULT_CANCELED.
        expected_code = '0' if reason == 'runner_timeout' else '-1'
        if codes == [expected_code] and re.fullmatch(r'[a-z][a-z0-9_]{0,63}', reason):
            return missing(reason)
    elapsed = fields.get('olc_elapsed_ns', '')
    if (codes != ['-1'] or fields.get('olc_sample_status') != 'sample' or 'olc_reason' in fields
            or not re.fullmatch(r'[1-9][0-9]{0,9}', elapsed) or int(elapsed) > DEADLINE_NS):
        return missing('invalid_instrumentation_result')
    ns = int(elapsed)
    return {'trigger': trigger, 'workload': 'preview', 'elapsed_ns': ns,
            'status': 'pass' if ns <= LIMIT_NS else 'fail'}


def summarize(trials):
    results = [trial['status'] for trial in trials]
    status = 'fail' if 'fail' in results else 'pass' if results and all(s == 'pass' for s in results) else 'incomplete'
    return {'status': status, 'worst_ns': max((t['elapsed_ns'] for t in trials if 'elapsed_ns' in t), default=None)}


def run(args):
    artifact = check_artifact(args.artifact, args.commit)

    def adb(*values, timeout=20):
        # Do not include the ADB serial or unrestricted output in the shared evidence file.
        try:
            result = subprocess.run([args.adb, '-s', args.serial, *values], capture_output=True,
                                    text=True, errors='replace', timeout=timeout)
        except subprocess.TimeoutExpired as exc:
            raise HandsetError(f'ADB {values[0]} timed out.') from exc
        if result.returncode:
            raise HandsetError(f'ADB {values[0]} failed (exit {result.returncode}).')
        return result.stdout.strip()

    handset = device_info(adb, args.serial)
    # Reserve the output path before touching the device. Never overwrite prior measurements.
    with args.output.open('x', encoding='utf-8') as output:
        trials = []
        try:
            for name in APK_NAMES:
                flags = ('-r', '-t') if name == 'app-debug-androidTest.apk' else ('-r',)
                response = adb('install', *flags, str((args.artifact / name).resolve()), timeout=180)
                if not response.splitlines() or response.splitlines()[-1] != 'Success':
                    raise HandsetError(f'Install did not confirm success for {name}.')
            for trigger in TRIGGERS:
                for number in range(1, args.trials + 1):
                    step = ('tap Exit (or use Back)' if trigger == 'exit'
                            else 'press Home, wait at least five seconds, resume via Recents, then tap Exit')
                    print(f'{trigger} {number}/{args.trials}: start the preview, wait for Camera OPEN, then {step}.',
                          file=sys.stderr, flush=True)
                    try:
                        text = adb('shell', 'am', 'instrument', '-w', '-r', '-e', 'olc_trigger', trigger,
                                   RUNNER, timeout=330)
                    except HandsetError:
                        trials.append({'trigger': trigger, 'workload': 'preview', 'status': 'inconclusive',
                                       'reason': 'adb_instrumentation_failed'})
                        raise
                    trials.append(sample(text, trigger))
        finally:
            evidence = {
                'schema_version': 1, **artifact, 'handset': handset,
                'limit_ns': LIMIT_NS, 'planned_per_trigger': args.trials, 'trials': trials,
                'preview': summarize(trials), 'pending_still': 'not_tested',
            }
            if evidence['preview']['status'] == 'pass' and len(trials) != len(TRIGGERS) * args.trials:
                evidence['preview']['status'] = 'incomplete'
            json.dump(evidence, output, indent=2)
            output.write('\n')
    print(f"Preview result: {evidence['preview']['status']}. Pending still: not tested. Evidence: {args.output}")
    return {'pass': 0, 'fail': 1, 'incomplete': 2}[evidence['preview']['status']]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--artifact', required=True, type=Path, help='Extracted trusted main CI artifact directory')
    parser.add_argument('--commit', required=True, help='Exact main SHA visible on the successful run')
    parser.add_argument('--serial', required=True, help='ADB serial of a dedicated physical handset')
    parser.add_argument('--adb', default='adb', help='Path to Android SDK adb')
    parser.add_argument('--trials', type=int, default=5, choices=range(1, 21), metavar='1–20')
    parser.add_argument('--output', required=True, type=Path, help='New JSON file, never overwritten')
    try:
        return run(parser.parse_args())
    except (OSError, ValueError) as exc:
        print(f'Handset evidence not complete: {exc}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
