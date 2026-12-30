for apk in old new blank blank-nosettheme nosettheme nonav noelevation; do
  adb uninstall com.alnoor.downloader >/dev/null 2>&1
  adb install -r -g /tmp/$apk.apk >/dev/null
  adb shell am start -W -n com.alnoor.downloader/.MainActivity >/dev/null
  sleep 60
  for mode in as-launched; do
    out=""
    for i in 1 2 3 4 5 6 7; do
      adb shell am force-stop com.alnoor.downloader; sleep 3
      if [ $mode = after-a-touch ]; then adb shell input tap 5 1200; sleep 1; fi
      out="$out $(adb shell am start -W -n com.alnoor.downloader/.MainActivity | grep TotalTime | tr -dc 0-9)"
      sleep 3
    done
    echo "START $apk $mode: $out"
  done
done
