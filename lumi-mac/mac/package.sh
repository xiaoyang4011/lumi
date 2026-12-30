#!/bin/bash
# Package the already signed local build, without working copies, key stores or user state.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
out="${1:-$PWD/build/distribution}"
mkdir -p "$out"
out=$(cd "$out" && pwd)
stage="$(mktemp -d "$PWD/build/image.XXXXXX")"
bundle="$PWD/mac/desktop/dist/Lumi.app"
codesign --verify --strict --deep "$bundle"
version=$(/usr/libexec/PlistBuddy -c 'Print :CFBundleShortVersionString' "$bundle/Contents/Info.plist")
ditto --noextattr --noqtn "$bundle" "$stage/Lumi.app"
codesign --verify --strict --deep "$stage/Lumi.app"
build/venv/bin/python docs/export.py "$stage/Lumi-Guide.html"
cp "$stage/Lumi-Guide.html" "$out/"
if [[ -f "$stage/Lumi.app/Contents/Resources/updates/Lumi-TV.apk" ]]; then
    cp "$stage/Lumi.app/Contents/Resources/updates/Lumi-TV.apk" "$out/Lumi-TV-$version.apk"
fi
image="Lumi-Mac-$version-$(uname -m).dmg"
hdiutil create -quiet -volname "Lumi $version" -srcfolder "$stage" -fs HFS+ -format UDZO "$stage.dmg"
hdiutil verify -quiet "$stage.dmg"
mv "$stage.dmg" "$out/$image"
(cd "$out" && for f in "$image" "Lumi-TV-$version.apk" Lumi-Guide.html; do
    if [[ -f "$f" ]]; then shasum -a 256 "$f"; fi
done > SHA256SUMS)
echo "已验证 $image"
