# 相较于上游 0.3.0 的进化（Evolution since upstream 0.3.0）

> **本文只讲一件事**：本项目从一个开源参考项目 fork 而来，那个参考项目发布的版本是 **0.3.0**（`SmartisanMusic-Revived-0.3.0`，versionCode 6）。本文记录**我们在这个起点之上，比它多做了什么、改了什么**。
>
> **与版本更新日志区分**：本文是「相对上游的净增量/差异」，是跨整个项目的能力对比；逐版本的迭代史（1.4.10 → 1.4.57 每个版本改了什么、修了什么 bug）在 [`CHANGELOG.md`](CHANGELOG.md) 与 [`docs/锤子音乐-完整更新日志.md`](docs/锤子音乐-完整更新日志.md)。前者回答「我们和上游有什么不一样」，后者回答「我们自己一路改了哪些版本」。

## 起点与现状

| | 上游 0.3.0（fork 起点） | 本项目当前 |
|---|---|---|
| versionName / versionCode | 0.3.0 / 6 | 1.4.57 / 121 |
| applicationId | `app.smartisanmusic.revived` | `cn.chuizi.music` |
| 主源码文件数（kt/java） | 158 | 约 360 |
| 原生库（jniLibs） | 无 | BASS + BASS FX/MIX/FLAC + ffmpeg 全家桶 |
| 顶层模块 | data / launcher / platform / playback / ui | 上述 + **diagnostics（新增）+ online（新增）** |

跨 0.3.0 → 1.4.57，源码净增约 200 个文件。以下按能力域说明**上游 0.3.0 完全没有、由本项目新增或重写**的部分（逐项均以源码比对核实：所列能力在上游 0.3.0 中的检索命中数为 0）。

---

## 一、发烧音频链路（上游 0.3.0 无任何相关代码）

上游 0.3.0 只有一条普通的 Media3/ExoPlayer 播放链路。本项目重建了完整的发烧级音频栈：

- **三套真实播放引擎 + 运行时切换**：`official` / `stream` / `direct` 三套解码前端与播放引擎（`OfficialDecodeFrontend`、`StreamDecodeFrontend`、`DirectDecodeFrontend`、`FlavorDecodeFrontend` 门面分派），由 `EngineModeStore` 支持设置里切换、重启生效。上游只有单一引擎。
- **USB DAC 独占输出**：`UsbExclusiveAudioSink`、`UsbDac`、`UsbExclusiveGuard`、`UsbZeroLossStore`、`BitPerfectAudio` —— 独占 UAC 会话、零损失位完美输出、权限丢失重弹授权与重建。上游 0.3.0 完全没有 USB 音频概念。
- **硬件音量与验证**：`UsbVolume`、`UsbVolumeProbe`、`UsbVolumeMode`、`SmoothVolumeHandoff` —— 硬件音量探测/写入/读回闭环、音量验证测试音、软硬件增益平滑接力。上游无此能力。
- **DSD / 高解析 / APE / ALAC 冷格式转码**：`ApeTranscoder`、`DsdFilter`、`HiResWavExtractor`、`AudioFormatProbe`、`FormatCache`、`FlacSeekTablePatcher` —— DSD64→PCM 低通降采样、冷格式离线落盘 FLAC、ALAC 高解析探测回退、FLAC 索引自愈。上游 0.3.0 无转码链、无 native 解码库。
- **BASS 音频引擎**：`BassEngine`、`BassDspConfig`、`BassPcmDataSource`、`BassCrossfadeMixer/Queue` —— 基于 BASS SDK 的进程内解码与 DSP。上游无任何 native so。
- **ReplayGain 响度归一**：`ReplayGainReader`、`LufsMeter`、`GainMonitor`、`PlaybackFormatBus` —— 读取轨道/专辑增益、LUFS 分析、增益监控。
- **智能过渡 / 无缝播放**：`SmartCrossfadeController`、`SmartCrossfadeStore`、`PcmCrossfadeMixer`、`BassCrossfadeMixer`、`PlaybackSeamCurve`、`TunableLoadControl` —— gapless 优先、随机播放才交叉淡化、可调缓冲。上游 0.3.0 无交叉淡化/无缝能力。
- **音效**：`SaltEqCatalog`、`SaltEqPresets`、`PcmDsp`、`PcmDspAudioProcessor`、`MorvaniumAnalyzer`、`ListeningInsights` —— 自定义均衡曲线、PCM DSP、“爆豆音/唱盘音效”等增强。上游虽有简易音效入口，但无此套 DSP 实现。

## 二、诊断与可观测性（上游 0.3.0 完全无 diagnostics 模块）

本项目**整块新增 `diagnostics` 顶层模块**，把真机排障变成可闭环的工程能力：

- `AppLog`、`LogExporter`、`DiagnosticsSnapshot`、`DecodeDiagnostics`、`PlaybackDiagnostics`、`PlaybackAnalytics`、`PlaybackIntentAudit`、`DecodeRouter`、`DecodeRoute` —— 结构化日志、日志导出、解码链路可观测、播放意图审计。
- `CrashRecoveryFlag`、`ExitInfoCapture`、`PositionGate`、`PlaybackPolicy` —— 崩溃恢复标记、ExitInfo 采集、位置门控、播放策略护栏。
- 大量 V1xx 契约测试（`V134ContractTest` … `V140ContractTest`）与 Roborazzi 快照测试，把关键判据固化为回归。上游 0.3.0 无对应测试体系。

