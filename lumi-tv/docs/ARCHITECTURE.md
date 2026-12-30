# Lumi 1.0 通信与 Codex 接入

电视负责按键、音源校验、会话交互和桌面解码。Mac 负责本地转写、连接 Codex、任务提醒与桌面编码。电视不持有 Codex 登录凭据。日常使用无需 ADB。

[用户指南](SETUP.md) · [安装与验收](AGENT.md)

## 1　发现、配对与连接

```mermaid
flowchart LR
  TV[电视 Lumi] <-->|WSS 语音与会话| Mac[LumiLink]
  TV <-->|独立 WSS 帧与回执| Mac
  Mac <-->|标准输入输出| Swift[菜单栏与桌面]
  Mac --> ASR[SenseVoice]
  Mac <-->|文字| Codex[Codex CLI 与 App Server]
```

| 通道 | 实现与用途 |
| --- | --- |
| 局域网发现 | Mac 通过 Bonjour 发布 `_lumi._tcp`，电视通过 [Android NSD](https://developer.android.com/develop/connectivity/wifi/use-nsd) 解析。优先重用已保存的 IPv4 地址。发现信息只提供候选位置 |
| 首次配对 | Mac 生成本机证书，电视用 [Android Keystore](https://developer.android.com/privacy-and-security/keystore) 生成 P-256 签名密钥。Mac 开放 90 秒配对窗口。双方通过 `/v1/pair` 提交随机数承诺、挑战和签名，分别计算六位校验数字。用户两端确认后保存公钥与证书指纹。 |
| 日常认证 | Mac 在 TCP 48176 接收 TLS 连接，应用检查私有 IPv4 或回环来源。电视验证证书有效期、主机名和已保存的指纹。每个 WebSocket 独立签名认证，签名绑定通道、Mac 指纹、客户端公钥和两端随机数。撤销后断开现有通道，身份变化需要重新配对 |
| 控制和语音 | `/v1/link` 的二进制消息由一行 UTF-8 JSON 和可选的 PCM 组成。Mac 用 [websockets 同步服务](https://websockets.readthedocs.io/en/15.0/reference/sync/server.html)，Android 用 OkHttp。连接保活周期 6 秒，断开后退避 1、2、4、8、12 秒。清除尚未提交的音频和转写，不自动重发 |
| 只读桌面 | `/v1/view` 另建连接。只有当前控制连接收到桌面页请求、且访问标识相符时才拉帧。电视回传显示进度。控制通道断开也停止共享 |
| 电视更新 | `/v1/update` 必须有活动控制连接，且用户主动选择下载。仅提供本机打包的或本地暂存的 APK，限制 24 MiB。Android 比对 SHA-256、包名、递增版本和当前签名后交给系统安装器 |
| Mac 内部 | Swift 启动包内 LumiLink。状态与帧请求用匿名管道，菜单操作在用户专属目录里短暂传递。语音模型、Python 与动态库随应用提供。Mac 与 Codex 子进程使用本机标准输入输出 |

连接仅支持一个已配对的对端。无公网中继，未设置云端服务。发现记录可见于同一网络，不能用四位设备标记代替六位数字核对。对端通过认证后可请求查看已授权桌面、访问会话和提交任务。请只配对受信任的电视。

## 2　一次说话如何送达

1. **按下与松手。** `VoiceKeyService` 核对索尼蓝牙设备、厂商、产品和扫描码 217，匹配按下时刻与设备 ID。系统助手会话认领这次实体按键。重复按键、合成松手、取消和断开不会替代真实松手。小窗可交互时额外处理确定与返回。无障碍服务不读取窗口内容。
2. **本机音源校验。** 立即打开同一个 `VOICE_RECOGNITION` 录音实例，用 16 kHz 单声道 PCM16。未确定音源时只读取并清零。动态输入须为带 `mixr:` 的专用源，已知端口不能冲突。至少等到按下后 500 毫秒，端口稳定 100 毫秒并排空 1600 个样本，再丢弃约 50 毫秒缓冲。静音、内置麦克风和未知输入不通过。前后校验每块音频。失去路由时停止读取并等待最多 300 毫秒的真实松手，超时取消。120 秒为异常保护上限。
3. **自检。** `micTest` 只调用 Mac 转写器，返回 `micCheck` 文本，不创建待提交的转写。该路径不发送给 Codex。普通麦克风是另一个手动入口。
4. **本机转写。** 松手后才将音频交给 Mac。`sherpa-onnx` 加载 SenseVoice int8，中文模式，长录音按静音位置分段。语音界面活跃时预热，离开后约 90 秒释放。Lumi 不将原始语音交给 Codex。Codex 接收转写后的文字，后续网络访问和数据处理取决于 Codex 账户及该会话的设置。
5. **匹配请求。** 协议 `v=1` 通过 `session` 标记本次界面或小窗访问，`id` 标记一次输入，`target` 标记当前会话。Mac 只接受 60 秒内、同一请求且尚未使用的转写。语音键路径自动提交 `approve`，切换会话后过期输入作废。这里的 `approve` 仅表示发送转写，工具审批另走 `decision`。
6. **展示。** 回复经 `tv_text.py` 处理，电视 `ReplyText` 排版分页。前台可选 `approveVoice`，Mac 用 `say` 的 Tingting 声音和 FFmpeg 合成，默认关闭。跨应用小窗始终静音。

| 事件 | 可以确认什么 | 电视表现 |
| --- | --- | --- |
| `transcript` | Mac 已转写 | 按原装键松开后自动提交，发送前可取消 |
| `received` | Mac 桥接已收到小窗提交的有效转写，尚不能证明任务已经启动 | 收起输入卡，交还按键 |
| `accepted` | 已匹配到原会话中的本轮任务 | 暂不显示过程消息。临时问答没有这一步 |
| `answer` / `notice` | 临时回答、前台答复，或当前会话的完成、失败、待确认、确认解除 | 完成摘要最多 48 字、三行，超长加省略号。结果小窗 10 秒后收起。确认解除时可提前收起 |

通知只关注当前目标，后台没有订阅整个 ChatGPT 账号的所有消息。`commentary` 和增量输出不逐条弹窗。发送队列中超过 10 秒的旧提醒会丢弃。摘要对部分敏感关键词做隐藏，不能保证覆盖所有隐私信息。

## 3　Codex 如何接入

### 临时问答

`bridge.ask_codex` 在临时目录调用 PATH 下的 `codex exec --ephemeral --sandbox read-only`，通过标准输入传入中文问题和最近最多三轮问答。调用时忽略用户配置，禁用搜索、Shell、应用、插件等工具。切换访问或闲置超过 180 秒后清空该段上下文。没有选择会话且未配置默认会话时，使用这个入口，不会自动创建持久项目线程。

### 已有项目会话

`codex_link.Rpc` 优先使用 `/Applications/ChatGPT.app/Contents/Resources/codex-cli/CodexCLI.app/Contents/MacOS/codex`，该文件不存在时再找 PATH 中的 `codex`。子进程运行 `codex app-server --listen stdio://`。Lumi 通过标准输入输出交换逐行 JSON-RPC 消息。电视只使用短期选择键，无需持有登录凭据。协议背景见 [Codex App Server 文档](https://developers.openai.com/codex/app-server/)。

| 阶段 | 本机调用 | 约束 |
| --- | --- | --- |
| 选会话 | `thread/list` → `thread/read` → `thread/turns/list` 和 `thread/items/list` | 每页取 6 项，按更新时间排序，排除已归档、临时、子线程和附属线程。显示标题或预览、项目名和时间。换页会更新选择键 |
| 开始一轮 | `thread/resume` → `turn/start` | 重查目标、工作目录、忙闲以及末轮 ID。拒绝无限制的 `dangerFullAccess` 或 `externalSandbox`。只提交一次并关联客户端消息 ID |
| 已有其他写入者 | `thread/queue/list` → `thread/queue/add` | 只在明确的 active writer 冲突且原线程空闲时尝试。核对目录、提供方和保存的受限策略，队列非空不追加。按客户端消息 ID 查找确切轮次。约 36 秒仍无法确认启动时提示核对，不重发 |
| 获取结果 | `item/completed`、`turn/completed` 或跟踪原拥有者的轮次 | 正常提交只匹配该线程与轮次的最终回复。另有约 2.5 秒一次的观察循环，只关注当前选中线程，空闲且文件无变化时跳过 |
| 用户确认 | 进程内请求键 + 选项键 + `decision` | 可显示部分单次命令审批与非敏感单选题。文件更改、额外权限、外部授权等不能在电视盲批。其他客户端持有的请求按提示回 Mac 处理 |

按确定进入会话和批准命令是两个动作。提醒超时不批准，失效请求不可重用。**接到已有项目线程后，用户说的话可能触发真实的项目操作。** 实际执行边界由该线程和 Codex 的权限策略决定。

<a id="default"></a>
### 默认会话

- 新装不附带用户的默认线程。手动选择（含临时问答）在同一 Mac 桥接进程内优先，短时断线重连仍保留，重启后重新检查本机默认绑定。
- 确实需要固定时，先由用户在 Mac 明确选定目标，核对未归档线程及绝对工作目录。仅在本机 `~/Library/Application Support/Lumi/build/default-thread.json` 保存三个字段。`uid` 取自 `build/lan/peer.json` 中的设备绑定，`id` 为该线程 UUID，`cwd` 为对应绝对工作目录。限制为当前用户读写，勿纳入源码、示例和日志。无明确目标就保持文件不存在。
- 绑定校验失败会要求手选，不能按标题猜测。默认绑定及其他客户端占用线程时可能只读查询 `CODEX_HOME` 下的 `state_5.sqlite`（默认 `~/.codex`）。不修改状态库或写入锁。应用内置 CLI、PATH 中的 CLI、队列接口和状态库格式都可能独立变化。

## 4　Mac 桌面画面

`DesktopActivity` 每次进入生成新的访问标识，Mac 收到桌面请求后按需采集。Swift 通过 ScreenCaptureKit 采集选定显示器，VideoToolbox 低延迟硬件编码 H.264，电视交给 MediaCodec 和 SurfaceView 显示。摄像头、系统音频和鼠标键盘控制都不在这条通道中。

| 维度 | 当前实现 |
| --- | --- |
| 尺寸与频率 | H.264 横屏最高 3840 × 2160，目标上限 30 帧/秒。保持比例，不放大小屏。JPEG 长边最高 2048，采集上限 12 帧/秒 |
| 流量控制 | 电视回传已显示帧计数。视频最多 4 帧在途，JPEG 最多 2 帧。视频目标在 6 到 30 Mbps 间调整，编码器还会按分辨率限制。编码前只保留最新采集帧，静态画面可以不发新帧 |
| 降级 | 视频无法解码或回执超时可切换到 JPEG。视频与 JPEG 均通过加密直连传输 |
| 退出 | 电视离开页面、失去焦点、Mac 锁屏或睡眠、用户暂停或停止、约 2.5 秒没有拉帧时停止。仅查看，缩放和平移在电视端完成 |

## 5　应用与本机数据

| 位置 | 用途 |
| --- | --- |
| `~/Applications/Lumi.app` | Mac 菜单栏程序，包标识 `home.tvvoice.Lumi`。蓝色应用图标来自 `assets/icon.png` 构建出的 `Lumi.icns`，共享状态由文字标明 |
| `~/Library/LaunchAgents/home.tvvoice.Lumi.plist` | 可选的登录项，供 macOS 在当前用户登录时启动 Lumi |
| `~/Library/Application Support/Lumi/build/` | `lan/` 只存本机身份和设备绑定，`default-thread.json` 存可选的默认会话，`status.json` 提供脱敏状态 |

「返回上个应用」通过 Android 返回栈完成，不查询最近使用记录。若电视固件无法开放遥控器专用音源，自检会失败。未支持控制 Mac 的键盘鼠标，也没有订阅任意 ChatGPT 会话的通知。
