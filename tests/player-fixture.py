#!/usr/bin/env python3
"""PC-only Media3 test fixture. Never proxies or contacts the user's media services."""
import argparse
import json
import re
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

parser = argparse.ArgumentParser()
parser.add_argument('folder', type=Path)
parser.add_argument('--trace', action='store_true', help='Log only synthetic fixture paths, ranges and status codes; never headers or query values')
args = parser.parse_args()
folder = args.folder.resolve()
stats = {'mediaRequests': 0, 'badAuthentication': 0, 'credentialQueryRequests': 0, 'forbiddenSubtitles': 0, 'hlsSegments': 0, 'recoverableVideoFailures': 0}
lock = threading.Lock()
fail_retry_video = False

class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def log_request(self, code='-', size='-'):
        if args.trace:
            print(json.dumps({'path': urlsplit(self.path).path, 'range': self.headers.get('Range'), 'status': code}), flush=True)

    def do_POST(self):
        # Synthetic, PC-loopback fixture control only; never forwards to any service.
        global fail_retry_video
        if self.path != '/control/fail-retry-video' or self.headers.get('X-Emby-Token') != 'fixture-viewer':
            self.send_error(403)
            return
        with lock:
            fail_retry_video = True
        self.send_response(204)
        self.send_header('Connection', 'close')
        self.send_header('Content-Length', '0')
        self.end_headers()

    def do_GET(self):
        url = urlsplit(self.path)
        if url.path == '/health':
            with lock:
                body = json.dumps(stats).encode()
            self.send_response(200)
            self.send_header('Content-Length', str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        if not re.fullmatch(r'/jellyfin/[a-zA-Z0-9_.-]+', url.path):
            self.send_error(404)
            return
        with lock:
            stats['mediaRequests'] += 1
            bad_auth = self.headers.get('X-Emby-Token') != 'fixture-viewer'
            bad_query = any(key.lower().replace('_', '').replace('-', '') in
                            ['apikey', 'accesstoken', 'token', 'authorization', 'xembytoken'] for key in parse_qs(url.query))
            stats['badAuthentication'] += int(bad_auth)
            stats['credentialQueryRequests'] += int(bad_query)
        if bad_auth or bad_query:
            self.send_error(401)
            return
        name = url.path.rsplit('/', 1)[1]
        if name == 'retry-video.mp4':
            with lock:
                denied = fail_retry_video
                stats['recoverableVideoFailures'] += int(denied)
            if denied:
                self.send_error(403)
                return
            name = 'video.mp4'
        if name == 'slow.mp4':
            time.sleep(1)
            name = 'video.mp4'
        if name.startswith('forbidden.'):
            if name.endswith('.srt'):
                with lock:
                    stats['forbiddenSubtitles'] += 1
            self.send_error(403)
            return
        if name.endswith('.ts'):
            with lock:
                stats['hlsSegments'] += 1
        if name == 'captions.srt':
            body = b'1\n00:00:00,000 --> 00:00:39,000\nStarfish fixture caption\n'
            content_type = 'application/x-subrip'
        else:
            path = folder / name
            if not path.is_file():
                self.send_error(404)
                return
            body = path.read_bytes()
            content_type = 'application/vnd.apple.mpegurl' if name.endswith('.m3u8') else 'video/mp2t' if name.endswith('.ts') else 'video/mp4'
        length = len(body)
        match = re.fullmatch(r'bytes=(\d+)-(\d*)', self.headers.get('Range', ''))
        if match:
            start = int(match[1])
            end = min(int(match[2]) if match[2] else length - 1, length - 1)
            if start > end:
                self.send_error(416)
                return
            body = body[start:end + 1]
            self.send_response(206)
            self.send_header('Content-Range', f'bytes {start}-{end}/{length}')
        else:
            self.send_response(200)
        self.send_header('Content-Type', content_type)
        # This HTTP/1.0 fixture closes each response. Make that explicit so the
        # no-replay OkHttp transport cannot pool a socket the fixture has closed.
        self.send_header('Connection', 'close')
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        try:
            self.wfile.write(body)
            if args.trace:
                print(json.dumps({'path': url.path, 'written': len(body)}), flush=True)
        except (BrokenPipeError, ConnectionResetError):
            if args.trace:
                print(json.dumps({'path': url.path, 'clientCancelled': True}), flush=True)

server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
(folder / 'port').write_text(str(server.server_port))
server.serve_forever()
