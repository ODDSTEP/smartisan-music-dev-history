package com.smartisan.music.effects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [1.4.40·通知真机变色 + 系统卡片随机图标 + 渐变三态接缝 + 四种收口曲线 + m4a日志] 源码级契约测试。
 *
 * 口径同 V139：只验证「决定用户可见效果的关键判据/取色放行/资源色值/日志打点没被回退」
 * （AGENTS 护栏③——断到最终可见量，不只验字段存在），不等同真机效果验收。
 * 真机效果（尤其通知颜色、USB 卡死、DSD 噪音）以 1.4.40 验收清单为准，本测试不谎称修好。
 */
class V140ContractTest {
    private val root = File("src/main/java/com/smartisan/music")
    private val resRoot = File("src/main/res")
    private fun read(rel: String): String = File(root, rel).readText()
    private fun res(rel: String): String = File(resRoot, rel).readText()

    // ① 通知颜色真机修复：vector 用字面色值（不再 @color 引用，RemoteViews 在 SystemUI 进程解析不到），且有夜间版。
    @Test
    fun `通知图标颜色用字面色值并有昼夜两套`() {
        val favOn = res("drawable/notif_ic_fav_on.xml")
        val favOff = res("drawable/notif_ic_fav_off.xml")
        assertTrue("fav_on 须用字面色值红", favOn.contains("fillColor=\"#e64040\""))
        assertTrue("fav_off 须用字面色值主文字色", favOff.contains("fillColor=\"#101010\""))
        assertTrue("fav_on 不得再引用 @color（RemoteViews 解析失败会变白）",
            !favOn.contains("@color/"))
        // 夜间版存在且色值不同
        val favOnNight = res("drawable-night/notif_ic_fav_on.xml")
        val favOffNight = res("drawable-night/notif_ic_fav_off.xml")
        assertTrue("夜间 fav_on 须为浅红", favOnNight.contains("fillColor=\"#ff6b6b\""))
        assertTrue("夜间 fav_off 须为白", favOffNight.contains("fillColor=\"#ffffffff\""))
        // provider 用 setImageViewResource 切自带色资源（vivo 上 setColorFilter 失效）
        val provider = read("playback/ChuiziCustomNotificationProvider.kt")
        assertTrue("收藏键须 setImageViewResource 切资源", provider.contains("notif_ic_fav_on"))
    }

    // ② 系统卡片随机图标：换成标准交叉双箭头（与大播放页同款），不再是旧的自绘曲线。
    @Test
    fun `系统卡片随机图标换成标准交叉双箭头`() {
        val shuffle = res("drawable/ic_notif_shuffle.xml")
        assertTrue("随机图标 pathData 须换成标准 Material shuffle",
            shuffle.contains("M10.59,9.17") && shuffle.contains("14.83,13.58"))
        assertTrue("系统卡片须用 ic_notif_shuffle",
            read("playback/PlaybackNotification.kt").contains("R.drawable.ic_notif_shuffle"))
    }

    // ③ 三态接缝：播放栏主体与列表同口径（无 forceTransition），收口色与底栏同口径（monetSurface）。
    @Test
    fun `三态接缝两端取色口径统一`() {
        val bar = read("ui/shell/playback/PlaybackBar.kt")
        // 主体不再 forceTransition=true（那是图1顶断根因）
        assertTrue("播放栏主体不得再 forceTransition=true",
            !bar.contains("forceTransition = true"))
        // 收口色与底栏 MusicBottomBar 用同一函数 monetSurface
        assertTrue("收口色须 monetSurface 与底栏同源",
            bar.contains("monetSurface(R.color.bottom_bar_gradient_top, 0.12f)"))
        val bottomBar = read("ui/shell/tabs/MusicBottomBar.kt")
        assertTrue("底栏顶部须也是 monetSurface(bottom_bar_gradient_top, 0.12f)",
            bottomBar.contains("monetSurface(R.color.bottom_bar_gradient_top, 0.12f)"))
    }

