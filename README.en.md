<p align="center">
  <img src="lumi-mac/assets/icon.png" width="92" height="92" alt="Lumi">
</p>
<h1 align="center">Lumi</h1>
<p align="center">
  Talk to Codex on your Mac with your TV remote.
</p>
<p align="center">
  <a href="README.md">简体中文</a> · <strong>English</strong>
</p>

https://github.com/user-attachments/assets/adc704bb-5ddc-42df-9f70-8584279b8a1a

**[▶ A weekend with Lumi](https://github.com/user-attachments/assets/adc704bb-5ddc-42df-9f70-8584279b8a1a)** · 24 seconds, with fictional conversations and sample data.

Hold the voice button while watching a show. When the corner card says **正在听** (Listening), speak and release to send. The card closes when your Mac acknowledges the message. It returns when the task finishes, fails, or needs your approval. Press **OK** to open the conversation or keep watching and let the card disappear after **10 seconds**.

| What you have | Where to start |
| --- | --- |
| Lumi 1.0 already installed | [Test your remote](#check) |
| A Mac DMG and a TV APK | [Install and pair](#pair) |
| A fresh clone of this repository | [Build both apps](#build) or [ask an agent to help](#agent) |

**Devices.** Use an Apple silicon Mac running macOS 14 or later with a signed-in Codex CLI. The TV app requires Android 12 or later. We tested a Sony BRAVIA 7 running Android 14 with the original Bluetooth voice remote. Other models may handle the voice button and microphone differently.

**Network and language.** Keep both devices on the same trusted local network and keep the Mac awake. Once paired, Lumi uses an encrypted direct connection. You can turn off wireless ADB for everyday use. Lumi 1.0 uses a Chinese interface and Chinese speech recognition. This guide includes the exact labels you will see.

> **Remote compatibility test branch.** This APK shares the stable package name. Use [main](https://github.com/xiaoyang4011/lumi) for everyday use and keep your original installation.

<a id="pair"></a>
## Install and pair

1. **Start Lumi on your Mac.** Run `codex login status` in Terminal. If needed, sign in with `codex login`. Open the DMG, drag `Lumi.app` to `~/Applications/`, and launch it from there. Allow Local Network access when prompted.
2. **Install the TV app.** Copy `Lumi-TV-1.0.0.apk` to a USB drive. Plug it into the TV and open the APK in a file manager. You can also [install over wireless ADB](#adb).
3. **Open a pairing window.** Click Lumi in the Mac menu bar. Note the four-character device label and choose **允许配对（90 秒）** (Allow pairing for 90 seconds).
4. **Select the Mac on your TV.** The connection page opens on first launch. To return to it, open Settings → **连接 Mac 与更新** (Connect Mac and updates). Find the matching device label and press **开始配对** (Start pairing).
5. **Compare the six digits on both screens.** Only if they match, choose **数字一致** (Numbers match) on the TV and confirm in the Mac menu. Look for **电视已连接 · 加密直连** (TV connected over an encrypted link) on the Mac.

The short device label identifies a Mac in the list. The six digits verify this pairing. Android wireless debugging uses a separate pairing code.

### Choose permissions by feature

| Feature | What to enable |
| --- | --- |
| Remote microphone | Pair the remote over Bluetooth and grant Lumi microphone access. Select Lumi in **默认助手设置** (Default assistant). In Android Accessibility, enable **Lumi · 语音键优先** (Voice button priority). |
| Corner cards over other apps | Allow Lumi to display over other apps. Enable conversation alerts and try **试显示 10 秒提醒** (Show a 10-second test alert). |
| Read-only Mac desktop | Select **授权屏幕录制** (Allow screen recording) in the Mac menu and grant the permission to the installed copy of Lumi. Skip this if you only need voice. |

<a id="check"></a>
## Test the remote before sending anything

1. Open Settings → **遥控器语音自检** (Remote voice test) on the TV. Check for **仅在 Mac 转写，不发送到会话** (Transcribe on Mac only).
2. Hold the voice button. Wait for **正在听**, say a short sentence in Mandarin such as “今天天气不错” (The weather is nice today), then release. Seeing the transcript verifies the microphone, button release, local connection, and Mac transcription.
3. Choose **结束自检** (End test). Open **选择会话** to select an existing Codex conversation or choose **临时问答** for a temporary question. **In normal mode, releasing the button submits your message.** A project conversation can perform real actions. Press Back before sending to cancel.

The Mac transcribes audio locally. Codex receives text when you submit a message. Approval requires a separate decision. Opening an alert or letting it expire cannot approve a request.

Open **Mac 桌面** for a read-only view of the desktop. Press OK to zoom, use the arrow keys to pan, and press Back to leave. Anyone watching the TV can see the shared screen.

<a id="agent"></a>
## Ask an agent to help

Open the whole repository on the Mac and give your agent this prompt.

```text
Read README.en.md and lumi-mac/docs/AGENT.md from the repository root.
Guide me through Lumi 1.0 setup in English. Check for an existing installation
and preserve its signing identity, pairing, and default conversation.
Use trusted packages if available. Otherwise build the TV app first, then
the Mac app. Use wireless ADB only if needed. Leave sign-in, pairing code
comparison, and system permissions to me. Keep addresses, secrets, and
conversation content out of the repository. Verify with the remote voice
test and a sample alert. Never send test messages to my real conversations.
Tell me what passed, what remains untested, and how to revoke access.
```

<a id="build"></a>
## Build from source

A single clone includes both apps. There are no submodules. Build products and personal settings stay on your machine.

Install Xcode, Python 3.11, JDK 17, Android SDK Platform 34, and Build-Tools 36.0.0. For an existing installation, keep the same [TV signing key](lumi-tv/README.md) and [Mac signing identity](lumi-mac/docs/AGENT.md#signing). The first build downloads dependencies and a speech model.

Run this from the repository root. Building the TV app first lets the Mac packaging script include the APK from the adjacent directory.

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

Find the DMG, APK, and offline guide in `lumi-mac/build/distribution/`, then [install and pair](#pair). The commands build and verify the packages without replacing your running apps.

<a id="adb"></a>
## Optional wireless ADB setup

<details>
<summary>Expand if USB installation is unavailable, or the TV hides the default assistant setting</summary>

Install Android SDK Platform-Tools on the Mac. On the TV, open Settings → System → About and press the OS build number repeatedly to enable Developer options. Open Wireless debugging → Pair device with pairing code.

Use one terminal session at the repository root. Set the ADB path first. If already paired, skip to the connection step.

```bash
ADB="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}/platform-tools/adb"
```

For first-time pairing, enter the address and port from the pop-up. Enter the one-time code only when ADB prompts you.

```bash
printf 'IP:port from the pairing pop-up  '
read -r PAIR_ENDPOINT
"$ADB" -P 5048 pair "$PAIR_ENDPOINT"
unset PAIR_ENDPOINT
```

Close the pop-up. Use the address and connection port on the **main Wireless debugging screen**. The two ports usually differ.

```bash
printf 'IP:port from the main Wireless debugging screen  '
read -r TV_ENDPOINT
"$ADB" -P 5048 connect "$TV_ENDPOINT"
"$ADB" -P 5048 -s "$TV_ENDPOINT" shell getprop ro.product.model
```

Verify the selected TV and any existing app's signing identity. Adjust the APK path if you received a prebuilt package.

```bash
"$ADB" -P 5048 -s "$TV_ENDPOINT" install -r lumi-tv/dist/Lumi-TV-1.0.0.apk
```

If the firmware hides assistant selection, the following check reports the current assistant on the supported BRAVIA 7. It does not change the setting.

```bash
export ADB TV_ENDPOINT
./lumi-mac/切换电视助手.command --check
```

If you recognize the current assistant and want to switch, run the same script without `--check`. Choose `1` for Lumi, `2` to restore Sony, or Enter to cancel. After [pairing Lumi](#pair) and [testing the remote](#check), you can disable wireless debugging. Keep pairing codes and addresses out of Git.

</details>

## Troubleshooting

| Symptom | First check |
| --- | --- |
| The Mac is missing | Check Local Network permission, guest network isolation, and the Mac menu bar. Open a fresh 90-second pairing window. |
| The voice key opens a streaming app's search | Check the default assistant and voice button priority. Run the remote test again. |
| Text appears but no reply arrives | Voice test mode only transcribes. In normal mode, check Codex sign-in, pending approvals, and whether the conversation is busy. Check the thread before resending. |
| Switching devices | Use **移除已配对电视** on the Mac and **解除配对** on the TV, then pair the new device. |

## Project resources

The detailed component guides are in Chinese.

[Mac app](lumi-mac/README.md) · [TV app](lumi-tv/README.md) · [User guide](lumi-mac/docs/SETUP.md) · [Agent setup](lumi-mac/docs/AGENT.md) · [Architecture](lumi-mac/docs/ARCHITECTURE.md)

## Remote support and contributions

[Stable 1.0 source](https://github.com/xiaoyang4011/lumi/tree/v1.0.0) keeps the built-in Sony handler. [Lumi Remotes](lumi-remotes/README.en.md) contains the catalogue and validation tools. Other devices can be tested on the [compatibility branch](https://github.com/xiaoyang4011/lumi/tree/feature/remote-compatibility). Installed copies of Lumi do not download profiles.

[Report a device](https://github.com/xiaoyang4011/lumi/issues/new/choose) · [Contribute code or a profile](CONTRIBUTING.md#english) · [Report a security issue](SECURITY.md). Use fictional examples and omit credentials, logs and conversations.

## License

Lumi uses the [Apache License 2.0](LICENSE), including the patent grant in section 3. The original Lumi Remotes material retains its [MIT notice](lumi-remotes/LICENSE). See [attributions](NOTICE).
