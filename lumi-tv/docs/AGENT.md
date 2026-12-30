# Lumi 1.0 安装与验收

Mac 和电视端均为 1.0.0（构建 100）。Mac 应用标识为 `home.tvvoice.Lumi`，电视包名为 `home.tvvoice`。安装后两端通过局域网加密直连。

## 1　确认设备和权限

- 使用 Apple 芯片 Mac、macOS 14 或更高版本和 Android 12 或更高版本的电视。索尼 BRAVIA 7 使用原装蓝牙语音遥控器。两端需要接入同一个可信 IPv4 局域网，允许 Bonjour 和 Lumi 使用 TCP 48176。无需公网端口映射。
- 在 Mac 运行 `codex login status`，需要登录时请用户执行 `codex login`。已有项目会话需要本机 Codex 支持 `app-server`。
- 保留已有安装位置、签名、配对、登录项和默认会话。若两端已显示加密直连，可直接[验收](#check)。不要向仓库、日志或交付包写入网络地址、配对码、令牌、密钥、录音或会话内容。

<a id="signing"></a>
## 2　准备安装包

有可信安装包时，在交付目录执行 `shasum -a 256 -c SHA256SUMS`，确认通过后跳到第 3 节。

从源码构建需要 Xcode、Python 3.11、JDK 17、Android SDK Platform 34、Build-Tools 36.0.0、OpenSSL 和 zip。首次构建会下载并校验电视端依赖和语音模型。

- Mac 签名使用 `LUMI_SIGNING_IDENTITY` 或本机 `~/Library/Application Support/Lumi/build/signing-identity` 指定的 Apple Development 身份。两者都未配置时仅做本地临时签名。
- 电视签名使用 `LUMI_TV_KEYSTORE`、`LUMI_TV_PASSWORD_FILE` 和可选的 `LUMI_TV_KEY_ALIAS`。首次构建默认在 `~/.local/share/lumi-tv/` 创建开发密钥。已有安装请沿用同一密钥。签名不匹配时停止覆盖，保留应用和数据。

从仓库根目录执行。先构建电视端，Mac 打包时会包含相邻目录里的 APK。

```sh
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

## 3　安装两端

打开 DMG，把 Lumi.app 拖到 `~/Applications/`，从该位置启动并允许本地网络访问。仅在用户需要登录自启且已经从源码构建时，退出 Lumi 后运行 `./lumi-mac/mac/install-service.sh`。

把 `Lumi-TV-1.0.0.apk` 复制到 U 盘，插入电视后在文件管理器中安装。只为可信来源临时允许安装。安装成功后跳到[配对与授权](#pair)。

<a id="adb"></a>
## 4　可选的无线 ADB 安装

无法使用 U 盘或电视隐藏了默认助手选项时使用。Mac 需安装 Android SDK Platform-Tools。在电视的「设置 → 系统 → 关于」中连续按系统版本号，打开「开发者选项 → 无线调试」。

以下命令在仓库根目录的同一个本机终端中运行。使用预编译包时将 `LUMI_TV_APK` 指向实际文件。

```sh
export ADB="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}/platform-tools/adb"
export LUMI_TV_APK="$PWD/lumi-tv/dist/Lumi-TV-1.0.0.apk"
```

首次使用时选择「使用配对码配对设备」。让用户在交互式终端输入弹窗中的地址和配对端口，再按 ADB 提示输入一次性配对码。已配对可跳过此步。

```sh
printf '配对弹窗中的 IP:端口  '
read -r PAIR_ENDPOINT
"$ADB" -P 5048 pair "$PAIR_ENDPOINT"
unset PAIR_ENDPOINT
```

关闭弹窗，改用**无线调试主页**上的连接端口。核对用户指定的设备、型号和 Android 用户。不要自动选择第一台设备。

```sh
printf '无线调试主页中的 IP:端口  '
read -r TV_ENDPOINT
export TV_ENDPOINT
"$ADB" -P 5048 connect "$TV_ENDPOINT"
"$ADB" -P 5048 -s "$TV_ENDPOINT" get-state
"$ADB" -P 5048 -s "$TV_ENDPOINT" shell getprop ro.product.model
"$ADB" -P 5048 -s "$TV_ENDPOINT" shell am get-current-user
```

确认状态为 `device` 且目标正确后安装，已有相同安装包时可跳过。看到 `Success` 后让用户打开 Lumi。

```sh
"$ADB" -P 5048 -s "$TV_ENDPOINT" install -r "$LUMI_TV_APK"
```

<a id="pair"></a>
## 5　配对与授权

1. **配对。** 在 Mac 菜单栏选择「允许配对（90 秒）」。电视选择相同四位标记的 Mac，点「开始配对」。由用户核对两端六位数字，相同才在电视选「数字一致」，在 Mac 确认。Lumi 与 ADB 分别配对。
2. **语音键。** 让用户在电视允许麦克风，选 Lumi 为默认助手，再在无障碍设置中启用「Lumi · 语音键优先」。保留其他无障碍服务。
3. **跨应用提醒。** 用户需要提醒时，允许 Lumi 显示在其他应用上层并开启会话提醒。
4. **只读桌面。** 用户需要投屏时，在 Mac 菜单栏选「授权屏幕录制」。让用户只为已安装的 Lumi 授权，按系统提示重新打开。

若找不到默认助手选项，先按第 4 节连接 ADB。助手脚本仅适用于已核对的 BRAVIA 7（`BRAVIA 4K AE2`、用户 `0`）。运行以下命令查看当前助手。

```sh
./lumi-mac/切换电视助手.command --check
```

仅在原助手可恢复且用户同意时运行 `./lumi-mac/切换电视助手.command`。输入 `1` 选择 Lumi，`2` 恢复索尼助手，直接回车取消。助手未知时保留原状。

<a id="check"></a>
## 6　验收与停用

- **连接。** Mac 菜单栏显示「电视已连接 · 加密直连」。日常使用可以关闭无线调试。
- **语音。** 进入电视的「遥控器语音自检」，确认「仅在 Mac 转写，不发送到会话」。让用户按住语音键，等「正在听」后说一句话，松手核对文字，选择「结束自检」。不要向真实会话发测试消息。
- **提醒和桌面。** 在授权范围内选择「试显示 10 秒提醒」检查自动收起。查看真实桌面前先确认允许展示，按返回退出后核对 Mac 已停止共享。
- **交付。** 说明已完成和未验证的功能。需要停用时，按[用户指南](SETUP.md#disconnect)解除配对、恢复助手。用登录项安装的用户可运行 `./lumi-mac/关闭登录自启.command` 关闭自启。