    // ④ [1.4.41] 9 种收口曲线：1.4.24原版 + 原4 + 4倒转；枚举 + 曲线函数 + 设置页持久化 + 示意图。
    @Test
    fun `九种收口曲线有科学依据且可选项带示意图`() {
        val curve = read("ui/theme/PlaybackSeamCurve.kt")
        assertTrue("须有原 4 种曲线",
            curve.contains("CLASSIC_ARC") && curve.contains("COSINE_EASE") &&
                curve.contains("CATENARY") && curve.contains("BEZIER_TENSION"))
        // [1.4.41] 9 形状：4 个倒转 + 1.4.24 原版
        assertTrue("须有 4 个倒转形状",
            curve.contains("CLASSIC_ARC_INV") && curve.contains("COSINE_EASE_INV") &&
                curve.contains("CATENARY_INV") && curve.contains("BEZIER_TENSION_INV"))
        assertTrue("须有 1.4.24 独立形状", curve.contains("LEGACY_1_4_24"))
        assertTrue("须有 displayOrder 9 项", curve.contains("displayOrder"))
        // 余弦缓动两端导数为 0（用 sin²），悬链线用 cosh，贝塞尔用二分采样——都有科学依据
        assertTrue("余弦缓动须 sin² 实现", curve.contains("sin(PI.toFloat()"))
        assertTrue("悬链线须 cosh 实现", curve.contains("cosh("))
        assertTrue("贝塞尔须二分采样", curve.contains("cubicBezierEase"))
        // 曲线高度函数须被播放栏与示意图复用
        assertTrue("播放栏须用 seamCurveHeight",
            read("ui/shell/playback/PlaybackBar.kt").contains("seamCurveHeight"))
        val settings = read("ui/settings/ColorThemeSettingsPage.kt")
        assertTrue("设置页须有曲线选择器", settings.contains("PlaybackSeamCurvePicker"))
        assertTrue("选择器须用真实曲线函数画示意图",
            settings.contains("Canvas(") && settings.contains("seamCurveHeight"))
        // [1.4.41·4c] 标题右三角折叠
        assertTrue("过渡开关须有矢量三角折叠", settings.contains("SmartisanCaret"))
        // 持久化
        assertTrue("MonetStore 须持久化曲线样式",
            read("data/settings/MonetStore.kt").contains("KeyPlaybackSeamCurve"))
    }

    // ⑤ m4a 日志完善：开播时打系统音量/静音/路由快照。
    @Test
    fun `m4a无声日志补全系统音量静音路由快照`() {
        val monitor = read("playback/AudioOutputMonitor.kt")
        assertTrue("须打 ringerMode", monitor.contains("ringer="))
        assertTrue("须打 streamMusic 音量", monitor.contains("streamMusic="))
        assertTrue("须打 musicActive", monitor.contains("musicActive="))
        assertTrue("须打路由输出设备", monitor.contains("outputs="))
        assertTrue("须打 App setVolume 与 softGain",
            monitor.contains("appVolume=") && monitor.contains("softGain="))
        assertTrue("PlaybackService 须 attach context",
            read("playback/PlaybackService.kt").contains("AudioOutputMonitor.attach(this)"))
    }

    // ⑥ USB 卡死日志缺口：恢复与哨兵两处打点。
    @Test
    fun `USB恢复与进度哨兵补诊断日志`() {
        val sink = read("playback/UsbExclusiveAudioSink.kt")
        assertTrue("恢复瞬间须打诊断日志", sink.contains("RESUME reconcile anchorFr="))
        assertTrue("进度哨兵须打诊断日志", sink.contains("POS_SENTINEL usbSampleRate<=0"))
    }

