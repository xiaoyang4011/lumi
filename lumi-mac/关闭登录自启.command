#!/bin/bash
# Retire only Lumi's own login item. Keep the installed app and the TV configuration.
set -euo pipefail
agent="$HOME/Library/LaunchAgents/home.tvvoice.Lumi.plist"
folder="$HOME/Library/Application Support/Lumi"
label="gui/$(id -u)/home.tvvoice.Lumi"
if [[ ! -e "$agent" ]]; then echo "Lumi 已关闭登录自启。"; exit 0; fi
if [[ -L "$agent" || ! -f "$folder/.lumi-tv" ]] ||
   [[ "$(/usr/libexec/PlistBuddy -c 'Print :Label' "$agent")" != home.tvvoice.Lumi ]] ||
   [[ "$(/usr/libexec/PlistBuddy -c 'Print :ProgramArguments:0' "$agent")" != "$HOME/Applications/Lumi.app/Contents/MacOS/LumiHost" ]]; then
    echo "未能核对 Lumi 登录项，已保留原状。"; exit 1
fi
echo "关闭自启会停止 Lumi，可能中断电视发起的任务。"
read -r -p '输入 1 关闭，直接按回车保留现状 ' choice
[[ "$choice" == 1 ]] || exit 0
if launchctl print "$label" >/dev/null 2>&1; then launchctl bootout "$label"; fi
mv "$agent" "$folder/build/home.tvvoice.Lumi.plist.disabled"
echo "已关闭登录自启。仍可手动打开 Lumi。"
