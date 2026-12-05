# USB 独占 / DAC 硬件音量 / TMD 零损失爆音 —— 日志研究与根因

> 用户反馈时间：2026-11-26 04:48。日志包：`melodify-logs-20261126-044818.zip`（app 1.4.29 / versionCode 93，vivo V2307A，Android 16，DAC=TEARS DSP `vid=0x3302 pid=0x129e`）。
> 测试时段：04:35~04:48。**本文只做日志与源码研究，未改一行代码**（用户未喊开工）。
> 用户将换另一台 DAC 做交叉测试、日志稍后补发。本文结论以本机 TEARS DSP 为准，交叉测试后需复核 R156/R157 的设备相关性。

---

## ⚠️ 零、健康安全声明

用户 04:47 开「TMD 零损失」后耳机爆出巨大杂音，自述"耳朵都震聋了"。这是**可复现的、确定性的爆音 bug**，不是偶发。根因已在源码级锁定（第二节）。**在修复前，该开关对用户的听力构成持续风险**，台账标记为最高优先级（R153）。

---

## 一、五类现象的完整时间线（按日志逐行还原）

| 时刻 | 事件 | 日志关键行 |
|---|---|---|
| 04:35:37 | ①第一次开 USB 独占（此时暂停态 playWhenReady=false） | `设置项变化 ... exclusive=true changed=exclusive=true` |
| 04:35:39 | UAC 会话建立，但 App 是暂停态 | `uac ready ... 44100Hz 32bit` / `session ready hwVol=true mode=HARDWARE` |
| 04:35:39~04:40 | **点播放迟迟不出声**：G-51 门槛持续拦截暂停态 PCM | `1.4.10(G-51) 灌数据门槛生效 ... appWantsPlayback=false`（累计丢帧 100~500+） |
| 04:37:12 | 用户再次点大播放页播放键，才出声 | `PlaybackIntent 恢复播放 src=大播放页·播放/暂停按钮` → `G-02 START` |
| 04:37:21 | ②拖唱针 → 缓冲/出声态剧烈翻转 | state 机 `BUFFERING↔READY↔IDLE`，G-15 `PAUSE/START` 10ms 内连续翻转 |
| 04:37:51 | 看门狗强制解卡 | `1.4.4(G-06) buffering 看门狗：缓冲超时未恢复，强制重新定位解卡` |
| 04:37:54 | 播放器错误 | `errorCode=2000 ERROR_CODE_IO_UNSPECIFIED ... EOFException: null` |
| 04:37:54~58 | 重建 UAC，恢复 READY | `uac ready ... attempt=1/3` → `state=READY` |
| 04:40:55 | ③第二次开独占 | `session ready hwVol=true mode=HARDWARE` |
| 04:40:57 | 用户切 DAC 硬件音量模式 | `UsbVolumeMode: mode AUTO -> HARDWARE` / `mode changed -> true (db=-60.0)` |
| 04:41:16~04:44:48 | ④有进度没声音：静音帧暴涨 | UAC stats `sil` 35 万→386 万、`played` 停在 64 万、`used=0`，但 `posMs` 正常走 |
| 04:43~04:46 | ③调音量无效：多次音量手势只动系统音量 | `Volume: G-45 ... system=1.0/0.0`，`VolHandoff readback ok gain=1.000`（数字域），无硬件 db 写入行 |
| 04:47:24.353 | **⑤开 TMD 零损失 → 爆音** | `usbZeroLoss: false->true` |
| 04:47:24.371 | 逐字节直传生效（致命） | `v20 零损失 bit-perfect 生效：源==目标 32bit 2ch @44100Hz，逐字节直传` |
| 04:47:26 | UAC 统计已有 underrun | `uac stats #24 ... under=896` |
| 04:47:32.313 | 用户慌忙关掉零损失（仅 8 秒） | `usbZeroLoss: true->false` |
| 04:47:38 | 关独占，回退系统输出 | `exclusive off -> release dac and rebuild shared output` → `output -> shared` |
| 04:47:39 | 恢复系统输出（DSP 注入、AudioTrack configure） | `PcmDsp 普通模式 DSP 注入生效` / `AudioOut: output: 44100Hz 2ch 16bit` |

---

## 二、R153 爆音根因（源码级，确定性）

### 2.1 现象

开「TMD 零损失」（`usbZeroLoss`）后，DAC 输出极响白噪/爆音，损伤听力。日志明确在 04:47:24.371 打出"逐字节直传生效"。

### 2.2 直接根因：把 IEEE 754 浮点 PCM 的位模式当成整数 PCM 直送 DAC

