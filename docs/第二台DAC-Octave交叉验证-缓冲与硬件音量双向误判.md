# 第二台 DAC（原道 Octave）交叉验证：缓冲跳进度 / 硬件音量双向误判 / 爆豆音不触发

> 设备：原道 Octave（UAC2，自带物理音量键，`epMax=776`、`if=2/3`、`pitch 32bit`、`Fu=10`）
> 对照设备：TEARS DSP（上一台，无物理音量键，probe `unit=3` 成功但实际写不进）
> 日志：`melodify-logs-20261126-070547.zip`（含 06:57、07:05 两个 env）、`...-065704.zip`（同一份的子集）
> 纪律：**代码一行未动、未出包**。结论分 `[直证]`（日志原文+时间戳 / 源码行号）、`[推断]`（附条件）、`[待验]`。

---

## 〇、先说结论：这台 DAC 把上一台的两条结论同时推翻了一半

| 编号 | 问题 | 定性 |
|---|---|---|
| R161 | 同一台 Octave，旧引擎判"硬件音量不可用"、新引擎判"可用"，**用户实测后者是对的** | **旧引擎假阴性**（上一台是假阳性）→ probe 手段双向不可信 |
| R161-2 | `ProbeBudgetMs=400`，实测卡 **7267 / 7378 / 8081 ms** | 预算检查点位置错，单次控制传输 800ms×N 穿透预算 |
| R162 | seek 后 `EOFException` → `Source error 2000` → 输出重建 → **独占会话被释放** | 流式 PCM 声明的长度与 ffmpeg 实际输出不符 |
| R163 | 双路正式版下仍卡：看门狗每 12 秒 `posMs=0` 强制 seek，3 次后静默暂停 | **看门狗误杀正常播放**（`played` 一直在涨，音频一直在出） |
| R164 | 爆豆音开关反复开关 8 次，全日志**零条**触发/拦截日志 | 触发逻辑只挂在"大播放页可见"时 |
| R165 | `seekSeconds` 整秒取整，最多 1 秒错位 | 精度缺陷（次要，但会加重"进度不对"的听感） |
| R166 | 这台开了零损失却没爆音 | **源恰好 16bit，没进 FLOAT 分支**；不是 R153 修好了 |

**一句话**：用户说的"缓冲、跳进度、独占被解除"不是三个 bug，是**一条链**；"硬件音量时好时坏"是**探针本身不可信**；"爆豆音永不触发"是**触发点挂错了层级**。

---

## 一、R161：同一台 DAC、两个引擎、两个相反答案

### 1.1 直证

`[直证]` 旧引擎（`dev=/dev/bus/usb/001/00X`，Kotlin 侧探测）：

```
06:49:51.595 I/Usb: uac ready: Octave 44100Hz 32bit ch=2 hs=true ... epMax=776 if=2/3 attempt=1/4
06:49:51.595 I/Usb: hw volume probe candidates (playback first): [10]
06:49:59.010 W/Usb: hw volume probe timeout (400ms), fallback digital
06:49:59.206 I/Usb: output -> UAC exclusive 44100Hz 2ch 32bit dev=/dev/bus/usb/001/002 hwVol=false
```

`[直证]` 新引擎（`dev=Octave`，native 上报）：

```
06:52:49.899 I/UsbVolume: session ready hwVol=true probeMs=0 mode=DIGITAL zeroLoss=false
06:52:50.002 I/Usb: output -> UAC exclusive 44100Hz 2ch 24bit dev=Octave hwVol=true

06:54:56.908 I/UsbVolume: session ready hwVol=true probeMs=0 mode=HARDWARE zeroLoss=true
06:54:57.018 I/Usb: output -> UAC exclusive 44100Hz 2ch 16bit dev=Octave hwVol=true
```

`[直证]` 两条路径的代码差异：

- 新引擎：`TrueSampleSink.kt:46` `hwVolSupportedField = runCatching { output.volumeRange != null }.getOrDefault(false)`；`:83` `override fun probeHardwareVolume(): Boolean = hwVolSupportedField` —— **不探测，直接读 native 打开时解析出的描述符**，所以 `probeMs=0`。
- 旧引擎：`UsbDac.kt:317-354` `probeHardwareVolume()` 逐候选 `GET_CUR` → `GET_RANGE` → `verifyVolumeWritable()`（写 low、读回、写 high、读回、写回原值）。

