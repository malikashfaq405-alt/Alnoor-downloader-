# Runs on the CI machine while the emulator is up.  usage: sh test/run.sh <case>...
set -e
mkdir -p results media
sh test/media.sh media
python3 test/server.py media > results/server.log 2>&1 &
sleep 2
adb install -r -g app/build/outputs/apk/release/app-x86_64-release.apk
adb install -r -g app/build/outputs/apk/androidTest/release/*.apk
adb shell settings put global hide_error_dialogs 1   # a busy emulator's own "not responding" boxes hide the app
adb logcat -G 16M
adb logcat -c
: > results/cases.txt
for spec in "$@"; do
  c=${spec%%:*}; n=${spec#*:}; [ "$n" = "$spec" ] && n=a
  echo "=== $c $n" | tee -a results/cases.txt
  adb shell am force-stop com.alnoor.downloader
  timeout 600 adb shell am instrument -w -r -e case $c -e run $n \
    com.alnoor.downloader.test/com.alnoor.downloader.Harness 2>&1 | grep -E "INSTRUMENTATION_RESULT|INSTRUMENTATION_CODE|crash|Error" | tee -a results/cases.txt || true
done
curl -s http://127.0.0.1:8000/__log > results/requests.json
adb root > /dev/null && adb wait-for-device
adb pull /sdcard/Android/data/com.alnoor.downloader/files results/files > /dev/null 2>&1 || true
adb logcat -d > results/logcat.txt
python3 test/report.py results media | tee results/report.txt
echo "=== screenshots"
grep "AlnoorShot" results/logcat.txt | sed 's/.*AlnoorShot: //' || true
echo "=== end of screenshots"
echo "=== app timing and crashes"
grep -E "AlnoorTiming|FATAL EXCEPTION|AndroidRuntime" results/logcat.txt | grep -vE "com.android.commands|RuntimeInit|AndroidRuntime: (Using|Leaving|Shutting|NOTE|Calling)" | head -200 || true
echo "=== server: drops and resumed ranges"
python3 - <<'P'
import json
log = json.load(open('results/requests.json'))
print('dropped transfers:', sum(1 for e in log if 'dropped' in e))
for e in log:
    if e.get('path', '').startswith('/slow/') and e.get('range') not in (None, 'bytes=0-'):
        print(e['path'], e['range'])
P
echo "=== summary"
echo "PASSED $(grep -c 'result=PASS' results/cases.txt)"
grep -B3 'result=FAIL' results/cases.txt | grep -E '^===|result=FAIL' | cut -c1-200 || echo "no failed case"
