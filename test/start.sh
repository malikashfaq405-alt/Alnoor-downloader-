adb install -r -g app/build/outputs/apk/release/app-x86_64-release.apk
adb shell am start -W -n com.alnoor.downloader/.MainActivity
sleep 60
for i in 1 2 3; do
  adb shell am force-stop com.alnoor.downloader; sleep 3; adb logcat -c
  adb shell am start -W -n com.alnoor.downloader/.MainActivity
  sleep 6
  adb logcat -d | grep -E "AlnoorStart|Displayed|Choreographer|contention|GC freed" | grep -E "alnoor|Alnoor" 
done