    // ⑦ 版本号（不再写死具体版本，避免每次升版都踩；只校验格式合法且 versionCode 同步）
    @Test
    fun `版本号合法且versionCode同步`() {
        val gradle = File("build.gradle.kts").readText()
        val vn = Regex("versionName\\s*=\\s*\"([^\"]+)\"").find(gradle)!!.groupValues[1]
        val vc = Regex("versionCode\\s*=\\s*(\\d+)").find(gradle)!!.groupValues[1].toInt()
        // [V170] 用户要求升到 1.5.0：格式校验改为语义化版本 1.x.y，不再锁死 1.4.x。
        assertTrue("versionName 须为 1.x.y 语义化版本，当前=$vn", vn.matches(Regex("1\\.\\d+\\.\\d+")))
        assertTrue("versionCode 须 >= 100（1.4.24 起基线），当前 vc=$vc", vc >= 100)
    }

    // [1.4.42] 本轮整改契约断言

    /** 渐变只收窄边界带：从曲线边界起 bandDepth 内完成过渡，不改取色色值。 */
    @Test
    fun `渐变收窄边界带且不改取色色值`() {
        val bar = read("ui/shell/playback/PlaybackBar.kt")
        // [1.4.43] 用户真机反馈 8dp 边界带略明显 → 适度加到 11dp（更柔和但不回旧 14~28dp）
        assertTrue("须有收窄渐变带常量 PlaybackBarGradientBandDepth=11dp",
            bar.contains("PlaybackBarGradientBandDepth = 11.dp"))
        assertTrue("渐变终点须为曲线边界+bandDepth（不再铺到底部）",
            bar.contains("endY = yTop + bandDepth"))
        assertFalse("不得再出现渐变铺到底部的旧写法",
            bar.contains("endY = size.height,"))
    }

    /** 三角纯展示不可点、9形状只由开关单值控制。 */
    @Test
    fun `渐变过渡开关三角纯展示不可点`() {
        val s = read("ui/settings/ColorThemeSettingsPage.kt")
        assertTrue("三角方向须由开关单值决定", s.contains("caretExpanded = playbackTransition"))
        assertTrue("不得残留独立 seamExpanded 状态声明", !s.contains("var seamExpanded"))
        assertTrue("9形状展开只由 playbackTransition 控制", s.contains("if (playbackTransition) {"))
        // MonetSwitchRow 内三角不再套 clickable（onCaretClick 参数保留仅为签名兼容）
        assertTrue("三角展示不得依赖 onCaretClick 才渲染",
            s.contains("if (trailingCaret != null) {") && !s.contains("trailingCaret != null && onCaretClick != null"))
    }

    /** 智能过渡方向B：gapless 优先（顺序播放不淡化）+ 随机播放才 crossfade。 */
    @Test
    fun `智能过渡方向B顺序播放gapless`() {
        val c = read("playback/SmartCrossfadeController.kt")
        assertTrue("须有 shouldCrossfade 判断", c.contains("fun shouldCrossfade"))
        assertTrue("顺序播放须判 gapless", c.contains("reason=sequential(shuffle-off)"))
        assertTrue("真混音桥须有 crossfadeAllowed（开关+shuffle）",
            read("playback/BassCrossfadeQueue.kt").contains("fun crossfadeAllowed()"))
        assertTrue("DataSource 真混音须受 shuffle 控制",
            read("playback/StreamingPcmDataSource.kt").contains("BassCrossfadeQueue.crossfadeAllowed()"))
    }

    /** DSD 转码加低通滤波；ALAC 高解析探测扩展。 */
    @Test
    fun `DSD低通与ALAC探测扩展`() {
        val transcoder = read("playback/ApeTranscoder.kt")
        assertTrue("DSD 转码须加低通滤波", transcoder.contains("lowpass=frequency=22050"))
        assertTrue("ALAC 高解析启发式须存在", transcoder.contains("isHighResM4aByMediaStore"))
        assertTrue("ALAC 尾部 moov 探测须存在", transcoder.contains("peekTailForAlac"))
    }

