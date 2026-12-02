#!/usr/bin/env python3
"""PC/AVD debug baseline. Uses only dev.starfish.tv.benchmark and a loopback fixture."""
import argparse
import collections
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import statistics
import struct
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs
import zlib

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = 'dev.starfish.tv.benchmark'
COMPONENT = PACKAGE + '/dev.starfish.tv.MainActivity'


def percentile(values, p):
    ordered = sorted(values)
    return ordered[max(0, int(len(ordered) * p + .999999) - 1)] if ordered else None


def distribution(values):
    return dict(n=len(values), median=statistics.median(values) if values else None,
                p95=percentile(values, .95), minimum=min(values) if values else None,
                maximum=max(values) if values else None)


def fixture_png():
    def chunk(kind, data):
        return struct.pack('!I', len(data)) + kind + data + struct.pack('!I', zlib.crc32(kind + data))
    pixels = b''.join(b'\x00' + bytes([30 + y // 3, 50, 85]) * 320 for y in range(180))
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('!2I5B', 320, 180, 8, 2, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(pixels)) + chunk(b'IEND', b'')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', default='emulator-5554')
    parser.add_argument('--runs', type=int, default=10)
    parser.add_argument('--output', default='artifacts/benchmark/run')
    args = parser.parse_args()
    if args.runs < 5:
        parser.error('Use at least five measured runs.')
    out = ROOT / args.output
    out.mkdir(parents=True, exist_ok=False)
    adb = str(Path(os.environ.get('ANDROID_HOME', Path.home() / 'Android/Sdk')) / 'platform-tools/adb')

    def command(argv, timeout=40, binary=False):
        return subprocess.check_output(argv, timeout=timeout, text=not binary, stderr=subprocess.STDOUT)

    def device(*argv, **kwargs):
        return command([adb, '-s', args.serial, *argv], **kwargs)

    assert args.serial.startswith('emulator-'), 'Only an emulator is allowed'
    assert device('shell', 'getprop', 'ro.boot.qemu.avd_name').strip() == 'finesse-tv', 'Wrong AVD'
    assert device('shell', 'getprop', 'sys.boot_completed').strip() == '1', 'AVD is not booted'
    apk = ROOT / 'apps/tv/build/outputs/apk/benchmark/tv-benchmark.apk'
    test_apk = ROOT / 'apps/tv/build/outputs/apk/androidTest/benchmark/tv-benchmark-androidTest.apk'
    counts = collections.Counter()
    request_log = []
    lock = threading.Lock()
    artwork = fixture_png()
    items = [dict(Id=f'fixture-{i:02d}', Name=f'Benchmark movie {i:02d}', Type='Movie',
                  Overview='Synthetic local benchmark title. No real library or service access.',
                  ProductionYear=2025, RunTimeTicks=72000000000,
                  ImageTags={'Primary': 'fixture-v1'}, BackdropImageTags=['fixture-v1'],
                  UserData={'PlaybackPositionTicks': 6000000000 if i < 8 else 0}) for i in range(40)]

    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, *unused):
            pass

        def do_GET(self):
            url = urlparse(self.path)
            params = parse_qs(url.query)
            status = 200
            if '/Images/' in url.path:
                body, kind = artwork, 'image/png'
            elif url.path == '/Items' or url.path == '/UserItems/Resume':
                subset = items[:8] if url.path.endswith('/Resume') else items[:12] if 'Filters' in params else items
                body, kind = json.dumps({'Items': subset, 'TotalRecordCount': len(subset)}).encode(), 'application/json'
            else:
                status, body, kind = 404, b'{}', 'application/json'
            with lock:
                counts['requests'] += 1
                counts['response_body_bytes'] += len(body)
                counts['artwork_requests' if kind == 'image/png' else 'metadata_requests'] += 1
                counts['unexpected_routes'] += status != 200
                request_log.append(dict(at=time.monotonic(), path=url.path, status=status, bytes=len(body)))
            self.send_response(status)
            self.send_header('Content-Type', kind)
            self.send_header('Content-Length', str(len(body)))
            self.send_header('Cache-Control', 'public, max-age=3600' if kind == 'image/png' else 'no-store')
            self.end_headers()
            self.wfile.write(body)

    class FixtureServer(ThreadingHTTPServer):
        request_queue_size = 128

    server = FixtureServer(('127.0.0.1', 0), Handler)
    server.daemon_threads = True
    threading.Thread(target=server.serve_forever, daemon=True).start()
    port = server.server_port
    reverse = False
    tracing = False
    try:
        device('install', '-r', str(apk), timeout=90)
        device('install', '-r', str(test_apk), timeout=90)
        # Only this disposable package is reset; normal Starfish data is untouched.
        assert 'Success' in device('shell', 'pm', 'clear', PACKAGE)
        device('reverse', f'tcp:{port}', f'tcp:{port}')
        reverse = True
        setup = device('shell', 'am', 'instrument', '-w', '-r', '-e', 'fixtureOrigin', f'http://127.0.0.1:{port}',
                       '-e', 'class', 'dev.starfish.tv.BenchmarkSetupTest',
                       PACKAGE + '.test/androidx.test.runner.AndroidJUnitRunner', timeout=90)
        (out / 'setup.txt').write_text(setup)
        assert 'OK (1 test)' in setup, setup

        def launch():
            result = device('shell', 'am', 'start', '-W', '-n', COMPONENT)
            assert 'Status: ok' in result, result
            return result

        # Populate disk cache and allow three unmeasured process starts for compilation/cache warmup.
        for _ in range(3):
            device('shell', 'am', 'force-stop', PACKAGE)
            launch()
            time.sleep(2)
        device('shell', 'uiautomator', 'dump', '/sdcard/starfish-benchmark.xml')
        hierarchy = device('shell', 'cat', '/sdcard/starfish-benchmark.xml')
        (out / 'home.xml').write_text(hierarchy)
        assert 'Benchmark movie' in hierarchy, 'Fixture content did not render'
        assert 'could not be refreshed' not in hierarchy, 'Fixture refresh failed'
        (out / 'home.png').write_bytes(device('exec-out', 'screencap', '-p', binary=True))
        cold, foreground = [], []
        for i in range(args.runs):
            device('shell', 'am', 'force-stop', PACKAGE)
            result = launch()
            (out / f'cold-{i:02d}.txt').write_text(result)
            cold.append(int(re.search(r'TotalTime: (\d+)', result)[1]))
            time.sleep(1)
            print(f'cold {i + 1}/{args.runs}: {cold[-1]} ms', flush=True)
        for i in range(args.runs):
            device('shell', 'input', 'keyevent', 'KEYCODE_HOME')
            time.sleep(.5)
            result = launch()
            (out / f'foreground-{i:02d}.txt').write_text(result)
            foreground.append(int(re.search(r'WaitTime: (\d+)', result)[1]))
            time.sleep(.5)
        device('shell', 'input', 'keyevent', 'KEYCODE_DPAD_DOWN')
        time.sleep(1)
        device('shell', 'dumpsys', 'gfxinfo', PACKAGE, 'reset')
        before = dict(counts)
        # Inject from one device shell to avoid one adb process per key. No activation/playback.
        keys = ['22'] * 30 + ['21'] * 30
        sequence = ['20'] + keys + ['20'] + keys
        workload = '\n'.join(f'input keyevent {key}\nsleep 0.12' for key in sequence)
        device('shell', workload, timeout=90)
        time.sleep(1)
        gfx = device('shell', 'dumpsys', 'gfxinfo', PACKAGE, 'framestats')
        (out / 'gfxinfo.txt').write_text(gfx)
        memory = device('shell', 'dumpsys', 'meminfo', PACKAGE)
        (out / 'meminfo.txt').write_text(memory)
        (out / 'scrolled.png').write_bytes(device('exec-out', 'screencap', '-p', binary=True))
        (out / 'requests.json').write_text(json.dumps(request_log, indent=2))
        scroll_counts = {k: counts[k] - before.get(k, 0) for k in counts}
        device('shell', 'uiautomator', 'dump', '/sdcard/starfish-benchmark.xml')
        scrolled_xml = device('shell', 'cat', '/sdcard/starfish-benchmark.xml')
        (out / 'scrolled.xml').write_text(scrolled_xml)
        assert 'could not be refreshed' not in scrolled_xml, 'Fixture refresh failed during workload'
        # Trace a separate, shorter pass; tracing overhead is excluded from the measured pass.
        device('shell', 'atrace', '--async_start', '-b', '16384', 'gfx', 'view', 'sched', 'freq', 'am', 'wm', 'dalvik')
        tracing = True
        device('shell', '\n'.join(f'input keyevent {key}\nsleep 0.12' for key in ['22'] * 10 + ['21'] * 10), timeout=40)
        (out / 'scroll-trace.atrace').write_bytes(device('exec-out', 'atrace', '--async_stop', binary=True))
        tracing = False
        frames = []
        columns = None
        for line in gfx.splitlines():
            if line.startswith('Flags,'):
                columns = line.split(',')
            elif columns and re.match(r'^\d+,', line):
                row = dict(zip(columns, line.split(',')))
                start, end = int(row['IntendedVsync']), int(row['FrameCompleted'])
                if row['Flags'] == '0' and end > start and end < 2**63 - 1:
                    frames.append((end - start) / 1e6)
        assert frames, 'No valid rendered frames captured'
        assert counts['unexpected_routes'] == 0, 'Fixture contract mismatch'
        device_meta = {key: device('shell', 'getprop', key).strip() for key in
                       ['ro.build.fingerprint', 'ro.product.cpu.abi', 'ro.boot.qemu.avd_name']}
        result = dict(schema=1, timestamp=time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
                      build='debug-derived benchmark variant, unminified, debuggable, no baseline profile',
                      apk_sha256=hashlib.sha256(apk.read_bytes()).hexdigest(),
                      git_head=command(['git', '-C', str(ROOT), 'rev-parse', 'HEAD']).strip(),
                      tracked_diff_sha256=hashlib.sha256(command(['git', '-C', str(ROOT), 'diff'], binary=True)).hexdigest(),
                      host=dict(platform=platform.platform(), cpu=command(['lscpu']), load=os.getloadavg()),
                      device=device_meta, screen=device('shell', 'wm', 'size') + device('shell', 'wm', 'density'),
                      corpus='40 movies, 8 resume, 12 favorites; synthetic 320x180 PNG; loopback HTTP via adb reverse, no delay',
                      process_cold_first_frame_ms=distribution(cold), cold_samples_ms=cold,
                      hot_foreground_am_wait_ms=distribution(foreground), foreground_samples_ms=foreground,
                      gfx_summary={label: float(re.search(r'^' + re.escape(label) + r': ([0-9.]+)', gfx, re.M)[1])
                                   for label in ['Total frames rendered', 'Janky frames', '50th percentile', '95th percentile', '99th percentile', 'Number High input latency', 'Number Frame deadline missed']},
                      memory_pss_kib={label: int(re.search(re.escape(label) + r':\s+(\d+)', memory)[1])
                                      for label in ['TOTAL PSS', 'Java Heap', 'Native Heap']},
                      recent_frame_duration_ms=distribution(frames), frame_samples_ms=frames,
                      frames_over_16_67ms=sum(x > 16.67 for x in frames),
                      scroll_key_events=len(sequence), requests=dict(counts),
                      scroll_requests=scroll_counts,
                      limits=['Process cold with warm filesystem/metadata/artwork caches; not first install.',
                              'am TotalTime measures activity launch, not first useful content.',
                              'Foreground WaitTime includes ActivityManager work; not input-to-focus latency.',
                              'gfx_summary covers the entire scroll; recent_frame samples cover only the Android ring buffer tail.',
                              'Debug emulator baseline, not release/physical TV or playback performance.'])
        (out / 'results.json').write_text(json.dumps(result, indent=2))
        print(json.dumps({k: result[k] for k in ['process_cold_first_frame_ms', 'hot_foreground_am_wait_ms', 'gfx_summary', 'memory_pss_kib', 'scroll_requests']}, indent=2))
    finally:
        if tracing:
            device('shell', 'atrace', '--async_stop')
        device('shell', 'am', 'force-stop', PACKAGE)
        if reverse:
            device('reverse', '--remove', f'tcp:{port}')
        server.shutdown()
        server.server_close()


if __name__ == '__main__':
    main()