关键代码 `UsbExclusiveAudioSink.kt:770-801`：

```kotlin
val bytePerfect =
    zeroLoss &&
        sink.enc == usbInputBytesPerSample &&      // ← 只比"字节数相等"
        srcChannels == usbChannels &&
        sink.sampleRate == usbFormat!!.sampleRate &&
        !dspActive &&
        popcornMix == null &&
        !scratchStreaming &&
        (playerVolume * UsbVolume.softwareGain()) >= 1f
if (bytePerfect) {
    buffer.get(outBytes, 0, need)                   // ← 逐字节原样拷贝，绕过任何转换
    ... "源==目标 32bit ... 逐字节直传"
}
```

**漏洞**：`bytePerfect` 用 `sink.enc == usbInputBytesPerSample` 判断"位深一致"，但这两个"4"语义完全不同：

| 量 | 值 | 真实含义 | 来源 |
|---|---|---|---|
| `usbInputBytesPerSample` | 4 | `C.ENCODING_PCM_FLOAT` = IEEE 754 浮点，4 字节/样本 | `UsbExclusiveAudioSink.kt:526-531`，源 format `pcm=4` |
| `sink.enc` | 4 (`ENC_32`) | 32bit **整数** PCM，4 字节/样本 | `UsbDac.kt:57-59`，UAC alt=3 (subslot=4) |

日志佐证源确为 FLOAT：
- 当时播放 `伍佰 And China Blue-梦醒时分.flac`，解码链路 `src=needsTranscode engine=stream plan=STREAM_PCM`（04:47:03）；scratch 命令 `-c:a pcm_s16le` 转 wav（04:47:06）。
- `Decode: container: mime=audio/raw codecs= rate=44100 ch=2 **pcm=4** bitrate=2822400`（04:45:55、04:47:39）。Android `C.ENCODING_*`：`2`=16BIT、`4`=**FLOAT**、`21`=24BIT、`22`=32BIT。04:45:46 那条 `audio/flac ... pcm=21` 正是 24BIT，证明 `pcm=4` 就是 FLOAT。

**为什么会爆音**：
- 正常路径 `convert()` → `readPcmSample()`（`UsbExclusiveAudioSink.kt:1054-1066`）对 FLOAT 用 `buffer.float` 正确读出 [-1,1] 浮点，再 `×2147483647` 转成整数 PCM。
- 零损失直传路径跳过了这一切，直接 `buffer.get(outBytes)`：把 float 的**二进制位模式**原样当作 int32 PCM 写入 UAC。
- 例：浮点 1.0f 的位模式 `0x3F800000` = 十进制 1,065,353,216，逼近 int32 满幅 2,147,483,647；-1.0f = `0xBF800000` ≈ -10.8 亿。正常音乐采样在 [-1,1] 之间剧烈波动，其位模式被当整数后就是**近满幅、随机跳变的大数值** → DAC 输出极响白噪 = 爆音。
- 源码 756-757 行注释自己就写着同类坑："MediaCodec 输出的 PCM 是小端，但 ByteBuffer 默认按大端读 float，不切成小端会把每个样本读成垃圾（**表现为极响的白噪**）"。这次是"浮点直接当整数传"的另一个同类坑。

### 2.3 为什么开零损失时没重建 sink（放大了问题）

对比每次开独占都有完整 `session ready` + `output -> UAC exclusive` 序列；04:47:24 开零损失**没有**这些行——零损失开关只改标志位 `UsbExclusiveSinkRef.zeroLossEnabled`（`UsbExclusiveAudioSink.kt:1762`），sink 复用已打开的那个（enc=4 整数端点）。于是配置期记住的 `usbInputEncoding=FLOAT`、`usbInputBytesPerSample=4` 与 sink.enc=4 精确命中 bytePerfect，坑被触发。

### 2.4 修复方向（开工必做，R153）

1. `bytePerfect` 条件增加 `usbInputEncoding != C.ENCODING_PCM_FLOAT`（以及任何"字节数相同但编码语义不同"的组合）；FLOAT 源一律走 `convert()`。
2. 全面排查所有"只看字节数相等就直传"的分支（含 `TrueSampleSink.kt`、`BitPerfectAudio.kt`、`UsbDac.kt` 相关 bit-perfect 判定），统一改成"编码语义一致"才算 bit-perfect。
3. 加一条护栏：直传命中时记录源 `pcmEncoding` 与目标 `enc`，并在开启零损失前对当前 format 做一次"可直传性"校验；不可直传时应明确告知用户"当前音源不满足零损失条件，已按普通路径输出"，而不是静默直传。
4. 补测试：构造 FLOAT 源 + ENC_32 sink 的组合，断言绝不走 bytePerfect。

