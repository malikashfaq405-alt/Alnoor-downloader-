"""New version only. usage: robust.py <media> cases|monkey|screen-<name>"""
import os, re, sys, time
from lib import *

media, part = sys.argv[1], sys.argv[2]
web = server(media)
failed = []
install('')
if case('warm', 'r')['result'] != 'PASS':
    failed.append('warm')

if part == 'cases':
    for name in ('bulk',) if os.environ.get('ONLY_BULK') else ('botstop', 'bulk', 'speed', 'multi', 'samename', 'retry', 'files', 'large'):
        if case(name, 'r', 1200)['result'] != 'PASS':
            failed.append(name)
elif part == 'monkey':
    run('adb', 'logcat', '-c')
    for seed in (7, 4242):
        sh('am force-stop ' + APP)
        out = sh('monkey -p %s -s %d --throttle 80 --pct-syskeys 0 --pct-appswitch 3 '
                 '--monitor-native-crashes -v 5000' % (APP, seed), 1500)
        bad = [l for l in out.splitlines() if re.search(r'CRASH|NOT RESPONDING|aborted', l)]
        done = re.search(r'Events injected: (\d+)', out)
        print('=== monkey seed %d: events %s, problems %d' % (seed, done and done.group(1), len(bad)))
        print('\n'.join(out.splitlines()[-30:] if bad else []))
        if bad or not done:
            failed.append('monkey %d' % seed)
    print('=== crashes in the log')
    log = run('adb', 'logcat', '-d')
    print('\n'.join(l for l in log.splitlines()
                    if re.search(r'FATAL EXCEPTION|AndroidRuntime.*(Exception|at )|ANR in', l))[-6000:])
else:
    name = part.split('-', 1)[1]
    if name == 'bigfont':
        sh('settings put system font_scale 1.3')
        time.sleep(3)
    print('=== screen', name, sh('wm size'), sh('wm density'), sh('settings get system font_scale'))
    run('adb', 'logcat', '-c')
    if case('ui', name)['result'] != 'PASS':
        failed.append('ui on ' + name)
    print(run('adb', 'logcat', '-d', '-s', 'AlnoorTiming'))
    for line in run('adb', 'logcat', '-d', '-s', 'AlnoorShot').splitlines():
        if 'AlnoorShot: ' in line:
            print('AlnoorShot: %s_%s' % (name, line.split('AlnoorShot: ')[1]))
web.kill()
print('ROBUST', part, 'failures:', failed)
sys.exit(1 if failed else 0)
