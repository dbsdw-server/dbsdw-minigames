#!/bin/bash
# Full video, one file per shot, so a run can be resumed and a changed shot redone alone (delete its file). full.sh OUTDIR [--tall]
set -e
cd "$(dirname "$0")"
out=$1; shift
mkdir -p "$out"
py=~/.cache/dbsdw-video-venv/bin/python
: > "$out/list.txt"
prev=0
for bar in 2 6 8 9 10 12 14 15 16 17 18 19 20 22 24 26 end; do
  f=$(printf "shot_%02d.mp4" "$prev")
  a=$(awk "BEGIN{print $prev*1.6}")
  if [ "$bar" = end ]; then to=(); else to=(--to "$(awk "BEGIN{print $bar*1.6}")"); fi
  if [ ! -f "$out/$f" ]; then
    $py render.py video "$out/part.mp4" --from "$a" "${to[@]}" --sub 4 "$@"
    mv "$out/part.mp4" "$out/$f"
    echo "done $f $(date +%T)"
  fi
  echo "file '$f'" >> "$out/list.txt"
  prev=$bar
done
$py audio.py "$out/track.wav"
name=paint-first-$(basename "$out")
ffmpeg -v error -y -f concat -safe 0 -i "$out/list.txt" -i "$out/track.wav" -c:v libx264 -preset slow -crf 18 -maxrate 24M -bufsize 48M -pix_fmt yuv420p \
  -c:a aac -b:a 256k -shortest -movflags +faststart "$out/$name.mp4"
# a copy under 10 MB for a Discord upload
for p in 1 2; do
  ffmpeg -v error -y -i "$out/$name.mp4" -vf scale=iw*2/3:-2 -c:v libx264 -preset slow -b:v 1330k -pass $p -passlogfile "$out/2p" -pix_fmt yuv420p \
    $([ $p = 1 ] && echo "-an -f mp4 /dev/null" || echo "-c:a aac -b:a 128k -movflags +faststart $out/$name-discord.mp4")
done
ls -la "$out"/$name*.mp4
