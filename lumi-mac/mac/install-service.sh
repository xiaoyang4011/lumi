#!/bin/bash
# Install just in the current user's domain, never as root.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
bundle="$HOME/Applications/Lumi.app"
support="$HOME/Library/Application Support/Lumi"
agent="$HOME/Library/LaunchAgents/home.tvvoice.Lumi.plist"
domain="gui/$(id -u)"
label="$domain/home.tvvoice.Lumi"
if [[ $# -ne 0 ]]; then
    echo "用法：./mac/install-service.sh" >&2
    exit 1
fi
if [[ ! -x build/venv/bin/python || ! -f build/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17/model.int8.onnx ]]; then
    echo "请先运行 ./mac/setup.sh。"
    exit 1
fi
# Build before touching the running service. A cached bundle can have stale
# code or a different signing identity even when the version string matches.
mac/desktop/script/build_and_run.sh --build-only
for path in "$bundle" "$agent" "$support"; do
    if [[ -L "$path" ]]; then echo "请检查路径 $path"; exit 1; fi
done
if [[ -e "$bundle" ]] && [[ "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$bundle/Contents/Info.plist")" != home.tvvoice.Lumi ]]; then
    echo "同名应用已存在，未覆盖。"; exit 1
fi
if [[ -e "$support" && ! -e "$support/.lumi-tv" ]]; then echo "同名目录已存在，未覆盖。"; exit 1; fi
if [[ -e "$agent" ]] && [[ "$(/usr/libexec/PlistBuddy -c 'Print :Label' "$agent")" != home.tvvoice.Lumi ]]; then
    echo "登录项名称冲突。"; exit 1
fi
mkdir -p "$HOME/Applications" "$HOME/Library/LaunchAgents" "$support/build"
touch "$support/.lumi-tv"
if pgrep -u "$(id -u)" -x LumiHost >/dev/null; then
    echo "请等任务完成，在菜单栏退出 Lumi 后重新运行。" >&2
    exit 1
fi
if [[ -e "$bundle" ]]; then
    requirement=$(codesign -dr- "$bundle" 2>&1 | sed -n 's/^designated => //p')
    [[ -n "$requirement" ]] || exit 1
    codesign --verify --strict --deep -R="$requirement" mac/desktop/dist/Lumi.app
fi
backup="$(mktemp -d "$support/build/before-install.XXXXXX")"
ditto mac/desktop/dist/Lumi.app "$backup/stage.app"
codesign --verify --strict --deep "$backup/stage.app"
if launchctl print "$label" >/dev/null 2>&1; then launchctl bootout "$label"; fi
if [[ -e "$bundle" ]]; then mv "$bundle" "$backup/Lumi.previous"; fi
if ! mv "$backup/stage.app" "$bundle"; then
    if [[ -d "$backup/Lumi.previous" ]]; then mv "$backup/Lumi.previous" "$bundle"; fi
    exit 1
fi
build/venv/bin/python - "$agent" "$bundle" "$support" <<'PY'
import sys,plistlib
from pathlib import Path
agent,bundle,root=map(Path,sys.argv[1:])
config=dict(Label='home.tvvoice.Lumi',
            ProgramArguments=[str(bundle/'Contents/MacOS/LumiHost')],
            WorkingDirectory=str(root),
            LimitLoadToSessionType='Aqua',
            RunAtLoad=True,
            KeepAlive={'SuccessfulExit':False},
            ThrottleInterval=10,
            Umask=0o077,
            ProcessType='Standard')
agent.write_bytes(plistlib.dumps(config))
PY
plutil -lint "$agent"
launchctl bootstrap "$domain" "$agent"
sleep 3
launchctl print "$label" | grep -E 'state =|pid =|last exit code' | head -4
echo "Lumi 已安装。菜单栏可查看状态或停止共享。"