`[直证]` 用户实测：切到双路正式版后，大播放页滑块调的是**真实硬件音量**、手机音量键调软件音量，两者都对。

### 1.2 为什么两台设备的误判方向相反

| 设备 | probe 说 | 真相 | 误判 |
|---|---|---|---|
| TEARS DSP | `probe ok unit=3 cn=0 range=-6144..0` → **true** | 写入后音量不变（用户听感 + 海贝能调） | **假阳性** |
| Octave（旧引擎） | `probe timeout` → **false** | 能调（新引擎 true + 用户听感） | **假阴性** |

`[推断]` 结论：**"能不能读写 UAC 音量描述符" ≠ "这个音量是否真的作用于输出"**。这条路两个方向都会骗人：

- 假阳性：设备实现了 FU 的 GET/SET/回读，但那个 FU **不在实际输出路径上**（或在数字衰减之后），读写全通、声音不变。
- 假阴性：设备 FU 在输出路径上，但**探测时刻控制传输被 native 侧的 URB 抢占/阻塞**（`uac ready` 已完成、worker 未启动的窗口），单次 800ms 超时 × 数次 → 耗尽预算 → 判不可用。

`[待验]` 假阴性的抢占假设需要一次定向实验：把 probe 移到 **native open 之前**（或 worker 明确 paused 且无 inflight 时）再测一次 Octave；若 probeMs 降到 <100ms 且 `ok`，则假设成立。**这是下一版最该先做的实验，因为它决定 R153 零损失能否安全放开。**

### 1.3 对 R153/R156 的影响（健康安全）

- R156 原来写的是"probe 成功 ≠ 写入生效"，现在要升级为：**probe 双向都不可信，必须用音频域闭环验证**（播固定电平测试音 → 测输出电平是否随写入变化），否则任何"支持/不支持"的结论都是猜。
- 风险面扩大：Octave 在 `06:54:56` 已经以 `mode=HARDWARE + zeroLoss=true` 跑起来过。此时 `softwareGain()` 恒 1（`UsbVolume.kt:219-223`）。**如果这台设备的硬件音量哪次没真正生效，就是和上一台一样的满档爆音**。这不是理论风险，是已经发生过一次的组合。

---

## 二、R161-2：400ms 预算为什么跑成 7.3 秒

`[直证]` 源码 `UsbDac.kt:328-340`：

```kotlin
val deadline = SystemClock.elapsedRealtime() + ProbeBudgetMs   // 400
for (u in units) {
    for (cn in intArrayOf(0, 1, 2)) {
        if (SystemClock.elapsedRealtime() > deadline) {        // ← 只在循环头检查
            AppLog.w(TAG, "hw volume probe timeout (${ProbeBudgetMs}ms), fallback digital")
            return false
        }
        val cur = readVolumeCur(idx, cn) ?: continue           // 单次 controlTransfer 超时 800ms
        val range = readVolumeRange(idx, cn) ?: continue       // 再 800ms
        if (range.last - range.first < 64) continue
        if (!verifyVolumeWritable(idx, cn, range, cur)) continue  // 内部 4~6 次 × 800ms
        ...
```

`[直证]` 实测耗时：`probeMs=7267` / `7378` / `8081`（`UsbVolume.kt:242` 打点）。

`[推断]` 算术：单次 `verifyVolumeWritable` = 写 low(800) + 读(800) + 写 high(800) + 读(800) + 写回(800) ≈ 4s。检查点只在 `cn` 循环头，所以 **400ms 预算最多能被一次 verify 穿透 4~5 秒**；两次就是 7~8 秒，与实测吻合。

`[直证]` 代价：`06:49:51.595` 探测开始 → `06:49:59.206` 才 `output -> UAC exclusive`，**开独占要等 7.4 秒才有输出**。用户感受就是"卡好久"。

---

## 三、R162：seek 之后"进度跳变 + 一直缓冲 + 独占被解除"是同一条链

### 3.1 直证时间线（06:50:47 ~ 06:50:59）

