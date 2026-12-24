#!/bin/bash
# Tests a finished AppImage the way a person would use it: test-appimage.sh FILE VERSION OUTPUT_FOLDER
# Needs a sound server whose default output is a null sink called "test".
set -euo pipefail
app=$(readlink -f "$1"); version=$2; here=$(dirname "$(readlink -f "$0")"); mkdir -p "$3"; out=$(readlink -f "$3")
fail() {
  echo "FAILED: $*" >&2
  for f in "$out"/hs_err*.log; do [ -f "$f" ] && sed -n '/^Current thread/,/^Registers/p;/^siginfo/p;/^Register to memory/,/^Top of/p' "$f" | cut -c1-220; done
  exit 1
}
cd "$out" # crash reports land here
seconds() { ffprobe -v error -show_entries format=duration -of csv=p=0 "$1"; }

echo "== Starts and knows its version"
"$app" --version | tee /dev/stderr | grep -F "$version" > /dev/null || fail "wrong version"

echo "== Makes an MP3 (downloads the voices, reads a file of names and numbers)"
# Guards against sherpa-onnx versions that silently drop unknown words: spoken in full this takes
# about 9 seconds; with words dropped, under 5.
echo 'Kuznetsov tested CachyOS and Ryoku in Toowoomba on the 23rd of November 2026, paying $4.50 at 3:15 pm.' > "$out/words.txt"
time "$app" --make-mp3 "$out/words.txt" "$out/words.mp3"
s=$(seconds "$out/words.mp3"); echo "MP3 is $s seconds"
awk "BEGIN{exit !($s > 7)}" || fail "words were dropped"

echo "== Reads a web page over a secure connection"
"$app" --make-mp3 https://example.com "$out/web.mp3" --voice George --speed 1.5
awk "BEGIN{exit !($(seconds "$out/web.mp3") > 3)}" || fail "web page too short"

echo "== Window: open a document, press Go, hear it"
export DISPLAY=:99
Xvfb :99 -screen 0 1000x960x24 > /dev/null 2>&1 & xvfb=$!
sleep 2; openbox > /dev/null 2>&1 & wm=$!
trap 'kill $xvfb $wm 2>/dev/null || true' EXIT
shot() { import -window root "$out/$1.png"; }
windows() { xdotool search --onlyvisible --name '^Read It To Me$' 2>/dev/null || true; }
{
  echo "# Morning notes"; echo
  for i in 1 2 3 4 5 6; do echo "This is paragraph number $i. The quick brown fox jumps over the lazy dog, then has a rest by the river."; echo; done
} > "$out/Morning notes.md"
"$app" "$out/Morning notes.md" > "$out/app.log" 2>&1 &
for _ in $(seq 60); do win=$(windows | head -1); [ -n "$win" ] && break; sleep 1; done
[ -n "$win" ] || { cat "$out/app.log"; shot no-window; fail "no window"; }
sleep 6; shot 1-opened
xprop -id "$win" WM_CLASS
wanted=$(sed -n 's/^StartupWMClass=//p' "$here/read-it-to-me.desktop")
xprop -id "$win" WM_CLASS | grep -F "$wanted" > /dev/null || fail "WM_CLASS doesn't match the .desktop file"

xdotool windowactivate --sync "$win"; xdotool key ctrl+Return
timeout 25 parec -d test.monitor --format=s16le --rate=24000 --channels=1 > "$out/heard.raw" || true
shot 2-playing
ffmpeg -v error -y -f s16le -ar 24000 -ac 1 -i "$out/heard.raw" "$out/heard.mp3"; rm "$out/heard.raw"
loud=$(ffmpeg -i "$out/heard.mp3" -af volumedetect -f null - 2>&1 | sed -n 's/.*mean_volume: \(.*\) dB/\1/p')
echo "Loudness heard: $loud dB"
awk "BEGIN{exit !($loud > -45)}" || { cat "$out/app.log"; fail "no sound came out"; }

echo "== Opening a second document goes to the same window"
timeout 60 "$app" "$out/words.txt" || fail "second copy didn't hand over"
sleep 2; shot 3-second-document
[ "$(windows | wc -l)" = 1 ] || fail "two windows"

echo "== Finishes the MP3"
library="${XDG_DATA_HOME:-$HOME/.local/share}/read-it-to-me/recordings"
finished() { compgen -G "$library/Morning*.mp3" > /dev/null; }
for _ in $(seq 90); do finished && break; sleep 2; done
ls -l "$library"
finished || { cat "$out/app.log"; fail "no MP3 in the library"; }
sleep 2; shot 4-finished

cat "$out/app.log"
# A virtual screen has no graphics card, so the window toolkit says it's drawing without one. That's fine.
if grep -v 'skiko.RenderException: Cannot create Linux GL context' "$out/app.log" | grep -q "Exception"; then fail "errors in the log"; fi
echo "All good."