    /** 一诺千年根因：回填写覆盖层 + 通知 UI 刷新。 */
    @Test
    fun `一诺千年回填通知UI刷新`() {
        val lib = read("playback/LocalAudioLibrary.kt")
        assertTrue("须有回填后通知回调", lib.contains("onLibraryMetadataChanged"))
        assertTrue("回填须写 TagOverride 覆盖层", lib.contains("TagOverrideStore.put"))
        assertTrue("服务须注入 notifyChildrenChanged 回调",
            read("playback/PlaybackService.kt").contains("localAudioLibrary.onLibraryMetadataChanged"))
    }

    // ===== [1.4.43] 三项「1.4.42 有头没尾/实测没生效」修复契约 =====

    /** ① ALAC 高解析探测：规格来源改为 MediaMetadataRetriever，判定放宽（不再只信 MediaStore 列）。 */
    @Test
    fun `ALAC探测改用Retriever规格来源`() {
        val t = read("playback/ApeTranscoder.kt")
        assertTrue("高解析探测须用 MediaMetadataRetriever 读规格",
            t.contains("MediaMetadataRetriever()") && t.contains("METADATA_KEY_SAMPLERATE"))
        assertTrue("判定须放宽为 采样率>=88.2k 且(码率>1.5M 或 位深>=24)",
            t.contains("sampleRate >= 88_200 && (bitRate > 1_500_000 || bits >= 24)"))
        assertTrue("不得再强依赖 MediaStore size>20MB 作为硬门槛",
            !t.contains("bitRate > 1_500_000 && size > 20L"))
    }

    /**
     * [1.4.44] ALAC 无声根治：小米 ROM 上 MediaStore 四列 query 因毒列(sample_rate/bit_rate)
     * 整条失败 → mime 空 → 旧代码早退 → retriever 兜底从未执行 → SYSTEM_DIRECT 无声。
     * 修法：毒列与可靠列拆成两条独立 query；mime/规格一律 retriever 优先；mime 空不再早退；
     * 且无条件诊断日志杜绝静默失效。
     */
    @Test
    fun `ALAC探测毒列拆分与无条件诊断日志`() {
        val t = read("playback/ApeTranscoder.kt")
        assertTrue("MIME/SIZE 须单独查，不与 sample_rate/bit_rate 毒列混在一条 query",
            t.contains("可靠两列：单独查，绝不能和毒列混在一条 query 里"))
        assertTrue("毒列须单独 try 且失败静默",
            t.contains("毒列：单独 try，失败静默"))
        assertTrue("retriever 须优先读 MIMETYPE（绕开 MediaStore 不可靠 mime）",
            t.contains("METADATA_KEY_MIMETYPE"))
        assertTrue("mime 读不到不得早退（删掉 !isMp4 && !isAlacMime 直接 return）",
            !t.contains("if (!isMp4 && !isAlacMime) return@runCatching false"))
        assertTrue("须有 unconditional 诊断日志（落空也打规格）",
            t.contains("非高解析，放行SYSTEM_DIRECT"))
    }

    /** ② 渐变过渡开关小三角：调用处须传 modifier，否则 Canvas 0×0 不可见。 */
    @Test
    fun `渐变过渡小三角传modifier可见`() {
        val s = read("ui/settings/ColorThemeSettingsPage.kt")
        // 定位 trailingCaret 块内的 SmartisanCaret 调用必须带 modifier=...fillMaxSize
        val block = s.substringAfter("trailingCaret = { down ->")
            .substringBefore("caretExpanded = playbackTransition")
        assertTrue("SmartisanCaret 调用须传 modifier 才能渲染（1.4.42 漏传=0×0不可见）",
            block.contains("SmartisanCaret") && block.contains("modifier =") &&
                block.contains("fillMaxSize()"))
    }

