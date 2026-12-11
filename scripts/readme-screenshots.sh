#!/usr/bin/env bash
# Puts the README screenshot references into a phone frame and writes them to docs/images.
#
# The screens are the @PreviewTest previews in ReadmeScreenshots.kt (made-up data only),
# rendered by ./gradlew :app:updateDebugScreenshotTest or taken from a CI run's
# screenshot-diffs artifact. Needs ImageMagick 7 (magick). No fonts are used, so the result
# does not depend on the machine.
#
#   scripts/readme-screenshots.sh [reference-dir] [output-dir]
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
src="${1:-$root/app/src/screenshotTestDebug/reference/ch/wgautoswitch/android/ui/ReadmeScreenshotsKt}"
out="${2:-$root/docs/images}"

STATUS=92        # status bar strip above the app, px at render size (1079 px wide)
GESTURE=56       # gesture bar strip below
RADIUS=118       # screen corner radius
BEZEL=30         # frame thickness
WIDTH=540        # output width; shown at about half of that

frame() {        # frame <in.png> <out.png>
  local in="$1" dst="$2" w h top bottom pill sw sh
  w=$(magick identify -format %w "$in")
  h=$(magick identify -format %h "$in")
  # Bars take the colour of the app behind them, as with edge-to-edge on a real phone
  top=$(magick "$in" -format '%[hex:u.p{4,4}]' info:)
  bottom=$(magick "$in" -format "%[hex:u.p{4,$((h - 4))}]" info:)
  # Dark screen → light gesture pill and the other way round
  if [ "$(magick "$in" -format "%[fx:u.p{4,$((h - 4))}.lightness<0.5?1:0]" info:)" = 1 ]; then pill='#FFFFFFB0'; else pill='#00000090'; fi
  sw=$w
  sh=$((h + STATUS + GESTURE))

  magick \
    \( -size "${sw}x${sh}" "xc:#$top" \
       \( "$in" \) -geometry "+0+${STATUS}" -composite \
       -fill "#$bottom" -draw "rectangle 0,$((STATUS + h)) $sw,$sh" \
       -fill '#05070A' -draw "circle $((sw / 2)),$((STATUS / 2 + 4)) $((sw / 2 + 17)),$((STATUS / 2 + 4))" \
       -fill "$pill" -draw "roundrectangle $((sw / 2 - 150)),$((sh - 34)) $((sw / 2 + 150)),$((sh - 24)) 5,5" \
       \( -size "${sw}x${sh}" xc:black -fill white -draw "roundrectangle 0,0 $((sw - 1)),$((sh - 1)) $RADIUS,$RADIUS" \) \
       -alpha off -compose CopyOpacity -composite \) \
    -write mpr:screen +delete \
    -size "$((sw + 2 * BEZEL))x$((sh + 2 * BEZEL))" xc:none \
    -fill '#3A4150' -draw "roundrectangle 0,0 $((sw + 2 * BEZEL - 1)),$((sh + 2 * BEZEL - 1)) $((RADIUS + BEZEL)),$((RADIUS + BEZEL))" \
    -fill '#12151B' -draw "roundrectangle 4,4 $((sw + 2 * BEZEL - 5)),$((sh + 2 * BEZEL - 5)) $((RADIUS + BEZEL - 4)),$((RADIUS + BEZEL - 4))" \
    mpr:screen -geometry "+${BEZEL}+${BEZEL}" -compose Over -composite \
    -filter Lanczos -resize "${WIDTH}x" -strip -depth 8 -colors 256 \
    -define png:compression-level=9 "PNG8:$dst"
}

mkdir -p "$out"
shopt -s nullglob
count=0
for in in "$src"/Readme*_*.png; do
  base="$(basename "$in")"            # ReadmeProtected_dark_1a2b3c4d_0.png
  screen="${base#Readme}"; screen="${screen%%_*}"
  look="${base#*_}"; look="${look%%_*}"
  frame "$in" "$out/$(printf '%s' "$screen" | tr '[:upper:]' '[:lower:]')-$look.png"
  count=$((count + 1))
done
[ "$count" -gt 0 ] || { echo "no Readme*.png in $src" >&2; exit 1; }
echo "$count screenshots written to $out"
