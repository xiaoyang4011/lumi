#!/bin/bash
set -eu
cd "$(dirname "$0")"
label="gui/$(id -u)/home.tvvoice.Lumi"
if launchctl print "$label" >/dev/null 2>&1; then
    launchctl bootout "$label"
    echo "已停止本次登录的 Lumi。下次登录 Mac 会自动启动。"
    exit 0
fi
echo "Lumi 登录服务未运行。如果从应用手动打开，请在菜单栏选择「退出 Lumi」。"