    /** ③ 专辑名回填：backfillOne 回填 album，override 传可信 albumFromTag（不再写死 null）。 */
    @Test
    fun `专辑名回填并写覆盖层`() {
        val bf = read("playback/SuspiciousTagBackfill.kt")
        assertTrue("回填须读内嵌 album 过 cleanFileTag(ALBUM)",
            bf.contains("cleanFileTag(tags.album, MetadataSanitizer.Kind.ALBUM)"))
        assertTrue("回填结果须带 albumFromTag 供 override 精确覆盖",
            bf.contains("albumFromTag") && bf.contains("val albumFromTag: String?"))
        val lib = read("playback/LocalAudioLibrary.kt")
        assertTrue("override 回调须传 albumFromTag（不得再写 album=null 放弃覆盖）",
            lib.contains("onBackfilled = { entity, albumFromTag ->") &&
                lib.contains("album = albumFromTag"))
    }

    // ===== [1.4.43 第二轮] 真机反馈四项：DSD噪音/7c缓冲卡死/切引擎独占/渐变已在上更新 =====

    /** ① DSD 独占噪音根治：转码目标 88.2k→44.1k（44.1k 是该 DAC under 正常的稳定率）。 */
    @Test
    fun `DSD转码目标改为44100根治UAC噪音`() {
        val t = read("playback/ApeTranscoder.kt")
        assertTrue("DSD 转码目标须为 44100（88.2k 在 UAC 反馈端点失稳）",
            t.contains("DSD_PCM_SAMPLE_RATE_HZ = 44_100"))
        assertFalse("不得再回到 88200", t.contains("DSD_PCM_SAMPLE_RATE_HZ = 88_200"))
        assertTrue("低通 22050Hz 须保留（44.1k 奈奎斯特）",
            t.contains("lowpass=frequency=22050"))
    }

    /** ② 7c 缓冲卡死：看门狗 audible 分支一次即 seekTo 解卡。 */
    @Test
    fun `缓冲卡死一次即解卡`() {
        val p = read("playback/PlaybackService.kt")
        assertTrue("frozen 阈值须为 1（一次即解卡）",
            p.contains("maxSinkReportFrozen = 1"))
        // [1.4.45] seekTo 解卡动作仍在，只是位置改用保底值 rescuePos（curPos 退化时防从头播）
        assertTrue("须保留 seekTo 解卡动作",
            p.contains("target.seekTo(rescuePos)") || p.contains("target.seekTo(curPos)"))
    }

    /** ③ 切引擎独占重建：轮询等 DAC 重枚举 + 权限丢失时重弹 USB 授权框。 */
    @Test
    fun `切引擎独占重建重弹授权框`() {
        val p = read("playback/PlaybackService.kt")
        assertTrue("须有切引擎独占重建方法",
            p.contains("fun restoreExclusiveAfterEngineChange()"))
        // [审计整改·阶段三#15] 方法体迁至 PlaybackEngineDelegate，判据随迁（行为强度不变）。
        val engine = read("playback/PlaybackEngineDelegate.kt")
        assertTrue("权限丢失时须调 UsbDac.ensure 重弹授权框",
            engine.contains("UsbDac.ensure(applicationContext)"))
        assertTrue("拿到权限后须重建独占",
            engine.contains("refreshUsbRoute(prefChanged = true)"))
        assertTrue("须轮询等 DAC 重枚举（非一次性 600ms）",
            engine.contains("findDac(it)") && engine.contains("maxAttempts"))
    }

    // ===== [1.4.43 第三轮] 真机反馈 8 类问题（③联网研究另议，本轮改 5 项）=====

    /** ① 编辑 DSD 补录行保存失败：Files 表 URI 不能走 createWriteRequest，须直接落盘。 */
    @Test
    fun `编辑DSD补录行跳过createWriteRequest直接落盘`() {
        val o = read("ui/components/TrackInfoOverlays.kt")
        assertTrue("须识别补录行（mediaId 非纯数字）",
            o.contains("isFileBackfill"))
        assertTrue("补录行须跳过 createWriteRequest",
            o.contains("SDK_INT >= 29 && !isFileBackfill"))
        assertTrue("补录行须直接 doWrite 落盘",
            o.contains("isFileBackfill && android.os.Build.VERSION.SDK_INT >= 29") &&
                o.contains("doWrite()"))
    }

