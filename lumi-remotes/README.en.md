# Lumi Remotes

[简体中文](README.md) · [Contribute](../CONTRIBUTING.md#english) · [Report a device](https://github.com/xiaoyang4011/lumi/issues/new/choose) · [Licensing](../NOTICE)

Add support for an Android TV remote in Lumi. This directory contains hardware profiles, offline validation tools and contribution instructions. **Anyone with a TV and a remote can file a compatibility report.**

| Status | Coverage |
| --- | --- |
| Verified built-in support | Sony BRAVIA 7 on Android 14 with its original Bluetooth voice remote. The app reserves this path and community profiles cannot override it |
| [Community profiles](profiles/) | Each file covers one exact TV, Android API level and remote combination. An empty directory means no community profiles have been accepted yet |
| [Example](examples/demo-remote.json) | A fictional device used for validation tests |

The [stable release](https://github.com/xiaoyang4011/lumi/tree/v1.0.0) has the Sony voice self-check. The broader **遥控器兼容性** screen is in the [compatibility branch](https://github.com/xiaoyang4011/lumi/tree/feature/remote-compatibility). Use a spare device for test builds. Keep your original signing keys and pairing.

## Try your remote

1. In a Lumi TV build with the compatibility screen, open **设置 → 遥控器兼容性**. Hold the voice key for two seconds, then release it without speaking. If your build lacks the screen or your TV delivers no release event, [file a report](https://github.com/xiaoyang4011/lumi/issues/new/choose).
2. Check whether the press and release indicators match your actions. When the screen shows **可以试收音**, choose **语音自检**. Speak only when the screen says **仅在 Mac 转写，不发送到会话** (Mac transcription only). Use a neutral phrase.
3. Follow the [contribution guide](../CONTRIBUTING.md#english) to add one JSON profile under `profiles/`. Share only hardware matching fields and pass or fail results.

## Local validation

Python 3.9 or later, standard library only. Run these offline commands from the repository root. No TV or account is required.

```sh
python3 lumi-remotes/check.py
python3 lumi-remotes/test_check.py
```

Contribute to `main`. Maintainers bring reviewed changes into the compatibility branch, which compiles the local catalogue and runs Sony regression tests. Installed apps never pull profiles from this repository. Each new combination needs a build containing the profile and explicit local confirmation after a successful voice self-check.

Lumi is licensed under [Apache-2.0](../LICENSE). The original Lumi Remotes material retains its [MIT notice](LICENSE).
