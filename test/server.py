"""Test server for the emulator runs: range / no-range / broken / slow files, HLS and a live stream."""
import hashlib, json, os, re, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

ROOT = sys.argv[1]
LOG = []
LOCK = threading.Lock()
DROPPED = {}
LIVE = {}
FLAKY = {}

def note(**kw):
    kw['t'] = time.time()
    with LOCK:
        LOG.append(kw)

class H(BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'

    def log_message(self, *a):
        pass

    def do_HEAD(self):
        self.serve(False)

    def do_GET(self):
        self.serve(True)

    def reply(self, code, body, ctype='text/plain'):
        self.send_response(code)
        self.send_header('Content-Type', ctype)
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        if self.command == 'GET':
            self.wfile.write(body)

    def serve(self, body):
        u = urlparse(self.path)
        q = parse_qs(u.query)
        if u.path == '/__mark':
            note(mark=q['name'][0])
            return self.reply(200, b'ok')
        if u.path == '/__log':
            with LOCK:
                return self.reply(200, json.dumps(LOG).encode(), 'application/json')
        if u.path == '/__sha':
            h = hashlib.sha256()
            with open(os.path.join(ROOT, os.path.basename(q['f'][0])), 'rb') as f:
                for chunk in iter(lambda: f.read(1 << 20), b''):
                    h.update(chunk)
            return self.reply(200, h.hexdigest().encode())
        parts = u.path.strip('/').split('/')
        kind, rel = parts[0], '/'.join(parts[1:])
        note(method=self.command, path=u.path, range=self.headers.get('Range'))
        if kind == 'live':
            return self.live(rel)
        # "cookie": only for a browser session that has the right cookie.
        if kind == 'cookie' and 'token=s3cret' not in (self.headers.get('Cookie') or ''):
            note(refused=u.path)
            return self.reply(403, b'no session')
        # "flaky": busy for the first two requests of each link.
        if kind == 'flaky':
            with LOCK:
                FLAKY[self.path] = FLAKY.get(self.path, 0) + 1
                seen = FLAKY[self.path]
            if seen <= 2:
                note(busy=self.path)
                return self.reply(503, b'busy')
        path = os.path.join(ROOT, rel)
        if not os.path.isfile(path):
            return self.reply(404, b'missing')
        size = os.path.getsize(path)
        start, end = 0, size - 1
        ranged = False
        m = re.match(r'bytes=(\d+)-(\d*)', self.headers.get('Range') or '')
        if m and kind != 'norange':
            ranged = True
            start = int(m.group(1))
            if m.group(2):
                end = min(int(m.group(2)), size - 1)
            if start >= size:
                return self.reply(416, b'')
        self.send_response(206 if ranged else 200)
        ctype = {'.mp4': 'video/mp4', '.m3u8': 'application/vnd.apple.mpegurl', '.ts': 'video/mp2t',
                 '.html': 'text/html'}.get(os.path.splitext(path)[1], 'application/octet-stream')
        self.send_header('Content-Type', ctype)
        self.send_header('Content-Length', str(end - start + 1))
        if kind != 'norange':
            self.send_header('Accept-Ranges', 'bytes')
            self.send_header('ETag', '"%d"' % size)
        if ranged:
            self.send_header('Content-Range', 'bytes %d-%d/%d' % (start, end, size))
        self.end_headers()
        if not body:
            return
        left = end - start + 1
        sent = 0
        with open(path, 'rb') as f:
            f.seek(start)
            while left:
                chunk = f.read(min(65536, left))
                # "drop": the first few larger transfers of a file are cut off part way.
                # Video pieces are small, so they are cut earlier.
                least, after = (200000, 100000) if rel.endswith('.ts') else (1000000, 700000)
                if kind == 'drop' and left > least and sent > after and DROPPED.get(rel, 0) < (1 if rel.endswith('.ts') else 3):
                    DROPPED[rel] = DROPPED.get(rel, 0) + 1
                    note(dropped=rel)
                    self.close_connection = True
                    self.connection.shutdown(2)
                    return
                try:
                    self.wfile.write(chunk)
                except OSError:
                    self.close_connection = True
                    return
                left -= len(chunk)
                sent += len(chunk)
                note(sent=u.path, n=len(chunk))
                if kind == 'slow':
                    time.sleep(0.25)
                elif kind == 'crawl':
                    time.sleep(1.0)

    def live(self, rel):
        """A live playlist that grows by one 2-second segment every 2 seconds."""
        if rel.endswith('.m3u8'):
            start = LIVE.setdefault(rel, time.time())
            total = len([f for f in os.listdir(os.path.join(ROOT, 'liveseg')) if f.endswith('.ts')])
            newest = min(int((time.time() - start) / 2) + 3, total)
            first = max(0, newest - 3)
            lines = ['#EXTM3U', '#EXT-X-VERSION:3', '#EXT-X-TARGETDURATION:2', '#EXT-X-MEDIA-SEQUENCE:%d' % first]
            for i in range(first, newest):
                lines += ['#EXTINF:2.0,', '/file/liveseg/s%03d.ts' % i]
            return self.reply(200, ('\n'.join(lines) + '\n').encode(), 'application/vnd.apple.mpegurl')
        return self.reply(404, b'missing')

ThreadingHTTPServer(('0.0.0.0', 8000), H).serve_forever()
