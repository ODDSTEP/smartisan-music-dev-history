<p align="center">
  <img src="app/src/main/res/mipmap-xxhdpi/ic_launcher.png" width="112" alt="锤子音乐图标" />
</p>

<h1 align="center">锤子音乐复刻 (Smartisan Music Revived)</h1>

<p align="center">
  <a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-2.4.0-7F52FF?logo=kotlin" alt="Kotlin 2.4.0" /></a>
  <a href="https://developer.android.com/build"><img src="https://img.shields.io/badge/AGP-9.2.1-3DDC84?logo=android" alt="AGP 9.2.1" /></a>
  <a href="https://developer.android.com/about/versions/oreo/android-8.1"><img src="https://img.shields.io/badge/minSdk-27-3DDC84?logo=android" alt="minSdk 27" /></a>
  <a href="https://developer.android.com/media/media3"><img src="https://img.shields.io/badge/Media3-1.10.1-4285F4?logo=android" alt="Media3 1.10.1" /></a>
</p>

<p align="center">
  中文 · <a href="README_EN.md">English</a>
</p>

锤子科技从来不只把自己看作一家做视觉的公司。好看的界面只是起点，产品最终仍要解决真实问题；设计、功能和交互应当保持一致，让第一次使用的人不费力，也让长期使用的人偶尔发现藏在细节里的惊喜。Smartisan 这个名字所代表的“智能时代的工匠”，不是为产品贴上一层漂亮的皮肤，而是认真对待每一次触摸、反馈与停顿。

锤子音乐是这种理念很完整的一次表达。黑胶唱盘、唱针、搓碟和爆豆音让数字音乐重新变成可以触碰的东西，歌曲、专辑和资料库又始终保持清楚、克制。它有拟物的趣味，却不该为了表演牺牲播放和管理；真正值得保留的，正是质感、秩序与实用性之间的平衡。

Smartisan OS 已经退出历史舞台，本项目因此以锤子音乐 8.1.0 为视觉与交互基准，使用现代 Android 技术栈重新实现这款本地音乐播放器。界面全部采用 Jetpack Compose，通过自定义 Smartisan 组件延续原有的拟物质感、布局比例与动画节奏；媒体扫描、后台播放、队列、收藏、播放列表和数据持久化则全部基于公开 Android API 重写。本地部分只读取和播放设备上的音频文件，不内置内容曲库；在线音乐为用户主动接入第三方公开音源（见下方），App 自身不运营账号体系或媒体分发服务。

