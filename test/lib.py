"""Small helpers for the quality runs on the CI emulator."""
import glob, re, subprocess, time, urllib.request

APP = 'com.alnoor.downloader'

def run(*command, timeout=900):
    try:
        return subprocess.run(command, capture_output=True, text=True, errors='replace', timeout=timeout).stdout
    except subprocess.TimeoutExpired:
        print('timed out: ' + ' '.join(command)[:200], flush=True)
        return ''

def sh(command, timeout=900):
    return run('adb', 'shell', command, timeout=timeout).strip()

def server(media):
    p = subprocess.Popen(['python3', 'test/server.py', media])
    time.sleep(2)
    return p

def get(path):
    return urllib.request.urlopen('http://127.0.0.1:8000' + path).read()

def install(root):
    sh('am force-stop ' + APP)
    run('adb', 'uninstall', APP + '.test')
    run('adb', 'uninstall', APP)
    for apk in (root + 'app/build/outputs/apk/release/app-x86_64-release.apk',
                glob.glob(root + 'app/build/outputs/apk/androidTest/release/*.apk')[0]):
        out = run('adb', 'install', '-r', '-g', apk)
        assert 'Success' in out, out

def case(name, tag='a', timeout=900):
    """Runs one case of the in-app harness and returns what it reported."""
    sh('am force-stop ' + APP)
    out = sh('am instrument -w -r -e case %s -e run %s %s.test/%s.Harness' % (name, tag, APP, APP), timeout)
    values = dict(re.findall(r'INSTRUMENTATION_RESULT: (\w+)=(.*)', out))
    if 'result' not in values:
        values['result'] = 'FAIL no result: ' + out[-300:]
    print('=== %s %s: %s' % (name, tag, values), flush=True)
    return values

def tap(words):
    """Presses the first thing whose text starts with one of the given words ("a|b")."""
    for _ in range(40):
        sh('uiautomator dump /sdcard/ui.xml >/dev/null 2>&1')
        m = re.search(r'text="(?:%s)[^"]*"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % words,
                      sh('cat /sdcard/ui.xml'))
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            sh('input tap %d %d' % ((x1 + x2) // 2, (y1 + y2) // 2))
            return
        time.sleep(1)
    raise AssertionError('not on screen: ' + words)
