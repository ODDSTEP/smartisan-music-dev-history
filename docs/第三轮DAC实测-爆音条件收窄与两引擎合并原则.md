# 第三轮 DAC 实测（Octave）：爆音触发条件收窄、UI 状态源分裂、两引擎合并原则

- 时间：2026-11-26 07:28
- 设备：原道 Octave（UAC2，自带物理音量键，`VID/PID` 见日志 `dev=/dev/bus/usb/001/002`）
- 日志：`melodify-logs-20261126-072757.zip`（`app-20261126.log` 10436 行，覆盖 00:00~07:27）
- 状态：**代码一行未动、未出包。** 本文全部为研究与台账。

---

## 〇、先认一条：联网核实这条长期记忆，我上几轮没执行

用户立的规矩是"每次对话都要联网核实、查前人经验"。R147 那一轮用过一次，之后 R153~R166 全部只靠本地日志加源码。这是违反，不是疏忽可以带过的——本地日志能证明"我们的代码怎么跑"，但证明不了"这个做法在别的播放器上有没有已知坑"。

本轮补做，四条直接相关的外部依据（按可用度排序）：

| # | 来源 | 关键结论 | 对本项目的用处 |
|---|---|---|---|
| 1 | [Android 官方：Preferred mixer attributes on USB devices](https://source.android.com/docs/core/audio/preferred-mixer-attr) | BIT_PERFECT 模式下"HAL must ensure the audio stream is sent to the USB device without any modification… must not have any volume scaling"；"the hardware controls the volume as the framework doesn't provide any software volume control" | **零损失和软件音量在定义上互斥。** 我们现在"零损失开着 + 软件音量参与 `bytePerfect` 判定"本身是自相矛盾的设计 |
| 2 | [ASR：Bitperfect playback on dongles](https://www.audiosciencereview.com/forum/index.php?threads/bitperfect-playback-on-dongles.32586/) | "Android doesn't support UAC2 volume control by default, but there are Apps like Hiby, Neutron, UAPP that can do that" | 我们自建 UAC 通道的方向是对的；同时也说明**兼容性天然极差**，必须逐设备验证，不能靠通用假设 |
| 3 | [isAbsoluteVolumeDevice 为 true 时为何音量调节失效](https://ask.csdn.net/questions/9320077) | 系统会跳过软件音量路径，`adjustStreamVolume()` 静默失败，**UI 滑块可拖动但实际输出无变化**，`getStreamVolume()` 恒返回最大值 | 这就是用户图2"写着 DAC 硬件音量、实际调的是软件音量"的**同类现象**；`[直证]` 我们日志里 `system volume -> 74/150` 反复刷同一值，正是"系统音量被外部改回"的表征 |
| 4 | [USB DAC 适配指南（独占 / DoP / Native DSD）](https://github.com/7tattoo/sylvakru/blob/main/docs/dac-adaptation-guide.md) | ①"只有完整读回通过时才能报告 readbackVerified=true"；②验证顺序必须是"读当前值 → 原样写回 → 立即读回"（这一步**不改变响度**）；③"真正改变音量必须低音量、逐级测试，并保存左右声道原值用于失败回滚" | 比我们现在的 `verifyVolumeWritable` 严一档：我们缺"原样写回"这一步，也缺"低音量逐级 + 回滚" |
| 5 | [UAC2 FEATURE UNIT CONTROL SELECT 失败原因](https://ask.csdn.net/questions/9691204) | 失败表现为 `-EPIPE(STALL)` / `-ETIMEDOUT` / 静默无响应；"同一设备在 macOS 可调、Windows/Linux 失效 → 指向驱动兼容性而非硬件缺陷" | 支持本文第三节：旧引擎 7.2 秒超时是**描述符解析/驱动问题**，不是 Octave 不支持硬件音量 |

> 第 1 条是硬规范级证据，直接改写我们对"零损失 + 音量模式"的设计前提：**零损失生效时，软件音量必须被视为不可用，而不是"参与判定后不满足就退回转换路径"。** 后者会让输出在两条路径之间来回跳（见第四节）。

---

## 一、用户这次实测的三段，日志逐段对得上

### 1.1 第一段：旧引擎 + 零损失开，24bit / 64bit / 32bit 都不爆

`[直证]` 这一段全部是旧引擎（`dev=/dev/bus/usb/001/002`，无 `UsbNew` 行），关键行：

```
07:18:09.549  output -> UAC exclusive 48000Hz 2ch 16bit dev=/dev/bus/usb/001/002 hwVol=false
07:18:09.550  v20 零损失 bit-perfect 未生效，走普通转换路径，原因：软件音量未满档(0.44444445×0.030199518)
07:18:56.920  output -> UAC exclusive 88200Hz 2ch 16bit ... hwVol=false
07:18:56.920  v20 零损失 bit-perfect 未生效，走普通转换路径，原因：软件音量未满档(1.0×0.030199518)
07:19:16.889  output -> UAC exclusive 192000Hz 16bit ... hwVol=false
07:19:16.889  v20 零损失 bit-perfect 未生效 … 原因：软件音量未满档(0.8888889×0.030199518)
```

**关键点：这三段全是 `mode=DIGITAL`、`hwVol=false`、零损失"未生效"。** `0.030199518` 就是 `-30.4 dB` 的线性增益（`10^(-30.4/20) ≈ 0.0302`），来自 `system volume -> 74/150 (-30.4 dB)`。也就是说：系统音量只有一半，`softwareGain()` 给出 -30.4 dB 衰减，`bytePerfect` 的 `(playerVolume × softwareGain) >= 1f` 不成立，**如实退回普通转换路径**——这一段行为是**正确的**。

所以用户听到"24bit / 64bit / 32bit 都不爆"是真的，原因不是"这些位深安全"，而是**这一段零损失根本没生效**。

### 1.2 第二段：关独占再开，爆音

`[直证]` 用户 07:21:07 关独占、07:21:08 重开：

```
07:21:07.192  exclusive off -> release dac and rebuild shared output
07:21:07.880  usb reset on close (restore headset mic / re-enumerate)
07:21:08.809  用户重新打开独占：清除熔断态，重新尝试独占通道
07:21:09.599  usb permission granted -> build exclusive output
07:21:09.654  uac source format: sourceChannels=2 effectiveChannels=2 sampleRate=44100
07:21:09.654  bit-perfect route: zeroLoss=true sourceBits=32        ← 32bit 源
07:21:09.666  UsbNew: plan rate=44100→44100 dacBits=32 bitPerfect=true resampled=false enc=4
07:21:09.697  UsbNew: 新独占已启动 … bits=32 … dac=32bit sync=ASYNC
07:21:09.697  UsbVolume: session ready hwVol=true probeMs=0 mode=HARDWARE zeroLoss=true
07:21:09.790  output -> UAC exclusive 44100Hz 2ch 32bit dev=Octave hwVol=true
07:21:09.825  v20 零损失 bit-perfect 生效：源==目标 32bit 2 ch @44100Hz，逐字节直传（无 DSP/叠加/音量衰减）
```

**这一次和上一段有三个决定性差别：**

1. 走的是**新引擎**（`UsbNew`），不是旧引擎；
2. `hwVol=true probeMs=0 mode=HARDWARE` → `softwareGain()` 恒返回 `1f` → 零损失**立刻生效**；
3. 源是 **32bit**，目标也是 32bit，`enc=4` → 字节数 4==4 → **逐字节直传成立**。

### 1.3 第三段：换首歌就好了

`[直证]` `07:21:59.685 新独占已关闭` → `07:21:59.693 UsbNew: plan … dacBits=16 … enc=2` → `07:22:00.798 零损失 bit-perfect 生效：源==目标 16bit … 逐字节直传`。

换成 16bit 源后，零损失**同样生效、同样直传**，但不爆。

**所以"爆不爆"与"零损失是否生效"无关，只与"生效时源/目标的实际编码"有关。** 这一条把 R153 的触发条件收窄了一大截，见下一节。

---

## 二、R153 触发条件收窄为三个条件的交集

### 2.1 三个条件

```
[零损失生效]  ∩  [输入编码是 FLOAT（4 字节浮点）]  ∩  [目标端点也是 4 字节]
```

三者同时成立，才会把 float 的位模式当 int32 送给 DAC。

### 2.2 逐位深对照（这次终于能一次说清）

| 源位深 | ExoPlayer 输出编码 | 输入字节数 | 目标 `enc` | 4==4？ | 结果 |
|---|---|---|---|---|---|
| 16bit | `ENCODING_PCM_16BIT` | 2 | 2 | 否 | 直传，**真整型，安全** |
| 24bit | `ENCODING_PCM_FLOAT`（Media3 默认浮点输出） | 4 | 3（24bit 端点） | 否（4≠3） | 退回 `convert()`，**安全** |
| 32bit | `ENCODING_PCM_FLOAT` | 4 | 4（32bit 端点） | **是** | **直传 float 位模式 → 爆音** |
| 64bit float | `ENCODING_PCM_FLOAT` | 4 | 4 | **是** | **会爆**（用户这次测 64bit 时零损失未生效，掩盖了） |

`[直证]` 24bit 那次是 `enc=3`（`06:52:49.871 UsbNew: plan … dacBits=24 … enc=3`），32bit 是 `enc=4`。**24bit 之所以安全，纯属"3≠4"的巧合，不是设计上防住了。**

### 2.3 `enc` 这个命名就是 bug 本身

`[直证]` `UsbDac.kt:59`：

```kotlin
const val ENC_32 = 4
```

Android 的 `AudioFormat.ENCODING_PCM_FLOAT` **也等于 4**。而 `UsbExclusiveAudioSink.kt:784` 的判定是：

```kotlin
sink.enc == usbInputBytesPerSample
```

左边是"目标端点每采样字节数"，右边是"输入每采样字节数"，**两个变量都在比字节数，但其中一个叫 `enc`（编码）**。日志里打出来是 `enc=4`——光看日志，**分不出这是 float 还是 int32**。这不是巧合踩坑，这是命名把语义抹掉了。

### 2.4 更正上一轮 R166

我上一轮写"这次零损失没爆音，是因为源恰好是 16bit"。**方向对，但不完整**，正确的表述是：

> 没爆音，是因为**零损失没生效**（旧引擎 + 软件音量未满档）。零损失一旦生效，16bit 仍然安全（真整型），但 32bit 和 64bit 会爆。

R166 已按此改写。

---

## 三、旧引擎 7.2 秒超时：不是设备不支持，是它没解析出 playback FU

`[直证]` 同一台 Octave：

| 引擎 | 日志 | probeMs |
|---|---|---|
| 旧引擎 | `07:18:09.444 hw volume probe timeout (400ms), fallback digital` → `hwVol=false` | **7295** |
| 旧引擎 | `07:19:16.775 session ready hwVol=false` | **7266** |
| 新引擎 | `07:21:09.697 session ready hwVol=true` | **0** |

`[直证]` `UsbDac.kt:317-341` 的探测顺序：`parsed.playbackUnit` → `parsed.volumeUnit` → `parsed.fuCandidates` → **`1..16` 全扫**。全扫时每个候选 × 3 通道 × 每次 `controlTransfer(800ms)`，一次就能吃掉 2.4 秒，三轮就是 7.2 秒。

**所以 `probeMs=0` 说明新引擎一次命中 `playbackUnit`；`probeMs=7218` 说明旧引擎没命中，掉进全扫然后超时。**

这条纠正我上一轮的归因：我说"probe 双向不可信、假阴性也是设备问题"，**不准确**。准确说法是：

- **假阴性（旧引擎）**：我们自己的描述符解析不全，**能修**；
- **假阳性（上一台 TEARS DSP，`probe ok` 但写入无效）**：设备行为，**只能靠音频域闭环兜**。

两者的处置完全不同，不能合并成一句"probe 不可信"。

外部依据第 5 条（UAC2 控制传输 STALL/ETIMEDOUT 多为驱动兼容性而非硬件缺陷）与此一致。

---

## 四、新发现：零损失判定在播放中途翻转，没有任何淡变

这一节是本轮最需要单独记的，因为它**与位深无关，任何源都会中**。

`[直证]` 三次翻转，全部发生在"正在出声"的时候：

| 时间 | 翻转前 | 翻转后 | 间隔 | 幅度比 |
|---|---|---|---|---|
| 07:21:59.831 → 07:22:00.798 | `未生效(0.6111111×1.0)` | `生效 … 逐字节直传` | 967 ms | 1.64× |
| 07:23:20.570 → 07:23:20.806 | `未生效(0.11111111×1.0)` | `生效 … 逐字节直传` | **236 ms** | **9.0×** |
| 07:24:20.599 → 07:24:22.070 | `未生效(0.44444445×1.0)` | `生效 … 逐字节直传` | 1471 ms | 2.25× |

`[推断]` 机制：`bytePerfect` 是个**布尔量**，跨过 `(playerVolume × softwareGain) >= 1f` 就从"`convert()` 路径（带衰减）"硬切到"逐字节直传（不带任何衰减）"。中间**没有 mute、没有淡变、没有 flush 对齐**。

`[直证]` 代码侧确认：`bytePerfect` 判定在同一帧内完成切换，`if (bytePerfect) { buffer.get(outBytes, 0, need) }` 与 `else { convert(...) }` 是**同一帧的二选一**，没有任何过渡状态。

`[推断]` 这会造成两种听感：
1. **瞬态咔哒/爆音**（236 ms 内 9 倍幅度变化，最严重）；
2. **音质突变**（从"带 -30 dB 软件衰减 + float 往返"切到"满档直传"）。

用户描述"关闭独占再开启就出现杂音爆音、换首歌又好了"——**"换歌"正好会重建会话、重置 `playerVolume`，让翻转不发生或发生得更早**，这就是"神奇地好了"的原因。

### 4.1 为什么 `playerVolume` 会是 0.111 / 0.611 / 0.444

`[直证]` 这三个值都形如 `k/9`（1/9=0.1111、5.5/9=0.6111、4/9=0.4444）。`playerVolume` 是 App 内音量条的分数，会话重建时会从 0 起 ramp 到目标值，**ramp 过程中每一帧都会重新判一次 `bytePerfect`**。

`[推断]` 也就是说：会话重建后的头 1~1.5 秒，输出路径会在"转换"和"直传"之间反复横跳，直到 `playerVolume` 稳定到 1.0。**这段时间正是用户听到杂音的时间窗。**

---

## 五、UI 三处状态源分裂：图1 与图2 都不是 bug，是三个状态被当成一个显示

### 5.1 三个状态源

`[直证]` 代码侧：

| 显示位置 | 读的状态 | 语义 |
|---|---|---|
| 大播放页胶囊文字（"DAC 硬件音量 -34.8 dB"） | `UsbVolume.hardwareActiveFlow` ← `hardwareActive` = `effectiveMode() == HARDWARE` | **实际生效的模式** |
| 快切弹窗勾选（`PlaybackChrome.kt` `UsbVolumeQuickDialog`） | `UsbVolumeModeStore.mode` | **用户选的模式** |
| 设置页弹窗勾选（`SettingsPages.kt` `UsbVolumeModeDialog`） | `UsbVolumeModeStore.mode` | **用户选的模式** |
| 设置页"硬件可用" | `UsbVolume.hardwareSupportedFlow` ← `probeHardwareVolume()` | **设备能力** |

### 5.2 零损失把"用户选的"和"实际生效的"强行拉开

`[直证]` `UsbVolume.kt:136-145`：

```kotlin
fun effectiveMode(): UsbVolumeMode {
    if (UsbExclusiveSinkRef.zeroLossEnabled && hardwareSupported) return UsbVolumeMode.HARDWARE
    val chosen = UsbVolumeModeStore.current()
    ...
}
```

**第一行直接返回 HARDWARE，完全无视用户选的 DIGITAL。**

于是图1 完全被解释：

- 用户选的是"数字音量" → 弹窗勾选**数字音量**（读 `mode`）；
- 零损失开着 + `hardwareSupported=true` → `effectiveMode()` = HARDWARE → `hardwareActive=true` → 胶囊写 **"DAC 硬件音量 -34.8 dB"**（读 `hardwareActive`）。

**两个显示都是"对"的，但一个说"你选了什么"，一个说"实际在用什么"，用户看到就是自相矛盾。**

而图1 底部那句"零损失已开启：音量自动走 DAC 硬件音量，保证逐字节直传"——**这句话本身就是这个矛盾的说明书**：它承认了零损失会覆盖用户选择，但没有在勾选状态上体现出来。

### 5.3 图2 更麻烦：勾选硬件、实际可能根本不写硬件

`[直证]` `SmoothVolumeHandoff.kt:176-180`：

```kotlin
fun switchToHardware(db: Float, digitalGain: Float = 1f) {
    if (hardwareWriter == null) return   // ← 静默 return，不报错、不降级
    if (!writeHardware(db)) return
    request(digitalGain.coerceIn(0f, 1f), immediate = false)
}
```

`hardwareWriter == null` 时**什么都不做，也不通知任何人**。此时：

- `hardwareActive` 仍然 = true（因为 `effectiveMode()` 只看 `hardwareSupported`）；
- 胶囊仍然写"DAC 硬件音量"；
- 但 `hardwareWriter` 是空的，**硬件一次都没写**；
- 而 `softwareGain()` 在 HARDWARE 下恒返回 `1f`，**软件衰减也停了**。

用户调节音量条时，`currentDb` 在变、UI 在变，但**输出电平不变**——用户感觉"调的是软件音量"，实际上是"根本没调"。

`[待验]` 这次日志里 `hardwareWriter` 是否为空无法直证（没有绑定日志）。需要一条 `bind hardware writer ok/fail` 的日志才能定性。

### 5.4 外部依据印证

第 3 条搜索结果显示：`isAbsoluteVolumeDevice` 为 true 时，系统会跳过软件音量，`adjustStreamVolume()` **静默失败，UI 滑块可拖动但实际输出无变化**。这与 5.3 是同一类"UI 与输出脱钩"的现象，且**都源于"用一个布尔能力位代表整条链路可用"**。

第 4 条外部依据给的标准更严：**"只有完整读回通过时才能报告 readbackVerified=true"**，而且要"读当前值 → 原样写回 → 立即读回"（不改变响度）。我们的 `verifyVolumeWritable` 只做了"写一个中间值再写回"，缺少"原样写回"这个零风险步骤，也没有"低音量逐级 + 失败回滚"。

---

## 六、缓冲卡死：仍是 R163 同一条链，这次有更直接的对照

`[直证]` `07:24:00`~`07:24:31`：

```
07:24:00.211  G-02 START setPlayerPlaying(true) stats=frames=930816 underrun=148263
07:24:12.223  缓冲自愈失败-暂停 selfHealCount=3 mediaId=1000172240
07:24:24.234  看门狗缓冲自愈 action=seekTo-currentPosition(G-06) posMs=0
07:24:30.599  uac stats #38 framesW=473472 played=473472 underrun=0     ← 音频在正常出
07:24:31.069  G-51 灌数据门槛生效(暂停态PCM流入已拦截)：暂丢本帧不写 ring（累计 1 帧）
07:24:31.324  G-51 拦截累计 100 帧
07:24:31.555  G-51 拦截累计 200 帧
07:24:31.735  G-51 拦截累计 300 帧
```

**又是同一个模式**：`posMs=0` 触发看门狗，但同一时刻 `played` 在涨（`framesW=473472 / played=473472 / underrun=0`）。音频一直在出，播放器位置不推进。

`[推断]` 这次的诱因与 R162 同源：`SET_SCRATCH_SEEK_MODE`（`07:24:04.204` 用户操作）→ 30 秒打碟采样先播 → 主播放器 `posMs` 停在 0 → 看门狗判超时 → 强制 seek → 打断 → 重建 → 再判超时 → 三次后静默暂停。

`[直证]` 暂停后立刻进入 `G-51` 拦截（`appWantsPlayback=false` + 用户显式暂停），`framesW` 停止增长 → native 补零 → **R157 的"有进度没声音"同一链路**。

---

## 七、两引擎合并原则（用户 07:28 拍板，必须进设计约束）

用户原话的意思，逐条落成约束：

1. **不得用"这个引擎不好就换那个"作为解决方式。** 两个引擎各自的问题都要在本引擎内改好。
2. **两个引擎的缺陷要分表登记，不能混在一张单里。** 否则修 A 引擎时以为 B 引擎已经覆盖。
3. **最终目标是把两者合并成一个引擎**，发扬各自优点、消灭各自缺点。现在做不到，但设计要为合并留路。
4. **因此每次修一个引擎，都要标注"这条修法在另一个引擎里对应哪条"**，否则合并时无法收敛。

### 7.1 本轮两引擎的差异（已直证）

| 维度 | 旧引擎（`/dev/bus/usb/...`） | 新引擎（`UsbNew`） |
|---|---|---|
| 描述符解析 | 未命中 `playbackUnit`，退 `1..16` 全扫 | 命中 `playbackUnit`，`probeMs=0` |
| `hwVol` 判定 | 7.2~7.4 秒后超时 → false | 立即 true |
| 缓冲卡死 | 有（R162/R163） | 有（本轮 07:24 段） |
| 零损失 | 因 `hwVol=false` → 软件音量不满档 → 不生效 | `hwVol=true` → 软件增益恒 1 → 直接生效 |
| 32bit 爆音 | 不触发（零损失没生效） | **触发**（零损失生效 + `enc=4`） |
| 采样率切换 | 每次切歌重建（ifo 2/1 → 2/3 反复） | 同样重建，但 `probeMs=0` 省 7 秒 |

**结论：新引擎不是"更好的引擎"，是"少了一层超时、但多了一条爆音路径"的引擎。** 两者都有必须修的硬缺陷。

### 7.2 合并时的取长补短映射（草案，留待开工）

| 能力 | 现在谁对 | 合并后要什么 |
|---|---|---|
| 描述符解析（playback FU） | 新引擎 | 取新引擎，旧引擎回填同一套解析 |
| 硬件音量写入验证 | 都不够（缺"原样写回"） | 两引擎共用一套 `readbackVerified` + 音频域闭环 |
| 缓冲看门狗否决条件 | 都没有 | 共用：`played` 在涨就不许 seek |
| 零损失切换淡变 | 都没有 | 共用：fade→mute→switch→fade |
| 采样率协商 | 旧引擎更保守（如实写 `hwVol=false`） | 取旧引擎的"不确定就报 false"，不取新引擎的"跳过验证报 true" |

---

## 八、回答"还需要我做什么测试"

按"先安全、后功能、每一步都有外部证据"的顺序，**全部不戴耳机**（用固定电平测试音 + DAC 屏幕/音量指示灯，或把耳机换成廉价耳塞垫在桌上）：

### 必做（决定能不能放开零损失）

1. **零损失 + 32bit 源 + DAC 音量调到最低**：确认爆音是否随 DAC 硬件音量下降而变小。
   - 变小 → 证明走的是 DAC 硬件衰减，`hardwareWriter` 是有效的；
   - 不变 → 证明硬件音量根本没写进去，图2 的"假硬件"成立。
   - **这一步必须在最低音量下做**，不要用正常听音量。
2. **零损失 + 64bit float 源 + 新引擎**：这次要**保证零损失"生效"**（看胶囊是否显示 DAC 硬件音量 + 播 3 秒后看日志有没有 `逐字节直传`）。上一轮 64bit 是在"未生效"状态下测的，等于没测。
3. **16bit 源 + 零损失 + 反复开关独占 10 次**：验证第四节那条"判定翻转"是不是也会在 16bit 上产生杂音。这条与位深无关，如果 16bit 也响，说明爆音不止 R153 一条源。

### 建议（决定 UI 怎么改）

4. **图1/图2 那两个状态，各截一张日志**：点开弹窗的瞬间、以及拖动音量条的瞬间，看 `mode changed ->` 和 `system volume ->` 是否同时刷新。这能证明"UI 显示"和"实际写入"是否同一时刻。
5. **调 DAC 物理旋钮，看大播放页的 dB 数字会不会跟着变**。会变 = 我们有回读；不会变 = 我们只有单向写，UI 的 dB 是本地推算的（那就必须在 UI 上标"估算"）。

### 不建议现在做

- 不要再测"哪个引擎更好用"。两个都要修，测出来的偏好不能当结论。
- 不要在正常听音量下测爆音。**这条是安全红线**，上一次已经伤到耳朵。

---

## 九、一句话

这轮最有价值的不是"又找到一个 bug"，是**把"零损失"和"音量模式"这两件本来互斥的事，从设计层面拆开了**：Android 官方文档写得很直白——bit-perfect 路径下"framework 不提供任何软件音量"。我们现在的代码让软件音量参与 `bytePerfect` 判定，于是输出在"带衰减的转换"和"满档直传"之间来回跳，跳的时候既爆音、又让 UI 说不清自己在干什么。

**先定规则，再修代码**：零损失生效时，音量只能来自 DAC 硬件；硬件写不进去，就不许开零损失。这条定下来，R153、R161、R169 三条会一起收敛。
