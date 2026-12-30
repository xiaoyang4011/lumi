#!/usr/bin/env python3
"""Local preflight and sanitized status. Never connect to a TV or list conversations."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import time

HOME = Path.home()
SDK = HOME / 'Library/Android/sdk'
BUILD = HOME / 'Library/Application Support/Lumi/build'
HOST_PATH = f'{HOME}/.local/bin:/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin'


def runs(*cmd, host=False):
    try:
        return subprocess.run(cmd, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                              stderr=subprocess.DEVNULL, timeout=15,
                              env={**os.environ, 'PATH': HOST_PATH} if host else None).returncode == 0
    except (OSError, subprocess.TimeoutExpired):
        return False


def local_json(name):
    try:
        value = json.loads((BUILD / name).read_text())
        return value if isinstance(value, dict) else {}
    except (ValueError, OSError):
        return {}


def preflight(apk):
    yield 'Swift 工具链', runs('swift', '--version')
    yield 'Python 3.11', runs('python3.11', '--version')
    # Prebuilt direct installations don't require adb.
    if apk is None:
        root = Path(os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT') or SDK)
        tools = root / 'build-tools' / os.environ.get('BUILD_TOOLS', '36.0.0')
        yield 'JDK 17', runs('/usr/libexec/java_home', '-F', '-v', '17', '--exec', 'javac', '-version')
        yield 'Android SDK Platform 34', (root / 'platforms/android-34/android.jar').is_file()
        yield 'Android Build-Tools', all(os.access(tools / f, os.X_OK)
                                         for f in ('aapt2', 'apksigner', 'd8', 'zipalign'))
    else:
        yield '已有 APK 文件可读', apk.is_file() and os.access(apk, os.R_OK)
    cli = shutil.which('codex', path=HOST_PATH)
    yield '菜单栏进程能找到 Codex CLI', bool(cli)
    if cli:
        yield 'Codex CLI 登录状态', runs(cli, 'login', 'status', host=True)
    # Mirror codex_link without importing its third-party modules before setup.
    desktop = Path('/Applications/ChatGPT.app/Contents/Resources/codex-cli/CodexCLI.app/Contents/MacOS/codex')
    server = desktop if desktop.is_file() else cli
    yield '已有会话入口支持 App Server 命令', bool(server) and runs(server, 'app-server', '--help', host=True)


def host_alive(pid):
    if type(pid) is not int or pid <= 0:
        return False
    try:
        os.kill(pid, 0)  # Check for a live process without sending a signal.
    except PermissionError:
        return None
    except (OSError, OverflowError):
        return False
    return True


def status(apk):
    yield '已安装 Lumi', (HOME / 'Applications/Lumi.app/Contents/MacOS/LumiHost').is_file()
    data = local_json('status.json')
    peer = local_json('lan/peer.json')
    yield '已登记直连电视', bool(peer.get('key') and re.fullmatch(r'[0-9a-f]{64}', str(peer.get('uid'))))
    yield '已安装独立语音服务', (HOME/'Applications/Lumi.app/Contents/MacOS/LumiLink').is_file()
    if apk is not None:
        try:
            with apk.open('rb') as stream:
                digest = hashlib.sha256()
                for block in iter(lambda: stream.read(1024 * 1024), b''):
                    digest.update(block)
            bundled = HOME/'Applications/Lumi.app/Contents/Resources/updates/Lumi-TV.apk'
            equal = bundled.is_file() and digest.digest() == hashlib.sha256(bundled.read_bytes()).digest()
        except OSError:
            equal = False
        yield '指定 APK 与 Mac 内置包一致', equal
    updated = data.get('updated')
    fresh = type(updated) is int and 0 <= time.time() - updated <= 30
    yield '最近 30 秒有状态更新', fresh
    if not fresh:
        print('  暂不使用旧状态。打开 Lumi，等待数秒再查。')
        return
    live = host_alive(data.get('pid'))
    if live is None:
        print('  当前环境不允许核对进程，下方仅报告最近的状态快照。')
    else:
        yield '菜单栏进程仍在运行', live
        if not live:
            return
    state = data.get('state')
    message = {'unpaired':'等待配对', 'starting':'启动中', 'ready':'已就绪', 'voice':'语音页面或小窗在线',
               'view':'桌面页面在线', 'busy':'另有桥接进程', 'waiting':'等待重连',
               'failed':'桥接异常', 'stopped':'已停止'}
    yield '当前连接', (data.get('connection') == 'wss' and data.get('connected') is True
                       and state in ('ready', 'voice', 'view'))
    print('  ' + message.get(str(state), '状态未知'))
    for key, name in [('screenAllowed','录屏权限'), ('sharing','正在共享'), ('paused','已暂停共享')]:
        value = data.get(key)
        print('  ' + name + '    ' + ('是' if value is True else '否' if value is False else '未知'))


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--preflight', action='store_true', help='仅检查安装前依赖，默认检查本机运行状态')
    p.add_argument('--apk', type=Path, help='已有 APK，安装前跳过 Android 编译依赖，安装后对比 Mac 内置包')
    args = p.parse_args()
    good = True
    for name, ok in (preflight if args.preflight else status)(args.apk):
        print(('通过    ' if ok else '待检查  ') + name)
        good = good and ok
    return 0 if good else 1


if __name__ == '__main__':
    raise SystemExit(main())
