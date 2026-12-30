"""New version only: heavy cases, other screen sizes and fonts, and random tapping."""
import re, subprocess, sys, time
from lib import *

media = sys.argv[1]
web = server(media)
failed = []
install('')
if case('warm', 'r')['result'] != 'PASS':
    failed.append('warm')
for name in ('multi', 'retry', 'files', 'large'):
    if case(name, 'r', 1200)['result'] != 'PASS':
        failed.append(name)

for name, size, density, font in (('small', '720x1280', 360, 1.0), ('bigfont', '1080x2340', 440, 1.3),
                                  ('tablet', '1600x2560', 320, 1.0)):
    sh('wm size %s; wm density %d; settings put system font_scale %s' % (size, density, font))
    time.sleep(3)
    run('adb', 'logcat', '-c')
    if case('ui', name)['result'] != 'PASS':
        failed.append('ui on ' + name)
    for line in run('adb', 'logcat', '-d', '-s', 'AlnoorShot').splitlines():
        if 'AlnoorShot: ' in line:
            print('AlnoorShot: %s_%s' % (name, line.split('AlnoorShot: ')[1]))
sh('wm size reset; wm density reset; settings put system font_scale 1.0')

install('')
run('adb', 'logcat', '-c')
for seed in (7, 4242):
    sh('am force-stop ' + APP)
    out = sh('monkey -p %s -s %d --throttle 80 --pct-syskeys 0 --pct-appswitch 3 '
             '--monitor-native-crashes -v 6000' % (APP, seed), 1500)
    bad = [l for l in out.splitlines() if re.search(r'CRASH|NOT RESPONDING|aborted', l)]
    done = re.search(r'Events injected: (\d+)', out)
    print('=== monkey seed %d: events %s, problems %d' % (seed, done and done.group(1), len(bad)))
    print('\n'.join(out.splitlines()[-25:] if bad else bad))
    if bad:
        failed.append('monkey %d' % seed)
print('=== crashes in the log')
log = run('adb', 'logcat', '-d')
print('\n'.join(l for l in log.splitlines() if re.search(r'FATAL EXCEPTION|AndroidRuntime.*(Exception|at )|ANR in', l))[-6000:])
web.kill()
print('ROBUST failures:', failed)
sys.exit(1 if failed else 0)
