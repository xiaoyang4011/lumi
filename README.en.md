# Lumi Remotes

[简体中文](README.md) · [Contribute](CONTRIBUTING.md#english) · [Report a device](https://github.com/xiaoyang4011/lumi-remotes/issues/new/choose) · [MIT](LICENSE)

Add support for an Android TV remote in Lumi. This repository contains hardware profiles, offline validation tools and contribution instructions. **Anyone with a TV and a remote can file a compatibility report.**

| Status | Coverage |
| --- | --- |
| Verified built-in support | Sony BRAVIA 7 on Android 14 with its original Bluetooth voice remote. The app reserves this path and community profiles cannot override it |
| [Community profiles](profiles/) | Each file covers one exact TV, Android API level and remote combination. An empty directory means no community profiles have been accepted yet |
| [Example](examples/demo-remote.json) | A fictional device used for validation tests |

## Try your remote

1. In a Lumi TV build with the compatibility screen, open **设置 → 遥控器兼容性**. Hold the voice key for two seconds, then release it without speaking. If your build lacks the screen or your TV delivers no release event, [file a report](https://github.com/xiaoyang4011/lumi-remotes/issues/new/choose).
2. Check whether the press and release indicators match your actions. When the screen shows **可以试收音**, choose **语音自检**. Speak only when the screen says **仅在 Mac 转写，不发送到会话** (Mac transcription only). Use a neutral phrase.
3. Follow the [contribution guide](CONTRIBUTING.md#english) to add one JSON profile under `profiles/`. Share only hardware matching fields and pass or fail results.

## Local validation

Python 3.9 or later, standard library only. These commands work offline without a TV or account.

```sh
python3 check.py
python3 test_check.py
```

A maintainer reviews the data, imports the profile and runs regression tests before release. Installed apps never pull profiles from this repository. Each new combination needs a build containing the profile and explicit local confirmation after a successful voice self-check.

The MIT license applies only to the contents of this repository.