    /** ② 长歌名不滚动：标题 BasicText 须补 softWrap=false（副标题一直有）。 */
    @Test
    fun `小播放栏标题补softWrap使跑马灯生效`() {
        val b = read("ui/shell/playback/PlaybackBar.kt")
        // 标题块（title + smartisanMarquee）内须有 softWrap=false
        val titleBlock = b.substringAfter("BasicText(\n                                            title,")
            .substringBefore("BasicText(\n                                            artist,")
        assertTrue("标题 BasicText 须有 softWrap=false 才能让 basicMarquee 生效",
            titleBlock.contains("softWrap = false"))
        assertTrue("标题仍须套 smartisanMarquee",
            titleBlock.contains("smartisanMarquee()"))
    }

    /** ④a 硬件音量验证自动暂停：playTestTone 在播放态先暂停歌曲再播测试音。 */
    @Test
    fun `硬件音量验证自动暂停当前歌曲`() {
        val probe = read("playback/UsbVolumeProbe.kt")
        assertTrue("须有 requestPause 回调注入点",
            probe.contains("var requestPause: (() -> Unit)?"))
        assertTrue("播放态须调 requestPause 自动暂停",
            probe.contains("pause() // 触发播放器暂停"))
        assertTrue("须等暂停生效（wantsPlayback 翻转）再播测试音",
            probe.contains("UsbExclusiveSinkRef.current?.wantsPlayback ?: false") &&
                probe.contains("等待歌曲暂停生效耗时"))
        val svc = read("playback/PlaybackService.kt")
        assertTrue("PlaybackService 须注入 requestPause",
            svc.contains("UsbVolumeProbe.requestPause = {"))
    }

    /** ⑤ 调音量响应及时：system-sync 音量变化须 immediate 跳过渐变。 */
    @Test
    fun `系统音量同步即时生效不渐变`() {
        val v = read("playback/UsbVolume.kt")
        assertTrue("system-sync 须 immediate=true（跳过平滑渐变）",
            v.contains("applyFraction(frac, immediate = true, source = \"system-sync\")"))
    }

    /** ⑥⑦ 切引擎 1004：新 player 须用独立 LoadControl，不复用旧实例（looper 冲突）。 */
    @Test
    fun `切引擎重建用独立LoadControl根治1004`() {
        // [审计整改·阶段三#15] 引擎重建方法体迁至 PlaybackEngineDelegate，判据随迁（强度不变）。
        val p = read("playback/PlaybackEngineDelegate.kt")
        assertTrue("切引擎须新建 DefaultAllocator",
            p.contains("val newAllocator ="))
        assertTrue("切引擎须新建独立 TunableLoadControl",
            p.contains("val loadControl = TunableLoadControl(newAllocator)"))
        assertTrue("字段须指向新 LoadControl",
            p.contains("playbackLoadControl = loadControl"))
    }

    /** ③ 方案A：DSD/冷格式走一次性落盘 FLAC，不再走实时 ffmpeg pipe 供数。 */
    @Test
    fun `DSD冷格式改落盘FLAC根治后台卡顿`() {
        val t = read("playback/ApeTranscoder.kt")
        assertTrue("须识别 bassUnsafe 冷格式改走落盘",
            t.contains("val bassUnsafeCold = plan == DecodePlan.STREAM_PCM &&"))
        assertTrue("实时 pipe 仅保留给非冷格式（BASS 专有能力）",
            t.contains("plan == DecodePlan.STREAM_PCM && !bassUnsafeCold"))
        assertTrue("冷格式须打标记并 fall through 到 prepareForPlayback 落盘链路",
            t.contains("DS open [方案A/落盘FLAC]") &&
                t.contains("OfficialDecodeFrontend.isBassUnsafe(context, uri)"))
    }
}
