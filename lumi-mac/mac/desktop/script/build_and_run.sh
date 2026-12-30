#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
MODE="${1:-run}"
ROOT="$(cd ../.. && pwd)"
case "$MODE" in
    run|--verify|--build-only) ;;
    *) echo "Usage: build_and_run.sh [--build-only|--verify]"; exit 2;;
esac
# Validate before stopping a dev app or replacing the signed build.
identity="${LUMI_SIGNING_IDENTITY:-}"
pin="$HOME/Library/Application Support/Lumi/build/signing-identity"
if [[ -z "$identity" && -f "$pin" ]]; then
    identity="$(cat "$pin")"
    if [[ -z "$identity" ]]; then echo "Lumi 的签名配置为空，未生成临时签名。"; exit 1; fi
fi
if [[ -n "$identity" ]]; then
    if [[ ! "$identity" =~ ^[0-9A-Fa-f]{40}$ ]] || ! security find-identity -v -p codesigning | awk -v id="$identity" '
        toupper($2)==toupper(id) && /"Apple Development:/ {found=1} END {exit !found}'; then
        echo "没有找到指定的 Apple Development 签名身份，请先在钥匙串里确认。"
        exit 1
    fi
else
    identity=-
fi

if [[ "$MODE" != --build-only ]]; then
    if launchctl print "gui/$(id -u)/home.tvvoice.Lumi" >/dev/null 2>&1; then
        echo "装有登录服务。先使用「停止电视语音」再运行本地构建的应用。"; exit 1
    fi
    pkill -f -x "$PWD/dist/Lumi.app/Contents/MacOS/LumiHost" 2>/dev/null || true
fi
export DEVELOPER_DIR="${DEVELOPER_DIR:-/Applications/Xcode.app/Contents/Developer}"
if [[ ! -d "$DEVELOPER_DIR" ]]; then unset DEVELOPER_DIR; fi
swift build -c release
bin="$(swift build -c release --show-bin-path)/LumiHost"
bundle="$PWD/dist/Lumi.app"
mkdir -p "$bundle/Contents/MacOS" "$bundle/Contents/Resources"
install -m 755 "$bin" "$bundle/Contents/MacOS/LumiHost"
icon="$ROOT/assets/icon.png"
if [[ -f "$icon" ]]; then
    setDir="$ROOT/build/desktop/Lumi.iconset"
    mkdir -p "$setDir"
    for s in 16 32 128 256 512; do
        sips -z "$s" "$s" "$icon" --out "$setDir/icon_$(printf '%sx%s' "$s" "$s").png" >/dev/null
        sips -z "$((s*2))" "$((s*2))" "$icon" --out "$setDir/icon_$(printf '%sx%s' "$s" "$s")@2x.png" >/dev/null
    done
    iconutil -c icns "$setDir" -o "$bundle/Contents/Resources/Lumi.icns"
else
    echo "缺少 assets/icon.png，无法生成 Lumi 应用和菜单栏图标。" >&2
    exit 1
fi
cat > "$bundle/Contents/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleName</key><string>Lumi</string>
<key>CFBundleDisplayName</key><string>Lumi</string>
<key>CFBundleIdentifier</key><string>home.tvvoice.Lumi</string>
<key>CFBundleExecutable</key><string>LumiHost</string>
<key>CFBundleIconFile</key><string>Lumi</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>1.0.0</string>
<key>CFBundleVersion</key><string>100</string>
<key>NSPrincipalClass</key><string>NSApplication</string>
<key>LSMinimumSystemVersion</key><string>14.0</string>
<key>LSUIElement</key><true/>
<key>NSHighResolutionCapable</key><true/>
<key>NSScreenCaptureUsageDescription</key><string>仅当你在配对的电视上打开 Mac 桌面时共享画面。退出即停，不传送系统音频。</string>
<key>NSLocalNetworkUsageDescription</key><string>在同一局域网中发现电视，传送语音、会话和只读桌面。</string>
<key>NSBonjourServices</key><array><string>_lumi._tcp</string></array>
</dict></plist>
PLIST
plutil -lint "$bundle/Contents/Info.plist"
if [[ -f "$ROOT/build/venv/bin/python" ]]; then
    "$ROOT/mac/embed.sh" "$bundle" "$identity"
else
    echo "请先运行 mac/setup.sh 安装打包工具和语音模型。" >&2
    exit 1
fi
codesign --force --timestamp=none --sign "$identity" --identifier home.tvvoice.Lumi "$bundle"
codesign --verify --strict --verbose=1 "$bundle"
case "$MODE" in
    --build-only) echo "$bundle";;
    --verify) open -n "$bundle"; sleep 2; pgrep -x LumiHost;;
    run) open -n "$bundle";;
esac