---

## 三、R154/R155/R157 独占出声态状态机（同一条链路）

三个现象（开独占播放不出声、拖进度卡死、有进度没声音）本质是**暂停/重建/seek 窗口内的出声态不一致**：

- **G-51 灌数据门槛**（`appWantsPlayback=false` 时暂停态 PCM 流入被拦截）在会话刚建立、用户仍暂停时持续丢帧（04:35:39~04:40，累计 500+）。用户点播放后意图需经多次翻转才对齐（04:37:12 才 START）。
- **G-15 出声态翻转**在 seek/重建窗口内 PAUSE/START 10ms 内连续多次（04:37:40 三条），叠加 `under`(underrun) 从 7.4 万→30 万、`sil`(静音帧) 累计 300 万+，最终触发看门狗与 `EOFException` 播放器错误（04:37:54）。
- **有进度没声音**（04:41:16~04:44:48）：`sil` 涨到 386 万、`played` 停在 64 万、`used=0`——ring 被静音填满、worker 未真正灌 PCM，但 ExoPlayer 的 `posMs` 照常推进，所以"进度在走、耳朵没声"。
- **恢复**：用户关独占（04:47:38）回退到系统 output（共享 AudioTrack）立刻恢复。

**结论**：这几条不能各自打补丁，需要在开工时对独占出声态状态机（`appWantsPlayback` / `paused` / `setPlayerPlaying` / G-15/G-16/G-20/G-51 护栏、scratch 转码与 ring 写的竞态）做一次系统性梳理。UI 需补 buffering 提示（用户明确抱怨）。

---

## 四、R156 DAC 硬件音量失效（待交叉测试复核）

- 04:40:57 切硬件模式：`UsbVolumeMode: mode AUTO->HARDWARE`、`UsbVolume: mode changed -> true (db=-60.0)`。
- 04:43~04:46 用户多次调音量：`Volume: G-45 音量解耦手势结束 ... system=1.0/0.0`；`VolHandoff` 全程 `readback ok gain=1.000`（这是**数字域**增益读回，硬件模式下恒满档，见 `UsbVolume.kt:219-223` `softwareGain()` 在 HARDWARE 返回 1f）。
- 硬件 db 写入路径：`UsbVolume.applyFraction()` HARDWARE 分支（`UsbVolume.kt:192-205`）→ `SmoothVolumeHandoff.requestHardware()`（`SmoothVolumeHandoff.kt:153-170`，50ms 节流）→ `writeHardware()` → native `setHardwareVolumeDb()`。写入失败会打 `hw volume write failed`（`UsbVolume.kt:284-289`），**本日志未见该行**。
- "显示硬件可用"仅来自 `probeHardwareVolume()` 成功（`UsbVolume.kt:238`），probe 成功不代表后续 set 有效。

**待查（结合交叉 DAC）**：①音量手势是否真走到 `applyFraction` 的 HARDWARE 分支；②native `setHardwareVolumeDb` 是否真的写到 DAC Feature Unit、写值是否被硬件接受；③probe 与 set 的能力判断是否一致。不同 DAC 行为可能不同，须等用户第二台 DAC 日志。

---

## 五、其他观察

- 全时段 `err=0 short=0 pkterr=0 wdog=0`，USB 传输层本身无硬错误；问题集中在**上层状态机**与**编码语义判断**。
- `under`（underrun）在多段暴涨（最高 30 万+），与静音帧灌入、ring 空转一致。
- env 快照导出时 `usbDacActive=false / usbZeroLoss=false / engine=stream`——导出时用户已关掉独占和零损失（回退系统输出），与 04:47:38 的关独 DSL 一致。
- DSD/高规格：本包 ses 主要播 44100Hz/16bit mp3 与 44100Hz 的 FLAC 转 PCM，未见新的 DSD 异常；这部分沿用上轮 DSD 结论。

---

## 六、开工优先级建议

1. **R153（爆音/健康安全）**——最高优先级，先修 FLOAT 误判直传，杜绝开零损失爆音。
2. **R154/R155/R157（独占出声态状态机）**——系统性梳理，补 buffering 提示。
3. **R156（硬件音量）**——等交叉 DAC 日志，确认设备相关性后再改。

所有改动待用户喊「开工」，并建议修复后针对"零损失 + FLOAT 源 + 硬件音量 + 拖进度"组合做专项真机回归。
