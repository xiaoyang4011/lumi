<p align="center">
  <img src="lumi-mac/assets/icon.png" width="92" height="92" alt="Lumi">
</p>
<h1 align="center">Lumi</h1>
<p align="center">
  用电视遥控器和 Mac 上的 Codex 对话。
</p>
<p align="center">
  <strong>简体中文</strong> · <a href="README.en.md">English</a>
</p>

https://github.com/user-attachments/assets/adc704bb-5ddc-42df-9f70-8584279b8a1a

**[▶ 轻松的周末](https://github.com/user-attachments/assets/adc704bb-5ddc-42df-9f70-8584279b8a1a)** · 24 秒，演示中的会话和数据均为虚构。

看剧时，按住语音键，等右上角出现「正在听」再说话。松手后，Mac 收到消息，小窗就收起。任务完成、失败或需要你确认时，Lumi 再显示摘要。按 **确定** 进入会话，继续看剧则 **10 秒后自动收起**。

| 你现在手上有 | 从这里开始 |
| --- | --- |
| 已经装好的 Lumi 1.0 | [直接做语音自检](#check) |
| Mac 的 DMG 和电视的 APK | [安装与配对](#pair) |
| 刚克隆的源码 | [构建两个安装包](#build) 或 [交给 Agent 接入](#agent) |

**适用设备**　Apple 芯片 Mac，macOS 14 或更高版本，已登录 Codex CLI。电视最低为 Android 12，已验证索尼 BRAVIA 7、Android 14 和原装蓝牙语音遥控器。其他机型的语音键和麦克风路由可能不同。

**连接方式**　两端接入同一个可信局域网，Mac 保持唤醒。Lumi 自动发现设备，配对后加密直连，日常使用可以关闭无线 ADB。1.0 的界面和语音转写以中文为主。

> **当前为遥控器适配测试分支。** 测试包与稳定版共用包名。日常使用请切回 [main](https://github.com/xiaoyang4011/lumi)，保留原有安装。

<a id="pair"></a>
## 首次接入

1. **启动 Mac 端。** 在 Mac 终端运行 `codex login status`，未登录时运行 `codex login`。打开 DMG，把 `Lumi.app` 拖到 `~/Applications/`，再从那里打开。按系统提示允许本地网络访问。
2. **安装电视端。** 把 `Lumi-TV-1.0.0.apk` 复制到 U 盘，插入电视后用文件管理器打开并安装。也可以[使用无线 ADB](#adb)。
3. **在 Mac 开放配对。** 点击菜单栏的 Lumi，记住四位设备标记，选「允许配对（90 秒）」。
4. **在电视选中这台 Mac。** 首次打开 Lumi 会进入连接页。以后从「设置 → 连接 Mac 与更新」进入。找到相同的四位标记，选「开始配对」。
5. **核对两边的六位数字。** 数字相同才在电视点「数字一致」，在 Mac 菜单栏确认配对。成功后 Mac 显示「电视已连接 · 加密直连」。

四位标记用来找设备，六位数字用来核对本次连接。Lumi 的配对数字与 Android 无线调试配对码各自独立。

### 按需授权

| 功能 | 在哪里开启 |
| --- | --- |
| 遥控器语音 | 确认遥控器通过蓝牙连接。允许 Lumi 使用麦克风，在「默认助手设置」选择 Lumi，然后在电视无障碍设置中开启「Lumi · 语音键优先」 |
| 跨应用小窗 | 允许 Lumi 显示在其他应用上层，打开会话提醒，选择「试显示 10 秒提醒」 |
| 只读 Mac 桌面 | 在 Mac 菜单栏选择「授权屏幕录制」，只为正在使用的 Lumi 授权。仅用语音可跳过 |

<a id="check"></a>
## 先试麦克风，再发消息

1. 在电视打开 **设置 → 遥控器语音自检**，确认页面写着「仅在 Mac 转写，不发送到会话」。
2. 按住语音键，等「正在听」出现，说「今天天气不错」，再松手。屏幕出现文字即表示遥控器收音、松手事件、局域网传输和 Mac 转写都已接通。
3. 选「结束自检」，再用「选择会话」接入已有项目，或用「临时问答」先体验。**正常模式松手即提交**，项目会话可以触发实际操作。发送前可按返回取消。

语音由 Mac 本地转写。正式提交时，Codex 接收文字。确认请求需要单独操作，打开小窗或让倒计时结束都不会批准请求。

选择「Mac 桌面」可以查看结果。按确定切换缩放，放大后用方向键平移，按返回退出。共享前请留意电视旁的人也能看到画面。

<a id="agent"></a>
## 交给 Agent 接入

在 Mac 上打开整个仓库，把下面这段话交给 Agent。

```text
请从仓库根目录读取 README.md 和 lumi-mac/docs/AGENT.md，帮我接入 Lumi 1.0。
请保留已有签名、配对和默认会话。优先使用可信安装包，
没有安装包时先构建电视端，再构建 Mac 端。仅在需要时使用无线 ADB。
登录、核对配对数字和系统授权由我操作。不要把 IP、密钥或会话内容写进仓库。
用遥控器语音自检和示例提醒验收，不要向真实会话发测试消息。
请汇报已验证的功能、未完成的步骤，以及如何撤销授权。
```

<a id="build"></a>
## 从源码构建

仓库包含两个完整的源码目录。克隆一次即可，不需要初始化子模块。安装包和个人配置保留在本机。

准备 Xcode、Python 3.11、JDK 17、Android SDK Platform 34 和 Build-Tools 36.0.0。首次构建需要联网下载依赖和语音模型。已有安装请沿用 [电视签名](lumi-tv/README.md) 和 [Mac 签名](lumi-mac/docs/AGENT.md#signing)。

在仓库根目录执行。先构建电视端，Mac 打包时会自动嵌入相邻目录中的 APK。

```bash
(
  set -e
  python3 lumi-mac/mac/doctor.py --preflight
  ./lumi-tv/build.sh
  ./lumi-mac/mac/setup.sh
  ./lumi-mac/mac/desktop/script/build_and_run.sh --build-only
  ./lumi-mac/mac/package.sh
  cd lumi-mac/build/distribution
  shasum -a 256 -c SHA256SUMS
)
```

在 `lumi-mac/build/distribution/` 中找到 DMG、APK 和离线指南，然后回到[首次接入](#pair)。这组命令只构建和校验，不会替换正在使用的应用。

<a id="adb"></a>
## 可选的无线 ADB 安装

<details>
<summary>无法通过 U 盘安装，或电视固件隐藏了默认助手选项时展开</summary>

在 Mac 上准备 Android SDK Platform-Tools。电视进入「设置 → 系统 → 关于」，连续按系统版本号打开开发者选项，进入「无线调试 → 使用配对码配对设备」。

以下命令在仓库根目录的同一个终端中执行。先设置 ADB 路径。已配对时可直接跳到连接步骤。

```bash
ADB="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}/platform-tools/adb"
```

首次配对时，输入弹窗里的地址和配对端口，按 ADB 提示输入一次性配对码。

```bash
printf '配对弹窗中的 IP:端口  '
read -r PAIR_ENDPOINT
"$ADB" -P 5048 pair "$PAIR_ENDPOINT"
unset PAIR_ENDPOINT
```

关闭弹窗，再使用**无线调试主页**上的地址和连接端口。两个端口通常不同。

```bash
printf '无线调试主页中的 IP:端口  '
read -r TV_ENDPOINT
"$ADB" -P 5048 connect "$TV_ENDPOINT"
"$ADB" -P 5048 -s "$TV_ENDPOINT" shell getprop ro.product.model
```

核对目标电视和原有安装签名后再运行安装命令。预编译 APK 在其他位置时，请调整最后一个参数。

```bash
"$ADB" -P 5048 -s "$TV_ENDPOINT" install -r lumi-tv/dist/Lumi-TV-1.0.0.apk
```

如果电视系统里找不到默认助手选项，可以在已适配的 BRAVIA 7 上先检查当前助手。以下命令不会切换助手。

```bash
export ADB TV_ENDPOINT
./lumi-mac/切换电视助手.command --check
```

确认原助手可恢复后，需要切换时去掉 `--check` 再运行。输入 `1` 选择 Lumi，`2` 恢复索尼，直接回车取消。完成 [Lumi 配对](#pair)和[自检](#check)后可关闭无线调试。请勿把配对码或本机地址提交到仓库。

</details>

## 常见问题

| 遇到的情况 | 先检查 |
| --- | --- |
| 找不到 Mac | 检查本地网络权限和路由器设备隔离。确认两端同网，Mac 菜单栏有 Lumi。重新开放 90 秒配对窗口 |
| 语音键唤起了视频应用搜索 | 检查默认助手和「语音键优先」，再做自检 |
| 有文字却没有回复 | 自检只转写。在正常模式检查 Codex 登录、会话忙闲和待确认操作。回执超时先核对原会话，避免重复提交 |
| 更换设备 | 在 Mac 选「移除已配对电视」，在电视选「解除配对」，再重新连接 |

## 项目导航

[Mac 端](lumi-mac/README.md) · [电视端](lumi-tv/README.md) · [用户手册](lumi-mac/docs/SETUP.md) · [Agent 安装手册](lumi-mac/docs/AGENT.md) · [通信架构](lumi-mac/docs/ARCHITECTURE.md)

## 遥控器适配与贡献

[稳定版 1.0 源码](https://github.com/xiaoyang4011/lumi/tree/v1.0.0) 保留索尼内置支持。[Lumi Remotes](lumi-remotes/README.md) 提供机型配置和校验工具，其他机型可在[适配分支](https://github.com/xiaoyang4011/lumi/tree/feature/remote-compatibility)上测试。已安装的 Lumi 不会在线下载配置。

[报告机型](https://github.com/xiaoyang4011/lumi/issues/new/choose) · [贡献代码或配置](CONTRIBUTING.md) · [私密报告安全问题](SECURITY.md)。请用虚构示例，省略凭据、日志和真实会话。

## 许可

Lumi 采用 [Apache License 2.0](LICENSE)，第 3 条包含明确的专利授权。原 Lumi Remotes 的 [MIT 声明](lumi-remotes/LICENSE) 已保留，详见[署名说明](NOTICE)。