```
06:50:47.028  SET_SCRATCH_SEEK_MODE（搓碟 seek 模式开启）→ plan SYSTEM_DIRECT ⇒ STREAM_PCM
06:50:47.181  UsbDiag: state=BUFFERING pos=115969
06:50:47.210  DS open [流式PCM/不落盘] → 06:50:47.210 DS close   ← 间隔 0ms
06:50:47.221  DS open → 06:50:47.221 DS close                     ← 又 0ms
06:50:48.247  DS open → 06:50:48.248 DS close
06:50:50.273  DS open → 06:50:50.274 DS close
06:50:48~50   java.io.EOFException ×3
06:50:50.299  UsbPerf: 独占会话释放 -> USB 带宽已释放（切歌/rebuild 窗口）
06:50:50.488  op=播放器错误 errorCode=2000(ERROR_CODE_IO_UNSPECIFIED) msg=Source error
              caused by: EOFException
06:50:50.859  uac ready（重建）→ 再 7.3s probe → 06:50:58.272 output
06:50:52.013  ApeTranscoder: 打碟采样输入 start=103969ms dur=30000ms → 0.2s 出 scratch
06:50:59.183  看门狗缓冲自愈 action=seekTo-currentPosition(G-06)
```

### 3.2 机制

`[直证]` `StreamingPcmDataSource.open()`（`:63-115`）：

```kotlin
val bytesPerSec = 44100L * 2 * 2
val dataLength = durationMs * bytesPerSec / 1000
totalLength = 44L + dataLength          // ← 声明「整曲长度」
...
val seekSeconds = if (dataSpec.position > 44L) (dataSpec.position - 44L) / bytesPerSec else 0L
val proc = ProcessBuilder(*cmd).start() // ← ffmpeg -ss seekSeconds，只从这一点往后转
return totalLength                      // ← 但返回的仍是整曲长度
```

`[推断]` 因果：ffmpeg 从 `seekSeconds` 起转，实际输出 ≈ `(总时长 - seekSeconds) × bytesPerSec`，**比声明的 `totalLength` 少一截**。ExoPlayer 按声明长度读，读到 pipe 的 `-1` 就判 `RESULT_END_OF_INPUT` → `EOFException` → `Source error 2000` → 服务重建输出 → **`独占会话释放`**。

这就完整解释了用户的三句话：

1. "还没缓冲完就开始播放，播着播着缓冲完了又变更进度" → 先播 30 秒打碟采样（`dur=30000ms`），真实流就绪后切回 → **位置跳变**。
2. "拖进度条卡好久之后终于开始播放，但实际还在缓冲，缓冲完又从另一个进度开始" → 同上，采样与真实流两个进度。
3. "卡到 USB 独占功能好像被突然解除，还得重新通过弹窗开启" → `EOFException` → rebuild → `独占会话释放`。

`[直证]` 同类历史：`FlacSeekTablePatcher.kt:19` 的注释已记录过"DS open#N → 立刻 DS close → load error → 3001"这一族现象，说明这是老问题的另一条分支，不是新引入的。

### 3.3 R165：整秒取整

`[直证]` `seekSeconds = (position - 44) / bytesPerSec`，`bytesPerSec = 176400`。整数除法丢小数 → **seek 落点最多偏 1 秒**（176400 字节）。

`[推断]` 这是"跳进度"的次要来源。30 秒采样那条是主因；但如果关掉搓碟 seek 模式，这条会变成主因（偏 0~1 秒，用户能听出来）。

### 3.4 修法方向（待开工）

1. **`totalLength` 必须减去 seek 偏移**：`44 + (durationMs - seekSeconds*1000) * bytesPerSec / 1000`，或者干脆返回 `C.LENGTH_UNSET` 让 EXO 按流式处理。
2. **seek 精度**：`seekSeconds` 用 `Double`（`ffmpeg -ss 103.969` 本来就支持小数）。
3. **不要在 `open()` 里同步 `probeDuration()`**（`:72`，又起一个 ffmpeg），改用已缓存的 duration。
4. **`STREAM_PCM` 打开失败不得触发输出 rebuild**：`EOFException` 应降级为"本首失败、换下一首/回落 SYSTEM_DIRECT"，**不能把独占会话一起拆掉**。这是用户"独占被解除"的直接痛点。

---

## 四、R163（已修正）：不是"读不出数据"，是**看门狗误杀正常播放**

### 4.1 我一开始判错了，必须改

第一版我写"转码就绪后 DS 仍读不出数据"。**这个判断是错的**，证据在同一段日志里：

