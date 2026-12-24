#!/bin/bash
# Packs the app folder built by Gradle into one AppImage: appimage.sh APP_FOLDER OUTPUT.AppImage
set -euo pipefail
app=$(readlink -f "$1"); out=$(readlink -f "$2")
here=$(dirname "$(readlink -f "$0")")
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT

# A pinned, hash-checked version (it fetches AppImage's small launcher itself).
tool_url=https://github.com/AppImage/appimagetool/releases/download/1.9.0/appimagetool-x86_64.AppImage
tool_sha256=46fdd785094c7f6e545b61afcfb0f3d98d8eab243f644b4b17698c01d06083d1
curl -fsSL --retry 3 -o "$work/appimagetool" "$tool_url"
got=$(sha256sum "$work/appimagetool" | cut -d' ' -f1)
[ "$got" = "$tool_sha256" ] || { echo "appimagetool hash mismatch: $got" >&2; exit 1; }
chmod +x "$work/appimagetool"

dir="$work/AppDir"
mkdir -p "$dir"
cp -a "$app" "$dir/usr"
install -m755 "$here/AppRun" "$dir/AppRun"
cp "$here/read-it-to-me.desktop" "$dir/"
cp "$here/icon.png" "$dir/read-it-to-me.png"
ln -s read-it-to-me.png "$dir/.DirIcon"
# Unpacks itself rather than mounting, because build machines have no FUSE.
ARCH=x86_64 APPIMAGE_EXTRACT_AND_RUN=1 "$work/appimagetool" --no-appstream "$dir" "$out"
