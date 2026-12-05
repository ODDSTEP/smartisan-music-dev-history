# v19 · USB 独占日志补全规格（联网核对 · 待开工）

> 记录于 2026-11-23。起因：用户质疑「还要进一步取证」是不是因为日志没记全，要求联网查清楚该记什么、一次多记点，不要每次只改日志不动独占代码。
> **只记录，不改代码；用户说"开工"再动手。** 联网依据见文末。

## 现状盘点（本次逐文件数过）

| 文件 | 现有日志条数 | 覆盖情况 |
|---|---|---|
| UsbDac.kt | 40 | UAC 描述符/打开失败原因较全 |
| UsbExclusiveAudioSink.kt | 52 | 会话/回退/keepalive 较全 |
| UsbExclusivePerformance.kt | 14 | 线程优先级/ADPF |
| UsbVolume.kt | 6 | 硬件音量 |
| UsbAudio.kt | 8 | 设备 added/removed 只记 `type:productName` |
| UsbExclusiveGuard.kt | 2 | 只记熔断置位/解除，**不记当刻开关状态** |
| UsbEngineStore.kt | 1 | only `useNew old→new` |

**结论：日志总量不少，但关键盲区是空的——音频焦点（AudioFocus）一条都没有。** 而用户描述的「切后台→自动暂停→切前台点继续无声但唱盘还在转」正是焦点丢失/恢复的典型症状。PlaybackService 用 Media3 `setAudioAttributes(attrs, true)` 把焦点交给 Media3 内部处理，应用层完全看不到焦点事件，出事无从对账。

## 该记什么（一次补齐，按优先级）

### A. 音频焦点【最高优先，当前完全空白】
- 每次 request / 获得 / 丢失 / duck / 恢复，带时间戳与处理动作（暂停/恢复/降音量/无动作）
- 记录 `onAudioFocusChange` 的 event 常量、当前是否独占、当时播放状态
- 用途：直接验证「后台暂停/前台无声」是不是焦点问题

### B. UAC 数据流帧级细节【当前只有累计数】
- xrun/underrun 的**时间序列快照**（现有只有 40~55 万的总数，没有随时间/随操作的变化）
- `framesWritten` / `framesRead` 差值（判断堆积还是饥饿）
- 当前 buffer size / capacity（frames）、framesPerBurst
- 硬件时间戳 vs 系统时间（真实延迟/卡顿点）
- 采样率：请求值 vs 实际协商值、是否重采样
- 声道数：源声道 vs 设备声道（用户提过「某歌单声道」）

### C. 设备状态与路由
- `AudioDeviceCallback` added/removed 记全字段：type、productName、address、channel counts、encodings、vendorId/productId、uacVersion（现有只有 `type:productName`）
- 当前输出路由是否真的切到 USB DAC
- DAC 权限状态、USB reset 事件时点

### D. native 崩溃 / 熔断现场【当前只记 reason】
- `ApplicationExitInfo` 全字段：reason、status、importance、timestamp、trace/tombstone 摘要
- 崩溃前最后 N 条日志（ring buffer），定位是切歌/seek/哪种格式触发
- 熔断置位/解除时点 + 当时各开关真实状态
- native worker 线程存活/心跳

### E. 播放器状态机【定位「进度条0但唱盘转」】
- 每次 play/pause/buffering/seek/stop 的时间戳 + 触发原因（用户操作/焦点/underrun 看门狗/错误）
- 播放 position 与 UI 进度是否一致
- buffering 看门狗超时详情：等了多久、等的是什么

### F. 配置快照
- 开局 + 每次变化时记：播放引擎（官方/流式/直通）、USB 引擎（旧/新）、独占开关、各莫奈开关的真实状态
- 引擎/独占切换前后状态对照（用户多次遇到「开关状态与实际不符」）

### G. 真机侧 adb 抓取（应用内做不到，需用户配合）
- `adb logcat -b events`（native 层 AudioTrack 事件默认 logcat 看不到，这是定位 underrun 的黄金日志）
- `adb shell dumpsys audio`、`adb shell dumpsys media.audio_flinger`（输出设备/路由/焦点/active track/Underruns 列）
- `adb shell dmesg`（内核 ALSA/DMA/电源管理）
- Perfetto/systrace（音频线程是否被延迟、CPU 调度）
- 说明：应用内只能记等价状态；这些系统级信息需真机测试时同步用 adb 抓，写进测试步骤提醒用户

## 开工时一并要做的（用户明确要求：不能只改日志）

用户原话：「每次给你测试，每次都不动独占代码，而是只改日志，这改日志都要改到猴年马月了？」

- 基于**已有的** `melodify-logs-20261123-032141.zip`（已有明确的 native 崩溃→持久化熔断→重启降级循环证据），开工时除补日志外，必须对能从代码层确定的问题**同时动手修**，不能只留日志等下一轮：
  1. 「进度条恒0但唱盘转」= position 上报与 UI 不同步（#70 范畴），查 position 来源与 seek 后重置逻辑
  2. 「切后台重启后独占自动关但开关还开着」= 进程重启/熔断与开关状态不一致，查状态持久化与恢复
  3. 「插拔确认后进不去独占」= 权限/设备选择/reset 竞态，查 UsbDac 打开流程时序
  4. native SIGSEGV 需 tombstone 才能定位具体行——继续靠 G/D 日志取证，但不因此推迟 1~3 的代码修复
- 如实边界：native 层 UAC 直写崩溃沙箱无法复现，不假装修复；能确定的先修，需要 tombstone 的诚实标注 pending。

## 联网依据
- CSDN《Android AudioTrack 原理与低延迟音频输出实战》：native 层 AudioTrack 问题默认 logcat 不显示，需 `logcat -b events` 搜 AudioTrack 的 create/start/write/underrun，是定位 native 问题的黄金日志
- 《Android音频开发:AudioTrack与AudioRecord实战指南》：`dumpsys audio` 查设备状态；logcat 关注 AudioTrack underrun、AudioRecord overrun、audioflinger 路由变化；异常时自动降级而非崩溃
- techbloat《Mastering Audio Output on Android》：用 AudioDeviceCallback 记 added/removed 设备的 type、productName、address、channel counts、encodings；记录每次 focus request/loss/duck/regain 带时间戳；dumpsys audio 查路由/音量/焦点/当前设备
- 《AAudio流控机制详解》：`getXRunCount`、`getFramesWritten/Read`、`getTimestamp`、buffer capacity/size（按 framesPerBurst 推算）、Perfetto trace 查回调线程延迟
- CSDN《Android音频问题排查实战》：核心 tag AudioFlinger/AudioTrack/AudioPolicyManager；内核层 dmesg 查 DMA/电源管理；eng/userdebug 固件才能看到详细层日志
- Digitash《dumpsys media.audio_flinger》：查输出线程 sample rate/HAL frame count/channel count、active track 的 Underruns 列与状态

## 闭环要求
开工按 A~F 一次补齐（不分批挤牙膏），G 写进测试步骤提醒用户配合；同时执行上节 1~4 的代码修复；打包前逐条核对；交付正文当面提醒用户按新包复现并回传日志。
