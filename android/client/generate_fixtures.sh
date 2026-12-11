#!/usr/bin/env bash
# Generate self-contained synthetic playback fixtures (no external media).
set -euo pipefail
OUT="$1"
mkdir -p "$OUT"
ffmpeg -hide_banner -loglevel error -y \
  -f lavfi -i 'testsrc2=size=640x360:rate=25' \
  -f lavfi -i 'sine=frequency=440:sample_rate=44100' \
  -t 45 -c:v libx264 -profile:v baseline -level 3.0 -pix_fmt yuv420p \
  -g 50 -keyint_min 50 -sc_threshold 0 -c:a aac -b:a 96k -movflags +faststart \
  "$OUT/fixture.mp4"
ffmpeg -hide_banner -loglevel error -y -i "$OUT/fixture.mp4" \
  -c copy -hls_time 4 -hls_list_size 0 -hls_playlist_type vod \
  -hls_segment_filename "$OUT/fixture%03d.ts" "$OUT/fixture.m3u8"
for f in "$OUT/fixture.mp4" "$OUT/fixture.m3u8"; do
  ffprobe -v error -select_streams v:0 -show_entries stream=codec_name,width,height -of csv=p=0 "$f"
done
echo TVX_FIXTURE_MEDIA_OK

# Color plates for local UI captures. Fixture media and titles are synthetic.
colors=(0x672146 0x0b4978 0x19485a 0x5a1e56 0x902d2b 0x8b4d18 0x466641 0x17215a)
for i in "${!colors[@]}"; do
  ffmpeg -hide_banner -loglevel error -y \
    -f lavfi -i "gradients=size=480x320:c0=${colors[i]}:c1=0x10091c:c2=0xa36afd:n=3:type=spiral" \
    -frames:v 1 -threads 1 "$OUT/poster-$((i+1)).png"
done
