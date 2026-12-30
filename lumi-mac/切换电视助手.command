#!/bin/bash
# One explicit, reversible choice using Android's role service, without disabling system packages.
set -euo pipefail
cd "$(dirname "$0")"
source mac/connect.sh
role=android.app.role.ASSISTANT
sony=com.sony.dtv.searchapp
voice=home.tvvoice
read_holder() { tv_shell cmd role get-role-holders --user 0 "$role" | tr -d '\r'; }
current="$(read_holder)"
case "$current" in
    "$sony") echo "当前为索尼助手（集成腾讯语音）。";;
    "$voice") echo "当前为 Lumi。";;
    *) echo "当前默认助手不在已知列表内。保留现有设置。"; exit 1;;
esac
if [[ "${1:-}" == '--check' ]]; then
    tv_shell settings get secure voice_interaction_service
    exit 0
fi
echo "更换电视默认助手可能影响原来的语音搜索。索尼固件仍可能接管原装语音键。"
echo "输入 1 改用 Lumi，输入 2 恢复索尼助手，直接回车退出。"
read -r -p "请选择 " selection
case "$selection" in
    1) target="$voice";;
    2) target="$sony";;
    *) echo "未改动。"; exit 0;;
esac
if [[ "$current" == "$target" ]]; then echo "该助手已启用。"; exit 0; fi
if ! tv_shell pm path "$target" | grep -q '^package:'; then
    echo "找不到目标助手，未作更改。"
    exit 1
fi
if [[ "$(read_holder)" != "$current" ]]; then echo "助手已被更改，请重新打开。"; exit 1; fi
tv_shell cmd role add-role-holder --user 0 "$role" "$target"
sleep 2
holder="$(read_holder)"
active="$(tv_shell settings get secure voice_interaction_service | tr -d '\r')"
if [[ "$holder" != "$target" || "$active" != "$target/"* ]]; then
    echo "未确认切换成功。系统当前助手为 ${holder}，语音服务为 ${active}。"
    if [[ "$holder" == "$target" ]]; then
        echo "尝试恢复为原来的助手。"
        tv_shell cmd role add-role-holder --user 0 "$role" "$current"
        sleep 2
        read_holder
    fi
    exit 1
fi
if [[ "$target" == "$voice" ]]; then
    echo "系统默认助手已更换。请在电视上开启「Lumi · 语音键优先」，再到 Lumi 设置中做遥控器语音自检。"
    echo "需要恢复索尼助手时，重新打开此脚本并选择 2。"
else
    echo "已恢复索尼助手。"
fi
