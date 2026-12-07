#!/usr/bin/env bash
# Extracts the Reddit trailer's phone takes into JPEG frames for trailer/reddit.html:
#   ./reddit-frames.sh search g-hdown ...   (no names: every take the trailer uses)
# Each frame is cropped like edit.sh does: the top 150 px (the status bar, whose icons belong to
# the phone's real apps) and 28 px on each side (the HyperOS Sidebar handle).
set -euo pipefail
cd "$(dirname "$0")"
takes=("$@")
[[ ${#takes[@]} -gt 0 ]] || takes=(r-panel r-lock l-picker search g-hdown g-htap g-pull g-hold g-sleep g-picker)
for take in "${takes[@]}"; do
  [[ -f raw/takes/$take.mp4 ]] || { echo "skip $take (not filmed)"; continue; }
  out=raw/reddit/frames/$take
  rm -rf "$out"; mkdir -p "$out"
  ffmpeg -loglevel error -i "raw/takes/$take.mp4" -vf "fps=30,crop=1224:2622:28:150" -q:v 3 "$out/%05d.jpg"
  echo "$take: $(ls "$out" | wc -l) frames"
done
# The stock clip for the camera beat, cut to the phone screen's shape.
if [[ -f raw/reddit/dog.mp4 ]]; then
  rm -rf raw/reddit/frames/dog; mkdir -p raw/reddit/frames/dog
  ffmpeg -loglevel error -i raw/reddit/dog.mp4 -vf "fps=30,crop='min(iw,ih*0.4668)':'min(ih,iw/0.4668)'" -q:v 3 raw/reddit/frames/dog/%05d.jpg
fi