> **当前版本：1.4.57（versionCode 121）** · 正式签名 `CN=Chuizi Music`。安装包见 [Releases](https://github.com/ODDSTEP/SmartisanMusic-Revived/releases)。在线源仓库见 [chuizi-music-sources](https://github.com/ODDSTEP/chuizi-music-sources)。研发数据（App「设置→支持开发者」自动拉取）见 [smartisan-music-dev-stats](https://github.com/ODDSTEP/smartisan-music-dev-stats)，开发历史见 [smartisan-music-dev-history](https://github.com/ODDSTEP/smartisan-music-dev-history)。
>
> 本项目 fork 自一个开源参考项目（其发布版本为 **0.3.0**）。关于「我们和上游有什么区别」，有两份不同维度的文档，请勿混为一谈：
> - **[EVOLUTION.md](EVOLUTION.md)** — 相较于上游 0.3.0 的**进化/净增量**：我们在这个起点之上比它多做了什么（发烧音频栈、USB 独占、DSD/BASS 转码、诊断模块、元数据治理等）。
> - **[CHANGELOG.md](CHANGELOG.md)** / [完整更新日志](docs/锤子音乐-完整更新日志.html) — 我们**自己逐版本**的迭代史（1.4.x 每版改了什么、修了什么）。

## 相较原版的改进

- **Compose 界面**：主壳、资料库、搜索、设置与播放页统一使用 Jetpack Compose，复用原版位图、9-patch 和状态资源，以自定义组件呈现 Smartisan 的标题栏、列表、弹窗与交互。
- **自然的界面动效**：专辑与艺术家的网格逐项显现、封面缩放落入列表，列表拖拽通过弹簧动画让位；层级返回固定标题、分阶段切换图标并横移内容，设置等全屏页面整体上下展开收起；弹层与睡眠滚轮使用 Compose 动画，保持原有视觉语言与操作习惯。
- **现代本地播放架构**：使用 Media3 `MediaLibraryService`、ExoPlayer 与 MediaSession 重建播放链路，支持后台与锁屏播放、媒体通知、耳机和蓝牙控制，以及进程重启后的队列与进度恢复。
- **重新实现本地资料库**：通过 MediaStore 扫描歌曲，并按歌曲、专辑、艺术家、流派和文件夹浏览；支持资料库排除、重新扫描、排序筛选和字母快捷栏。
- **重建收藏与播放列表**：保留原版已有的收藏和自建播放列表，并使用 Room 重新实现持久化与播放统计；队列、当前歌曲及播放位置也会保存和恢复。
- **扩展播放页能力**：在原版唱盘与控制区基础上加入音频文件内嵌歌词、睡眠定时和可拖拽播放队列。
- **新增个性化设置**：加入艺术家分隔符、可排序及固定的底部导航、可切换桌面图标和简易音效；默认使用 realme UI 7.0 音乐的黄色黑胶图标，并按 Android adaptive icon 规范接入彩色与单色图层，同时保留原版图标选项。音效提供几种预设及自定义均衡曲线。
- **打磨唱盘交互**：保留唱针拖拽、唱片转动、搓碟、爆豆音和播放状态联动，并针对现代触摸事件、生命周期与帧时钟重新实现。
- **增强资料库操作**：支持多选、滑动操作、加入播放列表、分享音频文件和按系统版本授权的 MediaStore 媒体删除；也可以从文件管理器或其他应用直接打开音频。
- **适配 Android 8.1 及以上版本**：为新旧存储模型、系统栏、手势导航、刘海、WindowInsets 和普通返回分别提供兼容路径，同时保持原版页面比例与视觉语言。
- **现代数据架构**：使用 Room、DataStore、Coroutines 和 StateFlow 管理资料库、收藏、播放列表、设置及播放状态，不依赖 Smartisan OS 私有服务或系统签名能力。
- **新增在线音乐**：原版是纯本地播放器，本项目新增 B站 / 网易云双原生源、扫码与 Cookie 登录、在线搜索、歌单收藏夹、带时间轴字幕歌词、在线播放桥与流缓存，以及 Lazer 兼容社区插件市场（详见下方「在线音乐」）。
- **清理历史包袱**：业务源码全部使用 Kotlin，只保留当前实现需要的资源和公开 API，不携带原版后台服务、旧数据库或旧设置迁移代码。
- **新增主题选择**：支持跟随系统、浅色模式和深色模式，主题页以 Compose 复现现有设置单选列表。视觉仍由 `values-night` 与 `drawable-night` 同名变体驱动；原版 8.1.0 没有深色模式，夜间视觉属于本项目的自创设计：炭灰色板取自同为复刻项目的锤子天气（页底 `#25282D`、标题栏 `#292C31`、卡片 `#34373C`），夜间位图由 `tools/generate_night_drawables.py` 从原版位图等比压暗或反白生成（保留 alpha 与 nine-patch 标记，可重复执行），红蓝品牌强调色深浅主题通用。

## 当前功能

- 本地音乐授权、扫描、重新索引及资料库目录排除
- 歌曲、专辑、艺术家、流派和文件夹浏览，专辑封面支持相册式缩放预览
- 排序筛选、字母快捷栏、列表蓝色点击反馈、按钮按压反馈、带蓝色高亮的列表多选与滑动操作
- 收藏歌曲、自建播放列表和播放统计
- 跟随系统、浅色和深色主题（炭灰夜间视觉）
- 后台播放、媒体通知、耳机与蓝牙媒体控制
- 顺序、随机、单曲循环和列表循环播放
- 播放队列展开、拖拽排序，以及队列和进度恢复
- 黑胶唱盘、唱针拖拽、搓碟与爆豆音
- 音频文件内嵌的静态、逐行及逐字歌词
- 原声、低音、清澈、人声、摇滚与自定义音效
- 睡眠定时和系统音量控制
- 外部音频打开、音频文件分享和 MediaStore 媒体删除
- 自定义艺术家分隔符、底部导航顺序与固定项，以及应用图标
- 「设置 → 支持开发者」展示研发数据统计，内置数据打底、冷启动自动从公开数据仓库拉取，可手动刷新
- **在线音乐**（见下方专节）：B站 / 网易云双原生源，扫码或 Cookie 登录，在线搜索、歌单与收藏夹、带时间轴字幕歌词、加入队列播放；另有 Lazer 兼容社区插件市场

## 在线音乐

除本地播放外，App 还提供完整的**在线音乐**能力，入口在「更多 → 在线音乐」。原生源（B站、网易云）以 Kotlin 随包内置，**不需要从市场下载安装**；另有 Lazer 兼容的社区 Lua 插件市场。

- **双原生源**：哔哩哔哩、网易云音乐，均支持搜索、扫码登录（或 Cookie 粘贴）、歌单、收藏夹、在线取流播放，以及收藏夹管理（新增/编辑/删除）。
- **带时间轴字幕歌词**：播放 B站视频时，把视频字幕的 `from` 时间轴转成 `[mm:ss.xx]`，在大播放页按行高亮滚动，效果对齐 B站客户端「听视频」；无字幕视频仍可播放，只是没有歌词。
- **在线歌词管道**：在线曲目自动反查所属源拉取歌词，与本地内嵌歌词共用同一套逐行/逐字渲染。
- **在线播放桥**：并发取流保序映射、丢弃过期请求、失败明确报错不静默跳歌、后台原位换真身入队，解决「点 A 播 B / 加入队列后队列里没有」等问题。
- **流缓存**：在线音频流落盘缓存，重复播放不必每次重新取流。
- **插件市场**：列出 Lazer 兼容社区 Lua 插件；原生源代码可在 App 内 `SourceRepoPage` 用内嵌 WebView 查看，不跳外部浏览器。
- **在线账号**：扫码二维码（zxing 生成 + 轮询）或 Cookie 粘贴登录，凭据仅本地保存，不上传。

> 在线源依赖第三方平台公开接口，受平台风控 / 网络环境影响；沙箱环境无账号且接口被风控，本轮无真机在线播放验证，实际效果以用户真机回传为准。App 本体不内置任何音乐内容。

## 本地媒体与权限

**本地播放与资料库功能完全离线**：不上传歌曲、封面、歌词或资料库信息，扫描、播放、歌词、音效、USB 独占均不依赖网络。需要联网的只有两处，且都由用户主动触发：①「在线音乐」页使用在线源 / 插件时；②「设置 → 支持开发者」页读取一个**公开的研发统计 JSON**（失败回退内置数据）。App 不采集、不上传任何用户数据，无账号体系、无埋点、无遥测；在线登录凭据仅存本地。Manifest 自 1.4.56 起含 `INTERNET` 权限。

- Android 13 及以上使用 `READ_MEDIA_AUDIO` 读取设备音频；Android 8.1 至 Android 12 使用受版本限制的 `READ_EXTERNAL_STORAGE`。
- `FOREGROUND_SERVICE_MEDIA_PLAYBACK` 仅用于用户播放音乐时维持后台播放和媒体通知。
- `INTERNET` 仅用于上述在线音乐与研发数据展示两处；不打开相关页面时不发起网络请求。
- `MODIFY_AUDIO_SETTINGS` 用于播放音效与系统音乐音量控制，`VIBRATE` 用于交互触觉反馈。
- 删除歌曲时，Android 11 及以上使用系统批量确认，Android 10 使用单文件授权；Android 8.1 和 Android 9 仅在用户确认删除后申请 `WRITE_EXTERNAL_STORAGE`，再通过 MediaStore 执行删除。
- 应用不申请修改系统设置、定位、相机、麦克风、通讯录、短信、悬浮窗或无障碍权限。

## 界面预览

> 以下为 **1.4.56 真机截图**（1080×2400，浅色主题），依次展示播放页的黑胶唱盘、歌词页的逐行高亮与专辑页的资料库网格。图片为用户真机实测提供，非代码渲染预览。

<p align="center">
  <img src="docs/images/screenshot-playback.jpg" width="200" alt="锤子音乐播放页面预览" />
  <img src="docs/images/screenshot-lyrics.jpg" width="200" alt="锤子音乐歌词页面预览" />
  <img src="docs/images/screenshot-albums.jpg" width="200" alt="锤子音乐专辑页面预览" />
</p>

## 技术栈

| 类别 | 技术 |
| --- | --- |
| 构建 | Android Gradle Plugin `9.2.1`、Gradle `9.4.1`、JDK 21（Java 11 字节码） |
| 语言 | Kotlin `2.4.0` |
| UI | Jetpack Compose、自定义 Smartisan 组件、Drawable / NinePatch 资源绘制 |
| 播放 | Media3 `1.10.1`、ExoPlayer、MediaLibraryService、MediaSession |
| 状态 | Lifecycle、StateFlow、Coroutines、Hilt `2.61`（依赖注入） |
| 存储 | Room `2.8.4`、DataStore `1.2.1`、MediaStore |
| 在线源 | OkHttp `4.12.0`、zxing `3.5.3`（扫码登录）、LuaJ `3.0.1`（Lazer 兼容插件运行时） |
| SDK | `minSdk 27` / `targetSdk 36` / `compileSdk 37` |

页面按功能组织，公共 Smartisan 组件负责资源绘制和交互；包边界与状态归属见 [UI 架构](docs/ui-architecture.md)。

## 发烧音频能力

在通用本地播放器之上，本项目还实现了一条面向发烧友的完整音频链路：

- **三套播放引擎**：系统直读（bit-perfect 位完美直出）、BASS 流式解码（承载 10 段 EQ / 压限 / 混响 / 倒放 / 变速 / 智能交叉淡化）、ffmpeg 转码兜底（APE / DSD / DTS / WMA 等冷门格式）。设置中可见当前歌曲实际走哪条链路。
- **USB 独占（UAC 直出）**：USB Host 独占接管小尾巴 DAC，系统音量不参与、采样率与位深不被改写；支持采样率 / 位深逐字节零损失直传（bit-perfect）。
- **硬件音量与数字音量**：USB 独占下可选调用声卡硬件音量单元（UAC Feature Unit，写后回读验证），或 -60~0 dB 数字音量配合 TPDF 抖动；不支持硬件音量时自动回退。假阳性 DAC 上零损失会被安全闸门拦下。
- **智能过渡**：切歌淡入淡出交叉淡化（3 / 6 / 10 秒或自定义 1~60 秒）；开启时走全格式 PCM 混音、暂时放弃 bit-perfect 直出，关闭即恢复纯直出。
- **响度均衡（ReplayGain）**：读取响度标签统一歌单音量，带无标签回退。
- **18 套色彩主题**：含 9 套按 Material You（M3）规范固化的高级配色，浅色 / 深色均做对比度校验；支持基于壁纸取色的莫奈化（可独立控制背景、播放栏按钮等）。

> USB 独占、零损失、硬件音量等行为与具体硬件强相关，需在真机（带 USB DAC）上确认；代码编译通过不等同于真机验证通过。

## 构建

准备 JDK 21 和 Android SDK，然后执行：

```bash
./gradlew testDebugUnitTest assembleDebug lintDebug
```

Debug APK 位于 `app/build/outputs/apk/debug/`，无需签名。

**发布构建（需自备签名密钥）**：仓库不含任何密钥或口令。先准备自己的 JKS  keystore，再通过环境变量提供，否则签名阶段会失败（这是有意为之）：

```bash
export SMARTISAN_KEYSTORE=/path/to/your/release.jks
export SMARTISAN_STORE_PASS=<keystore 密码>
export SMARTISAN_KEY_ALIAS=<key alias>
export SMARTISAN_KEY_PASS=<key 密码>
./gradlew assembleRelease
```

Release APK 位于 `app/build/outputs/apk/release/`，文件名 `ChuiziMusic-<versionName>.apk`，版本由 [app/build.gradle.kts](app/build.gradle.kts) 定义。自己的密钥只影响你本机签名，与任何上游版本无关。

Compose UI 测试可通过 `./gradlew assembleDebugAndroidTest` 构建；这条命令不执行设备测试。更多文档见 [docs](docs/)（软件介绍、完整更新日志、UI 架构、Compose 迁移记录）。

## 许可证

本项目采用 [GPL-3.0](LICENSE) 开源。第三方美术素材（锤子原版资源、realme 图标等）不受本许可证重新授权，权利归各自权利人所有，详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 与下方免责声明。

## 致谢

感谢 [People-11](https://github.com/People-11/) 的 [SmartisanOS_APP_Port](https://github.com/People-11/SmartisanOS_APP_Port/) 移植工作。本项目使用该项目提供的 `Music_8.1.0.apk` 进行逆向分析，用于确认原版资源、页面层级、视觉细节、动画时序与交互行为。

People-11 的工作让原版应用能够在非 Smartisan 设备上继续运行；本项目则重新实现媒体扫描、播放服务、资料库、队列和数据存储，在保留原版设计语言的同时使用现代公开 Android API 承担系统能力。

本项目的实现与问题定位还参考了以下开源项目与公开资料（按用途列出，致谢并按原项目许可证保留其权利）：

**原版资源与参考资料**

- [SmartisanOS_APP_Port](https://github.com/People-11/SmartisanOS_APP_Port)（People-11）—— 原版 `Music_8.1.0.apk`，用于逆向确认资源、层级、视觉与动画时序。

**音频链路与 USB DAC（借鉴思路，代码为自研）**

- [yuHIFI](https://github.com/jasyu666/yuHIFI) —— Android bit-perfect USB 播放器，其「不信任设备自报能力、必须回读验证」的结论促成了本项目 DAC 能力探针与假阳性闸门；自研 UAC + libusb 独占思路参考。
- [sylvakru 的 USB DAC 适配指南](https://github.com/7tattoo/sylvakru/blob/main/docs/dac-adaptation-guide.md) —— 独占 / DoP / Native DSD 与 readbackVerified 判据的来源之一。
- [libsamplerate](https://github.com/libsndfile/libsamplerate) —— 重采样算法参考，本项目 `app/src/main/cpp/truesample/third_party/libsamplerate/` 内置其 0.2.2 源码，按其 BSD 许可证保留原始版权声明（见该目录 README.md）。
- [androidx/media](https://github.com/androidx/media) —— Media3 / ExoPlayer 上游；`hasPendingData()` 回绕恒 false 的问题（issue #3407）促成了新引擎帧计数口径修正。

**在线源插件兼容性**

- [Lazer](https://github.com/Sunrise-codes/Lazer) —— B站收藏夹 / 在线音源插件的交互与能力参考；本项目的社区插件页保持 Lazer 兼容，原生源为随包内置的 Kotlin 实现。

**UI / 配色 / 测试工具**

- [md3e-frontend 的可访问性参考](https://github.com/pipster439/md3e-frontend/blob/main/references/accessibility.md) —— 深色模式对比度与配色一致性规范的参考来源之一。
- [Roborazzi](https://github.com/takahirom/roborazzi) —— 开发期用它在没有真机时于 JVM（Robolectric Native Graphics）渲染 Compose 界面做兜底校验；上方展示图为 1.4.56 真机截图。

以上项目按各自许可证使用；本项目代码为自研实现，不复制其受版权保护的源码（明确内置的 libsamplerate 除外，已按 BSD 保留声明）。

## 免责声明

本项目与字节跳动、锤子科技、realme、OPPO 及相关产品的任何权利方无关，仅为个人兴趣驱动的非官方复刻。

- Smartisan OS、相关商标、视觉设计及原版素材的知识产权归原权利人所有。
- 可选的黄色黑胶图标取自 realme UI 7.0 默认 UXIcon 资源，仅作视觉保存与致敬；相关图形、商标及素材权利归原权利人所有，不随本项目许可证重新授权。来源与文件摘要见 `THIRD_PARTY_NOTICES.md`。
- 本项目不提供音乐内容；用户应确保设备中音频文件的来源与使用方式符合所在地法律及权利人要求。
