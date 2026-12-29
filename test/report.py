"""Turns the server log into startup timings and checks the saved files."""
import hashlib, json, os, subprocess, sys

results, media = sys.argv[1], sys.argv[2]
log = json.load(open(results + '/requests.json'))

def timing(mark, hls):
    at = next((i for i, e in enumerate(log) if e.get('mark') == mark), None)
    if at is None:
        return None
    press = log[at]['t']
    end = next((i for i in range(at + 1, len(log)) if 'mark' in log[i]), len(log))
    first = data = None
    total = 0
    for e in log[at + 1:end]:
        if 'method' in e and first is None:
            first = e['t'] - press
        if hls:
            if data is None and e.get('method') == 'GET' and e['path'].endswith('.ts'):
                data = e['t'] - press
        elif 'sent' in e:
            total += e['n']
            if data is None and total >= 2000000:
                data = e['t'] - press
    # Every request for this download, including those made before the button was pressed.
    begin = max([i for i in range(at) if 'mark' in log[i]], default=-1)
    reqs = [e for e in log[begin + 1:end] if 'method' in e and not e['path'].endswith('.ts')]
    return first, data, len(reqs)

names = sorted({e['mark'] for e in log if 'mark' in e and e['mark'].startswith('time_')})
print('%-22s %14s %14s %9s' % ('case', 'first request', 'data flowing', 'requests'))
for n in names:
    first, data, count = timing(n, 'hls' in n)
    f = lambda v: '-' if v is None else '%.2fs' % v
    print('%-22s %14s %14s %9d' % (n, f(first), f(data), count))

files = results + '/files'
if os.path.isdir(files):
    want = hashlib.sha256(open(media + '/big.mp4', 'rb').read()).hexdigest()
    for f in sorted(os.listdir(files)):
        p = os.path.join(files, f)
        if not os.path.isfile(p):
            continue
        same = hashlib.sha256(open(p, 'rb').read()).hexdigest() == want
        probe = subprocess.run(['ffprobe', '-v', 'error', '-show_entries',
                                'stream=codec_type,codec_name,width,height,duration:format=format_name,duration',
                                '-of', 'compact=nk=0:p=0', p], capture_output=True, text=True).stdout.split('\n')
        print(f, os.path.getsize(p), 'IDENTICAL-TO-SOURCE' if same else '', ' | '.join(x for x in probe if x))
