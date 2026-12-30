#!/bin/bash
# Prefer the menu application. Never start two readers against the TV.
set -euo pipefail
cd "$(dirname "$0")"
agent="$HOME/Library/LaunchAgents/home.tvvoice.Lumi.plist"
domain="gui/$(id -u)"
label="$domain/home.tvvoice.Lumi"
if pgrep -u "$(id -u)" -f -x "$HOME/Applications/Lumi.app/Contents/MacOS/LumiHost" >/dev/null; then
    echo "Lumi 已在菜单栏运行。请在电视打开 Lumi。"
    exit 0
fi
if [[ -f "$agent" ]]; then
    if ! launchctl print "$label" >/dev/null 2>&1; then
        launchctl bootstrap "$domain" "$agent"
    elif ! launchctl print "$label" | grep -F 'state = running' >/dev/null; then
        launchctl kickstart "$label"
    fi
    echo "Lumi 正在运行。请在菜单栏查看连接状态，在电视打开 Lumi。"
    exit 0
fi
if [[ -f "$HOME/Library/Application Support/Lumi/.lumi-tv" && -d "$HOME/Applications/Lumi.app" ]]; then
    open "$HOME/Applications/Lumi.app"
    echo "已请求启动 Lumi。请在菜单栏查看连接状态。"
    exit 0
fi
if [[ -d /Applications/Lumi.app ]]; then
    open /Applications/Lumi.app
    exit 0
fi
echo "请先把 Lumi.app 拖到应用程序，或运行 mac/install-service.sh。"
exit 1
