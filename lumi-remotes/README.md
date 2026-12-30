# Lumi Remotes

[English](README.en.md) · [适配指南](../CONTRIBUTING.md) · [报告机型](https://github.com/xiaoyang4011/lumi/issues/new/choose) · [许可说明](../NOTICE)

为 Lumi 添加 Android 电视遥控器支持。这里提供机型配置、离线校验工具和贡献流程。**如果你只有电视和遥控器，也可以通过 Issue 报告机型。**

| 当前状态 | 说明 |
| --- | --- |
| 已验证的内置支持 | Sony BRAVIA 7、Android 14、原装蓝牙语音遥控器。该支持由应用保留，社区配置无法替换 |
| [社区配置](profiles/) | 每个文件对应一种电视、Android API 和遥控器组合。空目录表示还没有收录的社区机型 |
| [示例](examples/demo-remote.json) | 虚构硬件，仅用于说明字段和运行测试 |

[稳定版 1.0](https://github.com/xiaoyang4011/lumi/tree/v1.0.0) 提供索尼语音自检。「遥控器兼容性」页面在[适配分支](https://github.com/xiaoyang4011/lumi/tree/feature/remote-compatibility)中。请用备用设备测试，保留日常设备的签名和配对。

## 我想适配自己的遥控器

1. **查看按键。** 在带有「遥控器兼容性」功能的 Lumi TV 中打开「设置 → 遥控器兼容性」。按住语音键两秒再松开，先不要说话。若没有此页面或收不到松手事件，直接[报告机型](https://github.com/xiaoyang4011/lumi/issues/new/choose)。
2. **验证收音。** 观察按下与松手是否符合实际。看到「可以试收音」后进入「语音自检」。只在页面明确显示「仅在 Mac 转写，不发送到会话」时进行语音测试。请用无敏感内容的短句。
3. **提交 PR。** 参照[贡献指南](../CONTRIBUTING.md)在 `profiles/` 添加一个 JSON。只提交硬件匹配字段和测试结论。

## 本地校验

需要 Python 3.9 或更高版本，仅用标准库。在仓库根目录运行以下命令，无需连接电视或登录账号。

```sh
python3 lumi-remotes/check.py
python3 lumi-remotes/test_check.py
```

请向 `main` 提交 PR。维护者将审核过的变更合入适配分支，编译本地配置并执行索尼回归测试。已安装的 Lumi 不会从本仓库在线加载配置。新设备须使用包含该配置的版本，并在本机自检通过后确认启用。

Lumi 采用 [Apache-2.0](../LICENSE)，原适配库的 [MIT 声明](LICENSE) 予以保留。
