"""Old version (before the speed work) against the new one, on the same emulator, in turns."""
import json, re, statistics, sys, time
from lib import *

media = sys.argv[1]
web = server(media)
VERSIONS = (('old', 'base/'), ('new', ''))
CASES = ('time_vdirect_early', 'time_vdirect_late', 'time_vhls_early', 'time_vhls_late')
found = {v: {} for v, _ in VERSIONS}
failed = []

def add(version, key, value):
    found[version].setdefault(key, []).append(value)

def pss():
    m = re.search(r'TOTAL(?: PSS:)?\s+(\d+)', sh('dumpsys meminfo ' + APP))
    return int(m.group(1)) / 1024 if m else None

def usage():
    """CPU % and resident MB of every process of the app, engine helpers included."""
    user = sh("ps -A -o USER,NAME | grep -m1 ' %s$'" % APP).split()
    if not user:
        return None
    cpu = 0.0
    for line in sh('top -b -n 1 -q -o USER,PID,%CPU').splitlines():
        part = line.split()
        if len(part) >= 3 and part[0] == user[0]:
            cpu += float(part[2])
    return cpu

def open_app():
    sh('am start -W -n %s/.MainActivity' % APP)

def large(version, tag):
    link = 'http://10.0.2.2:8000/file/large.mp4?c=' + tag
    sh('rm -f /sdcard/Movies/AlnoorDownloader/*')
    sh('am force-stop ' + APP)
    sh("am start -W -n %s/.MainActivity -a android.intent.action.SEND -t text/plain "
       "--es android.intent.extra.TEXT '%s'" % (APP, link))
    time.sleep(6)
    tap('720p|Original quality')
    get('/__mark?name=large_' + tag)
    tap('Download Now')
    memory, cpu = [], []
    end = time.time() + 600
    while time.time() < end:
        m, c = pss(), usage()
        if m: memory.append(m)
        if c is not None: cpu.append(c)
        if sh('ls /sdcard/Movies/AlnoorDownloader/ 2>/dev/null | grep -c mp4') not in ('', '0'):
            break
        time.sleep(2)
    else:
        failed.append(version + ' large download did not finish')
        print(sh('ls -l /sdcard/Movies/AlnoorDownloader/'))
        sh('uiautomator dump /sdcard/ui.xml >/dev/null 2>&1')
        print('on screen:', re.findall(r'text="([^"]+)"', sh('cat /sdcard/ui.xml')))
        print(sh("logcat -d | grep -iE 'alnoor|UNIQUE|FATAL|space' | tail -30"))
    log = json.loads(get('/__log'))
    start = next(i for i, e in enumerate(log) if e.get('mark') == 'large_' + tag)
    sent = [e for e in log[start:] if e.get('sent') == '/file/large.mp4']
    seconds = sent[-1]['t'] - sent[0]['t']
    add(version, 'large file: network MB/s', sum(e['n'] for e in sent) / 1e6 / seconds)
    add(version, 'large file: peak memory MB', max(memory))
    add(version, 'large file: mean CPU %', statistics.mean(cpu))
    sh('rm -f /sdcard/Movies/AlnoorDownloader/*')

for round_ in range(1, 4):
    for version, root in VERSIONS:
        tag = version[0] + str(round_)
        install(root)
        if case('warm', tag)['result'] != 'PASS':
            failed.append(tag + ' warm')
        for name in CASES:
            if case(name, tag)['result'] != 'PASS':
                failed.append(tag + ' ' + name)
        for _ in range(5):
            sh('am force-stop ' + APP)
            time.sleep(2)
            m = re.search(r'TotalTime: (\d+)', sh('am start -W -n %s/.MainActivity' % APP))
            add(version, 'app cold start ms', int(m.group(1)))
        sh('am force-stop ' + APP)
        open_app()
        time.sleep(15)
        add(version, 'idle memory MB', pss())
        if round_ < 3:
            large(version, tag)

log = json.loads(get('/__log'))
json.dump(log, open('results/requests.json', 'w'))
for version, _ in VERSIONS:
    for name in CASES:
        for round_ in range(1, 4):
            mark = name + version[0] + str(round_)
            at = next((i for i, e in enumerate(log) if e.get('mark') == mark), None)
            if at is None:
                continue
            press, first, data, total = log[at]['t'], None, None, 0
            for e in log[at + 1:]:
                if 'mark' in e:
                    break
                if 'method' in e and first is None:
                    first = e['t'] - press
                if 'hls' in name:
                    if data is None and e.get('method') == 'GET' and e['path'].endswith('.ts'):
                        data = e['t'] - press
                elif 'sent' in e:
                    total += e['n']
                    if data is None and total >= 2000000:
                        data = e['t'] - press
            if first is not None:
                add(version, name + ': first request s', first)
            if data is not None:
                add(version, name + ': data flowing s', data)

print('=== PERF median (min..max) n')
keys = sorted(set(found['old']) | set(found['new']))
for k in keys:
    cells = []
    for v, _ in VERSIONS:
        x = [n for n in found[v].get(k, []) if n is not None]
        cells.append('%s %.2f (%.2f..%.2f) n=%d' % (v, statistics.median(x), min(x), max(x), len(x)) if x else v + ' -')
    print('PERF %-36s | %s' % (k, ' | '.join(cells)))
web.kill()
print('PERF failures:', failed)
sys.exit(1 if failed else 0)
