# Lumi Mac 1.0

macOS 菜单栏应用。为配对电视提供本地中文转写、Codex 会话和只读桌面。应用标识为 `home.tvvoice.Lumi`，构建 100。Apple 芯片本机构建包包含 LumiLink、Python 运行环境和 SenseVoice 模型。

[用户指南](docs/SETUP.md) · [Agent 安装与验收](docs/AGENT.md) · [通信与 Codex 接入](docs/ARCHITECTURE.md)

## 使用

登录 Codex，打开 Lumi.app，在菜单栏点「允许配对」。电视选择相同标记的 Mac，在两端核对数字并确认。日常使用通过独立的 WSS 连接传输消息与桌面。

- [局域网服务](mac/lan.py)负责 Bonjour 发现、一次性挑战、设备撤销和视频授权。
- [转写与消息](mac/bridge.py)区分自检、临时问答和已有会话。[Codex 客户端](mac/codex_link.py)使用本机已登录的 CLI。
- [菜单栏与显示](mac/desktop/Sources/LumiHost)按需采集、编码、显示共享状态，支持停止本次共享。
- 本机运行记录位于 `~/Library/Application Support/Lumi/build/`。不要提交证书、密钥、设备信息、默认会话、录音、日志或截图。

## 从源码构建

准备 Python 3.11、Xcode 及 Codex CLI。相邻目录 `../lumi-tv/dist/` 中的同版 APK 会随 Mac 包分发，可用 `LUMI_TV_APK` 指定。嵌入 APK 时需 JDK 17 与 Android Build-Tools。独立构建 Mac 应用不需要运行 ADB。

```sh
./mac/setup.sh
./mac/desktop/script/build_and_run.sh --build-only
./mac/package.sh
```

产物在 `build/distribution`。如需用当前用户的登录项安装，退出已运行的 Lumi 后执行 `./mac/install-service.sh`。已有安装请保留原有签名和安装位置。签名配置见[接入手册](docs/AGENT.md#signing)。

## 运行检查

在本机执行 `python3 mac/doctor.py`。可检查电视配对、菜单栏进程、连接和录屏许可。电视待机时可能显示等待重连。打开真实桌面前确认电视旁的人员可以看见该内容。不要为了检查连接向真实会话发消息。