```
06:55:05.006  看门狗 seek（posMs=0）
06:55:08.648  uac stats #7 framesW=542592 played=542592 underrun=0 xferErr=0
06:55:17.019  看门狗 seek（posMs=0）
06:55:18.648  uac stats #8 framesW=983808 played=983808 underrun=0
06:55:28.658  uac stats #9 framesW=1425024 played=1425024 underrun=0
06:55:29.025  selfHealCount=3 → 强制暂停
```

`[直证]` `played` 每次涨约 **44 万采样（10 秒）**，`underrun=0`、`xferErr=0`。**如果真读不出数据，`played` 不可能增长。** 音频一直在正常送到 DAC。

### 4.2 真因果

`[直证]` 每次看门狗触发时 `posMs=0`；同一时刻 DAC 端在正常出声。

`[推断]` 链条：**播放器位置上报停在 0（或不再推进）→ `buffering=true` 一直不清 → 看门狗每 12 秒判"缓冲超时"→ 强制 `seekTo-currentPosition(0)` → 打断正在播的流 → 重建输出 → 位置仍回 0 → 再判超时**。三次后 `selfHealCount=3` 直接**强制暂停**。

用户原话"播着播着就突然进入一直缓冲的状态"，逐字对上：**不是网络慢、不是解码慢，是看门狗把正常播放当成卡死，每 12 秒插一刀，最后把播放暂停。**

### 4.3 为什么位置会是 0

`[推断]` 两个候选，需一条定向日志分辨：

1. `plan=TRANSCODE_FLAC` 时 `totalLength`/`duration` 声明异常（与 R162 同源）→ EXO 认为时长 0 → position 无法推进。
2. `SET_SCRATCH_SEEK_MODE` 开启后播的是 30 秒 scratch，采样播完位置回 0，主播放器没接管。

`[待验]` 补一条日志即可定性：`DS open` 后打 `durationMs / totalLength / 首个 read 字节数`，并在看门狗触发时同时打 `player.duration` 与 `player.bufferedPosition`。

### 4.4 修法（两条都必须是硬条件）

1. **看门狗加否决条件**：触发前先看 DAC 端 `framesW/played` 是否在增长。**在增长就不许 seek**——有声音就不是卡死。这是最低成本的止血，能立刻消掉"播着播着变缓冲"。
2. `posMs=0` 且 `duration` 也异常时，**换路（回落 SYSTEM_DIRECT）**而不是反复 seek；连续 3 次失败应"降级并告知用户"，不是静默暂停。

### 4.5 顺带纠正一个设备归因

`[直证]` 用户以为是"切到双路正式版引擎"让硬件音量变好的，但日志显示真正的分界点是 **`UsbNew`（新型 USB 独占引擎）**：

```
06:54:56.863 I/Usb: bit-perfect route: zeroLoss=true sourceBits=16
06:54:56.871 I/UsbNew: plan rate=44100→44100 dacBits=16 bitPerfect=true resampled=false enc=2
06:54:56.907 I/UsbNew: 新独占已启动 rate=44100→44100 bits=16 ch=2 ... dac=16bit sync=ASYNC
06:54:56.908 I/UsbVolume: session ready hwVol=true probeMs=0
06:54:57.018 I/Usb: output -> UAC exclusive 44100Hz 2ch 16bit dev=Octave hwVol=true
06:54:57.018 I/Usb: v20 零损失 bit-perfect 生效：源==目标 16bit 2 ch @44100Hz，逐字节直传
```

`dev=Octave` + `UsbNew` 才是 `hwVol=true / probeMs=0` 的那条路。**换句话说：让硬件音量可用的不是"双路正式版"，是"新型 USB 独占引擎"。** 这两个设置项在用户心智里被合并了，记录时要分开。

### 4.6 零损失这次为什么没爆音（重要，别误判成"修好了"）

`[直证]` `sourceBits=16`、`dacBits=16`、`enc=2`、`bitPerfect=true`、`逐字节直传`。

`[推断]` **这次源是 16bit FLAC，走的是 16bit 整型直传，根本没进 FLOAT 分支**——所以 R153 的爆音链（FLOAT 位模式当 int32）**这次不会触发**。

**这不等于 R153 修好了。** 只要播 24/32bit 源，ExoPlayer 仍会以 `ENCODING_PCM_FLOAT` 进 sink，`bytePerfect` 的 `sink.enc == usbInputBytesPerSample` 仍会把 float 当 int32 送 DAC。R153 一字未改，风险原样保留。

---

## 五、R164：爆豆音一次都没响——触发点挂错了层级

### 5.1 直证

