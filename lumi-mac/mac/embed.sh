#!/bin/bash
# Rebuild the isolated helper when its inputs change. Only the local ASR model is copied.
set -euo pipefail
cd "$(dirname "$0")/.."
bundle="$1"
signer="$2"
model=sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17
mkdir -p build/embed "$bundle/Contents/Resources/$model"
fingerprint=$({ shasum -a 256 mac/{service,lan,bridge,codex_link,tv_text}.py mac/{embed.sh,requirements.txt}; echo "$signer"; } | shasum -a 256)
if [[ ! -x build/embed/LumiLink || "$(cat build/embed/stamp 2>/dev/null || true)" != "$fingerprint" ]]; then
    bundle_args=(--onefile --noconfirm --noupx --log-level WARN
        --name LumiLink --distpath build/embed --workpath build/embed/work --specpath build/embed
        --collect-binaries sherpa_onnx --hidden-import websockets.sync.server --hidden-import mdurl)
    # PyInstaller signs locally by default. Pass only an actual signing identity.
    if [[ "$signer" != "-" ]]; then bundle_args+=(--codesign-identity "$signer"); fi
    build/venv/bin/python -m PyInstaller "${bundle_args[@]}" mac/service.py
    echo "$fingerprint" > build/embed/stamp
fi
install -m 755 build/embed/LumiLink "$bundle/Contents/MacOS/LumiLink"
codesign --verify --strict "$bundle/Contents/MacOS/LumiLink"
for f in model.int8.onnx tokens.txt LICENSE; do
    cp "build/$model/$f" "$bundle/Contents/Resources/$model/$f"
done
# Optional TV package. Its version comes from Android tooling, never the file name.
apk="${LUMI_TV_APK:-$PWD/../lumi-tv/dist/Lumi-TV-1.0.0.apk}"
updates="$bundle/Contents/Resources/updates"
if [[ -f "$apk" ]]; then
    sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
    tools="$sdk/build-tools/${BUILD_TOOLS:-36.0.0}"
    if [[ -x /usr/libexec/java_home ]]; then export JAVA_HOME="$(/usr/libexec/java_home -v 17)"; fi
    "$tools/apksigner" verify "$apk"
    code=$("$tools/aapt" dump badging "$apk" | sed -n "s/^package: name='home.tvvoice' versionCode='\([0-9]*\)'.*/\1/p")
    [[ "$code" =~ ^[0-9]+$ ]] || exit 1
    mkdir -p "$updates"
    install -m 644 "$apk" "$updates/Lumi-TV.apk"
    echo "$code" > "$updates/Lumi-TV.code"
elif [[ -n "${LUMI_TV_APK:-}" ]]; then
    echo "未找到指定 APK。" >&2
    exit 1
elif [[ -f "$updates/Lumi-TV.apk" ]]; then
    # Avoid including a stale TV build from an earlier release.
    mv "$updates/Lumi-TV.apk" build/embed/previous.apk
    mv "$updates/Lumi-TV.code" build/embed/previous.code
fi
"$bundle/Contents/MacOS/LumiLink" self-test
