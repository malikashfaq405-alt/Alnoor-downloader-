# Builds the files the test server hands out.
set -e
D=$1
mkdir -p $D/hls/360 $D/hls/720 $D/liveseg
ffmpeg -loglevel error -y -f lavfi -i testsrc2=size=1280x720:rate=30:duration=30 -f lavfi -i sine=duration=30 \
  -c:v libx264 -preset veryfast -b:v 3200k -minrate 3200k -maxrate 3200k -bufsize 1600k -c:a aac -shortest -movflags +faststart $D/big.mp4
for h in 360 720; do
  w=$((h*16/9))
  ffmpeg -loglevel error -y -i $D/big.mp4 -vf scale=$w:$h -c:v libx264 -preset veryfast -g 60 -c:a aac \
    -hls_time 2 -hls_playlist_type vod -hls_segment_filename $D/hls/$h/s%03d.ts $D/hls/$h/index.m3u8
done
printf '<!doctype html><title>Test video page</title><style>body{background:#fff;color:#000}@media(prefers-color-scheme:dark){body{background:#101214;color:#eee}}</style><meta name=viewport content="width=device-width"><h2>Test video page</h2><video src="big.mp4" autoplay muted loop playsinline controls style="width:100%%"></video>\n' > $D/page.html
printf '<!DOCTYPE html><html><body>This is not a video</body></html>\n' > $D/fake.mp4
# A large file: the same video followed by 400 MB, for size, speed and memory tests.
cp $D/big.mp4 $D/large.mp4
head -c 400000000 /dev/urandom >> $D/large.mp4
mkdir -p $D/dash
ffmpeg -loglevel error -y -i $D/big.mp4 -map 0:v -map 0:a -c copy -f dash -seg_duration 2 -use_template 1 -use_timeline 1 $D/dash/index.mpd
printf '#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=640x360\n360/index.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=3500000,RESOLUTION=1280x720\n720/index.m3u8\n' > $D/hls/master.m3u8
ffmpeg -loglevel error -y -f lavfi -i testsrc2=size=640x360:rate=30:duration=120 -f lavfi -i sine=duration=120 \
  -c:v libx264 -preset veryfast -g 60 -c:a aac -shortest -f segment -segment_time 2 $D/liveseg/s%03d.ts
