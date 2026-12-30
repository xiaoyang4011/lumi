# 贡献 Lumi

[English](#english)

欢迎向 `main` 提交源码、文档或机型配置。请说明修改的原因、测试结果和未验证的设备。普通代码和文档改动可以跨文件。机型 PR 请单独提交，便于逐台验证。贡献适用[项目许可](LICENSE)，请保留原有第三方声明。

从仓库根目录运行 `./lumi-tv/test.sh` 检查索尼回归。Mac 端请见[测试说明](lumi-mac/README.md)。请使用模拟数据，提交前检查 `git diff --cached` 和提交邮箱。遇到安全问题请[私密报告](SECURITY.md)。

## 添加一种遥控器

[适配指南](lumi-remotes/README.md)列出了兼容性测试版本和支持范围。日常使用的 1.0 不需要更换。

## 先确认可用范围

当前配置格式支持 Android 12 及以上、可区分实体按下和松手、具有独立遥控器混音输入的设备。请保留电视原来的语音组件。无需关闭厂商服务，也无需一直连接 ADB。

- **可以提 PR**　电视向 Lumi 提供真实的语音键事件，且「新遥控器试收音」可以正确转写。只测试你手上的设备。
- **先提交 Issue**　缺少测试版本、语音键只会打开原助手、拿不到松手事件、麦克风来自电视机身或试收音失败。请勿猜测其他机型的键码或音频类型。

## 真机核对

1. 在「遥控器兼容性」页面确认「语音键优先」已开启。长按语音键，核对按下和松手时机，分别试一次短按和长按。无障碍服务可能收不到被厂商系统保留的按键。
2. 按页面指引进入自检。只在看到「仅在 Mac 转写，不发送到会话」后继续。关闭无线调试，远离电视机身，靠近遥控器轻声说一句无关紧要的话，松手核对文字。再做一次保持安静或按返回取消的测试。若出现来源不明的语音，停止测试。
3. 试收音结果仅限本次自检。正式启用还需要应用内置经审核的配置和使用者本机确认。不要为了测试向真实会话发送消息。

## 准备文件

Fork 仓库，复制 [示例](lumi-remotes/examples/demo-remote.json) 到 `lumi-remotes/profiles/<id>.json`，替换所有示例值。一份 PR 只新增一个文件。已有机型的问题请提交 Issue，避免误删或覆盖。

| 字段 | 填写内容 |
| --- | --- |
| `schema`、`id` | 固定版本 1。ID 使用 2 至 48 位小写英文字母、数字和连字符，首字符为字母，与文件名一致 |
| `tv.manufacturer`、`tv.model`、`tv.sdk` | 页面上的厂商和型号原文，以及 Android API 整数。保留大小写，API 与 Android 市场版本号不同 |
| `remote.name`、`vendorId`、`productId` | 公开的遥控器硬件名、十进制 VID 和 PID。显示个人名称或设备唯一标识时停止提交 |
| `remote.scanCode`、`keyCode` | 同一次实体按键的十进制扫描码与 Android 键码。键码仅支持 84、219、231 |
| `audio` | 通过本版本新遥控器试收音的设备使用 `remote-submix-mixr`。其他音频通道需要单独开发 |

运行 `python3 lumi-remotes/check.py` 和 `python3 lumi-remotes/test_check.py`。按 PR 模板勾选实测项，未测的项目写明未测。请勿附带地址、序列号、个人命名、日志、图片、录音、转写、授权信息、配对码或会话内容。校验器只能发现部分隐私问题，提交前还要人工核对。

<a id="english"></a>

# Contribute to Lumi

Open a PR against `main` for source, documentation or a new device. Describe the change, tests and untested devices. Keep hardware profiles separate from code or documentation changes. The [project license](LICENSE) applies to contributions. Preserve third-party notices.

Run `./lumi-tv/test.sh` at the repository root for Sony regression tests. See [Mac checks](lumi-mac/README.md) for the host. Use synthetic examples, review `git diff --cached` and check your commit email. [Report security issues privately](SECURITY.md).

## Add a remote

The [compatibility guide](lumi-remotes/README.en.md) explains which build has the test screen. Leave your everyday 1.0 installation in place.

Profiles cover Android 12+ devices that provide a physical voice press and release and a dedicated remote mix input. Keep the vendor's voice services enabled. Daily use does not require ADB.

**Open an issue** if the test screen is unavailable, the original assistant takes the key, release events are missing, the built-in microphone is used or the audio check fails. Avoid guessing settings for another TV.

## Verify the hardware

1. Open **遥控器兼容性**, check that **语音键优先** is on and compare the press and release indicators with a short and a long press.
2. Enter the voice check only when the screen offers it. Confirm **仅在 Mac 转写，不发送到会话**. With wireless debugging off, move away from the TV and speak a neutral phrase softly near the remote. Check the text after release. Also try silence or cancellation. Stop if speech appears to come from the wrong source.
3. This trial cannot activate normal sending. A reviewed app build and local confirmation are required. Do not send tests to a live conversation.

## Submit one profile

Fork the repository. Copy the [example](lumi-remotes/examples/demo-remote.json) to `lumi-remotes/profiles/<id>.json` and replace every sample value. Add one file per PR. Report issues with existing profiles instead of replacing them.

- Use schema 1. The ID matches the filename stem and contains 2–48 lowercase letters, digits or hyphens, starting with a letter.
- Copy the case-sensitive TV manufacturer, model and numeric Android API level from the compatibility screen.
- Copy the public hardware name, decimal VID, PID, scan code and Android key code from the same physical remote. Allowed key codes are 84, 219 and 231.
- Select `remote-submix-mixr` only after the new-remote voice trial passes. Other audio paths need separate engineering work.

Run `python3 lumi-remotes/check.py` and `python3 lumi-remotes/test_check.py`. Complete the PR checklist, marking untested items explicitly. Review the diff for privacy. Omit network addresses, serial numbers, personalized device names, photos, logs, audio, transcripts, credentials, pairing codes and conversation content. Automated checks cannot detect every personal identifier.
