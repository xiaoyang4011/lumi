# Lumi TV 1.0

索尼 BRAVIA 7 的遥控器语音助手。按住说话，松开发送。查看会话、接收完成提醒或打开 Mac 只读桌面都通过局域网加密直连。包名 `home.tvvoice`，构建 100，配套 Lumi Mac 1.0。

[用户指南](docs/SETUP.md) · [Agent 接入手册](docs/AGENT.md) · [架构与隐私](docs/ARCHITECTURE.md)

**适配测试分支**　[社区机型与实测指南](../lumi-remotes/README.md) · [提交配置](../CONTRIBUTING.md)

本分支用于验证遥控器兼容性。与稳定版共用包名，请只在备用设备上测试。日常使用请选择 [main](https://github.com/xiaoyang4011/lumi/tree/main)。

## 安装和使用

安装 APK 后，在 Mac 的 Lumi 菜单选择「允许配对」，在电视连接页选择同一标记，分别核对六位数字。设为默认助手，打开「语音键优先」，授予麦克风和按需使用的悬浮窗权限。第一次使用先到设置里做「遥控器语音自检」。

- 原装语音键只接受已验证的遥控器专用输入。声音传给配对的 Mac 做本地转写，语音自检不会提交到 Codex。
- 小窗在 Mac 收到后收起，任务完成、失败或需要确认时再显示。确定进入会话，10 秒无操作自动收起。
- 「Mac 桌面」支持 H.264 与 JPEG、切屏以及本地缩放。电视端不提供键盘或鼠标控制。
- 「连接 Mac 与更新」可解除配对。若配对 Mac 携带新版电视包，此处可启动系统安装确认。

## 构建

在完整 Lumi 仓库中使用 Python 3.9+、JDK 17、Android SDK Platform 34、Build-Tools 36.0.0、curl、OpenSSL 与 zip。在 macOS 默认 SDK 目录之外可设置 `ANDROID_HOME`。第一次构建会下载并验证 `dependencies.lock` 固定的 OkHttp、Okio、Kotlin 和注解库。社区配置只从相邻的 `lumi-remotes/profiles` 编译。

```sh
./test.sh
./build.sh
(cd dist && shasum -a 256 -c Lumi-TV-1.0.0.apk.sha256)
```

原设备请使用首次安装的签名密钥。指定 `LUMI_TV_KEYSTORE` 和 `LUMI_TV_PASSWORD_FILE`，必要时指定 `LUMI_TV_KEY_ALIAS`。不指定时使用开发签名目录 `~/.local/share/lumi-tv/`。签名不一致时不要卸载来规避检查。

## 代码入口

| 文件 | 职责 |
| --- | --- |
| `RemoteProfile`、`RemoteSetup`、`RemoteProbe`、`RemoteVoiceKey` | 机型与遥控器匹配、固件授权、前台按键检测和同一次按下与松手的校验 |
| `DirectLink`、`LanSocket`、`PairActivity` | 发现、证书绑定、签名挑战、双端确认与重连 |
| `VoiceKeyService`、`VoiceButton`、`RemoteMic`、`RoutePolicy` | 实体按键配对、稳定输入判定、松手收音与取消 |
| `QuickVoice`、`VoiceActivity`、`ThreadUi`、`TaskNotice` | 语音自检、角落小窗、会话、确认和分页 |
| `ViewSocket`、`DesktopReader`、`DesktopVideo` | 独立视频连接、流量限制和硬解码 |
| `BridgeProvider`、`AppUpdate` | 内存中的消息交接、更新校验与安装确认 |

Android 源码位于 [src/main/java/home/tvprobe](src/main/java/home/tvprobe)。无障碍服务不读取窗口内容。使用时无需 ADB，也不向 Mac 转发按键记录。