`[直证]` 全日志 `爆豆音触发` 与 `被开关闸拦下` **各 0 条**：

```
$ grep -c "爆豆音触发\|开关闸" app-20261126.log
0
```

`[直证]` 用户反复开关 8 次，每次 `popcorn` 真值都进 State，且 `isPlaying=true`：

```
06:54:22.677  设置项变化 ... popcorn=true  isPlaying=true
06:54:30.507  设置项变化 ... popcorn=false isPlaying=true
...（共 8 次往复）
```

`[直证]` 触发代码只在 `PlaybackScreen.kt:646-674`：

```kotlin
LaunchedEffect(playbackSettings.popcornSoundEnabled, state.isPlaying, coverPageState.dragMode) {
    if (!popcornSoundEnabled || !isPlaying || dragMode != None) { stop(); return@LaunchedEffect }
    while (isActive) {
        popcornSoundController.playRandomPop()
        delay(nextPopcornIntervalMs())
    }
}
```

### 5.2 根因

`[推断]` `LaunchedEffect` 属于 **大播放页 Composable**。用户在**设置页**开开关时，`PlaybackScreen` 不在 composition → 整段协程不运行 → `playRandomPop()` 一次都没被调用 → 连"被闸拦下"的日志都不会有（与实测 0 条吻合）。

`[直证]` 另外：当前代码**没有**"开启开关瞬间立即响一次"的逻辑，只有 `while` 循环。用户记忆里"开开关必响一次"是旧版行为（或他当时正好停在大播放页），现版本已不存在。

### 5.3 修法方向

1. 把"是否该响"的判定从 Composable 移到**服务层**（`PlaybackService` 的播放态回调 + 定时器），页面可见性不再决定功能是否工作。
2. 开关从 false→true 时**立即触发一次**（用户预期的行为），之后再进定时循环。
3. `playRandomPop()` 的三个分支（闸拦、独占叠加、SoundPool）都必须有日志——现在闸拦有，但**没被调用时完全静默**，这是这次排查多花时间的原因。

---

## 六、待验清单（换机不换结论，但要补三件事）

1. **Octave + 旧引擎，probe 移到 native open 之前** → 若 `ok` 且 `probeMs<100`，R161 假阴性成立。**不戴耳机做**。
2. **Octave + 零损失开启 + 固定电平测试音** → 确认 `06:54:56 zeroLoss=true` 那 1 小时里硬件音量**真的**在变（用户已说"真实生效"，但要在无音乐时用测试音复核一次，这是唯一能证明"这次不会爆音"的证据）。
3. **关掉 `SET_SCRATCH_SEEK_MODE` 再拖一次进度条** → 若 `EOFException` 消失，则 R162 的 `STREAM_PCM` 归因闭合；若仍在，需查 `TRANSCODE_FLAC` 分支。

---

## 七、与上一台 DAC 的对照总表（这是本次交叉验证最大的收获）

| 现象 | TEARS DSP（无物理音量键） | Octave（有物理音量键） | 共同根因 |
|---|---|---|---|
| 硬件音量判定 | probe 成功 → true，但写不进 | 旧引擎 probe 超时 → false，实际能调；新引擎 true 且真生效 | **probe 双向不可信**（R161） |
| 开独占延迟 | 未测 | 7.3~8.1 秒（probe 穿透预算） | `ProbeBudgetMs` 检查点错位（R161-2） |
| 拖进度卡死 | 有（R154） | 有，且伴随 EOFException + 独占释放 | 输出重建与 DataSource 生命周期耦合（R162） |
| 播着播着变缓冲 | 有 | 有（看门狗每 12 秒插一刀） | 位置上报为 0 触发看门狗误判（R163） |
| 有进度没声音 | 有（R157，`framesW` 停滞） | 未复现 | 需与 R162 同批梳理 |
| 零损失爆音 | **有（R153，满档）** | `zeroLoss=true` 跑过一段，未爆音，但**源是 16bit**（R166） | 24/32bit 源仍会进 FLOAT 直传（R153 未修） |
| 爆豆音 | 未测 | **完全不触发** | 触发点挂在大播放页（R164） |

**注意**：上一台"probe 成功但写不进"、这台"probe 失败但能写"——**两台设备恰好把 probe 的两个失效方向各演示了一遍**。所以修法不能是"放宽超时"或"收紧判定"，必须是**换验证手段**。
