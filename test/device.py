"""Behaviour that cannot be tested from inside the app: screen off, network loss, the process being killed.
Drives the installed release build from outside with adb, the way a person and Android would."""
import hashlib, re, subprocess, sys, time

APP = 'com.alnoor.downloader'
SERVER = 'http://10.0.2.2:8000'
media = sys.argv[1]
want = hashlib.sha256(open(media + '/big.mp4', 'rb').read()).hexdigest()
failed = []

def sh(command):
    return subprocess.run(['adb', 'shell', command], capture_output=True, text=True, timeout=120).stdout.strip()

def tap(words):
    """Presses the first thing whose text starts with one of the given words ("a|b")."""
    for _ in range(40):
        sh('uiautomator dump /sdcard/ui.xml >/dev/null 2>&1')
        xml = sh('cat /sdcard/ui.xml')
        m = re.search(r'text="(?:%s)[^"]*"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % words, xml)
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            sh('input tap %d %d' % ((x1 + x2) // 2, (y1 + y2) // 2))
            return
        time.sleep(1)
    raise AssertionError('not on screen: ' + words)

def saved():
    out = sh("sha256sum /sdcard/Movies/AlnoorDownloader/*.mp4 2>/dev/null")
    return [line.split()[0] for line in out.splitlines() if line]

def start(tag):
    sh('rm -f /sdcard/Movies/AlnoorDownloader/*')
    sh('am force-stop ' + APP)
    sh('pm clear ' + APP)
    sh('pm grant %s android.permission.POST_NOTIFICATIONS 2>/dev/null' % APP)
    sh("am start -W -n %s/.MainActivity -a android.intent.action.SEND -t text/plain "
       "--es android.intent.extra.TEXT '%s/crawl/big.mp4?c=%s'" % (APP, SERVER, tag))
    tap('720p|Original quality')              # the menu starts on MP3
    time.sleep(1)
    tap('Download Now')
    time.sleep(8)

def finish(seconds=240):
    for _ in range(seconds // 5):
        if want in saved():
            return
        time.sleep(5)
    raise AssertionError('the complete file never arrived; files: %s' % saved())

def case(name, body):
    began = time.time()
    try:
        body()
        print('device_%s=ok (%.0fs)' % (name, time.time() - began), flush=True)
    except Exception as e:
        failed.append(name)
        print('device_%s=FAIL %s' % (name, e), flush=True)
        print(sh('ls -lR /sdcard/Movies /sdcard/Download'))
        sh('uiautomator dump /sdcard/ui.xml >/dev/null 2>&1')
        print('on screen:', re.findall(r'text="([^"]+)"', sh('cat /sdcard/ui.xml')))
        print(sh("content query --uri content://media/external/video/media --projection _id:_data:is_pending:owner_package_name"))
        print(sh("dumpsys notification --noredact | grep -E 'android.(title|text)=' | head -20"))
        print(sh("logcat -d | grep -iE 'alnoor|MediaProvider|SQLite|Exception' | tail -60"))
    finally:
        sh('dumpsys deviceidle unforce; dumpsys battery reset; svc wifi enable; svc data enable')
        sh('input keyevent 224; wm dismiss-keyguard')

def screen_off():
    start('screenoff')
    assert want not in saved(), 'finished too early to test anything'
    sh('input keyevent 3')                      # another app in front
    sh('dumpsys battery unplug; input keyevent 223; dumpsys deviceidle enable; dumpsys deviceidle force-idle')
    state = sh('dumpsys deviceidle get deep')
    assert 'isForeground=true' in sh('dumpsys activity services ' + APP), 'no foreground service'
    finish()
    print('device idle state while downloading:', state)

def network_loss():
    start('network')
    sh('svc wifi disable; svc data disable')
    time.sleep(25)
    assert want not in saved()
    sh('svc wifi enable; svc data enable')
    finish()

def killed():
    start('killed')
    sh('input keyevent 3')
    time.sleep(2)
    before = sh('pidof ' + APP)
    assert before, 'app not running'
    subprocess.run(['adb', 'root'], capture_output=True)
    subprocess.run(['adb', 'wait-for-device'])
    sh('kill -9 ' + before)
    for _ in range(60):
        time.sleep(2)
        now = sh('pidof ' + APP)
        if now and now != before:
            break
    else:
        raise AssertionError('Android did not start the process again within 2 minutes')
    print('process restarted by Android: pid %s -> %s' % (before, now))
    finish()

case('screen_off', screen_off)
case('network_loss', network_loss)
case('process_killed', killed)
print('=== app log')
print(subprocess.run('adb logcat -d | grep -E "FATAL EXCEPTION|AndroidRuntime.*alnoor|ForegroundService.*alnoor|Unable to start service|BackgroundService" | tail -20',
                     shell=True, capture_output=True, text=True).stdout)
sys.exit(1 if failed else 0)
