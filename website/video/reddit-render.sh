#!/usr/bin/env bash
# Renders every Reddit trailer version: openings A, B, C in 4:5 (1350) and 9:16 (1920), each silent
# and with music. Run ./reddit-frames.sh first. Outputs out/reddit/chronotif-reddit-<cut>-<h>[-silent].mp4.
set -euo pipefail
cd "$(dirname "$0")"
export PLAYWRIGHT_CORE=${PLAYWRIGHT_CORE:-/usr/lib/node_modules/@playwright/cli/node_modules/playwright-core}
MUSIC=${MUSIC:-raw/music/phonk-pantheon.mp3} MUSIC_START=${MUSIC_START:-8}
mkdir -p out/reddit raw/reddit
for h in 1350 1920; do
  for cut in A B C; do
    node trailer/render.mjs "raw/reddit/$cut-$h.mp4" --page reddit.html --query "cut=$cut&h=$h" --height "$h" &
  done
  wait
done
for h in 1350 1920; do
  for cut in A B C; do
    cp "raw/reddit/$cut-$h.mp4" "out/reddit/chronotif-reddit-$cut-$h-silent.mp4"
    ./mux.sh "raw/reddit/$cut-$h.mp4" "$MUSIC" "out/reddit/chronotif-reddit-$cut-$h.mp4" "$MUSIC_START" >/dev/null
  done
done
ls -la out/reddit