## 三、元数据治理（上游 0.3.0 不清洗、且无法手动修正）

- `MetadataSanitizer`、`SongTagEditor`、`TagOverrideStore`、`SuspiciousTagBackfill`、`UnscannedTagBackfill`、`MediaIdRemapper`、`TrackInfoOverlays` —— “歌手-歌名”拆分清洗、可疑标签回填、内嵌标签读取、覆盖层、编辑歌曲信息弹窗并回写 MediaStore。
- 经查证：上游 0.3.0 对元数据**纯用 MediaStore 原生字段**，无清洗、无编辑弹窗、无回写覆盖层，冷格式脏标签“原样显示且改不了”。这是本项目专门针对真机反馈补上的一整块能力。

## 四、主题与视觉（上游 0.3.0 仅浅色）

- `MonetColors`、`MonetStore`、`MonetSurface`、`ColorTheme`、`ColorThemeStore`、`ColorThemeSettingsPage`、`ThemeAccents`、`M3Palette`、`PerElementColors`、`StatusBarStyleStore`、`ImmersiveChrome`、`BottomChromeShadow`、`ScrollFadeEdge` —— 18 套 M3 色彩主题、莫奈取色与背景莫奈化、深色模式（上游 0.3.0 无深色模式）、逐元素配色、沉浸式系统栏。
- `Marquee`、`SmartisanCaret`、`CaretShape`、`IconNameHint`、`StartupSplash` —— 文字滚动、渐变过渡开关小三角、图标提示、启动闪屏等交互细节。
- 深色视觉由 `tools/generate_night_drawables.py` 从原版位图按 alpha 等比压暗/反白生成，可重复执行。

## 五、资料库与交互增强

- `AlphabetQuickBar`、`SectionLetterHeader/List`、`SongSortPreference`、`FileScanSettingsStore`、`SongListMemoryStore`、`ListeningMemoryStore` —— 字母快捷栏、分组、排序偏好、扫描设置、记忆列表。
- `ChuiziCustomNotificationProvider`、`PlaybackNotification` —— 自定义媒体通知（白边/高度/模式键/点击去向多轮打磨）。
- 隐藏场景体系、多选、滑动操作、播放统计等在原版基础上按现代触摸与生命周期重做。

## 五点五、在线音乐（上游 0.3.0 完全无 online 模块）

上游 0.3.0 是纯本地播放器，没有任何在线音源、登录、插件或网络能力。本项目新增整个 `online` 顶层模块：

- **双原生源**：`BiliSource`、`NeteaseSource`（及 `BiliWbiSigner`、`BiliIdConverter`、`NeteaseCrypto`）以 Kotlin 随包内置，支持搜索、歌单、收藏夹、在线取流、扫码 / Cookie 登录与收藏夹管理；`SourceRegistry` 做同名去重与原生优先。
- **在线播放桥**：`OnlinePlaybackBridge`、`OnlineStreamCache`、`OnlineScrobbler` —— 并发取流保序、丢弃过期请求、失败明确报错、后台原位换真身入队、流落盘缓存。
- **字幕歌词**：B站字幕 `from` 时间轴转 `[mm:ss.xx]`，`NowPlayingLyricsRepository` 的在线歌词管道与本地内嵌歌词共用逐行/逐字渲染。
- **Lazer 兼容插件体系**：`PluginManager`、`PluginRuntime`、`Lua53Compat`、`PluginHostApi`、`PluginMarket` —— 社区 Lua 插件市场；原生源代码由 `SourceRepoPage` 在 App 内 WebView 展示。
- **在线 UI**：`OnlineMusicPage`、`OnlinePlatformPage`、`CollectionDetailPage`、`FavoriteManagerSheet`、`OnlineLoginAndCollection` 等完整页面组。

> 在线源依赖第三方平台公开接口，受平台风控 / 网络环境影响；沙箱无账号且接口被风控，本轮无真机在线播放验证，实际效果以用户真机回传为准。

## 六、工程与架构

- 依赖升级到 Kotlin 2.4 / AGP 9.2 / Media3 1.10 / Compose，minSdk 27；三包收敛为单包三引擎。
- `package_release.sh` 签名闸门（正式证书校验、拒发 debug 包）、buildLabel 单点定义、完整资料包规范。
- 构建与签名完全脱敏：发布签名只从环境变量读取，仓库不含任何密钥/口令；APK 走 GitHub Releases 不入库。

---

## 诚实边界

- 本文是**源码层比对 + 台账记录的净增量梳理**；所列能力“上游为 0”按关键类/关键字在两边源码中检索核对（见文首方法）。
- 播放听感、USB 独占稳定性、真机效果**不在源码比对证明范围内**，以真机验收为准；契约测试只固化源码判据，不冒充真机效果。
- 上游 0.3.0 的原始位图、9-patch、拟物视觉基准仍被本项目沿用，本项目是在其之上做现代化重写与能力扩展，而非完全另起炉灶。
