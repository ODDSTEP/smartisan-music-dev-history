import java.io.InputStreamReader
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    // [效果验证] Roborazzi 快照测试插件
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "com.smartisan.music"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "cn.chuizi.music"
        minSdk = 27
        targetSdk = 36
        // [1.4.30] 积压清空批：17 条待办一次性收口。
        // 爆音链（编码语义/零损失翻闸/软件静音逃生）、卡死链（framesPlayed 口径/看门狗判据/
        // 流式 seek EOF）、音频行为（真交叉淡化队列桥、爆豆音调度下沉）、
        // UI（文件夹编辑模式 B 方案、专辑卡隐藏、歌曲页右滑变灰、搜索来源图标下线）、
        // 日志（P 心跳/TR 聚合/VOL/PC/UI MISMATCH/单调毫秒）。
        // 1.4.29 已出包（93），本轮递增到 94。
        // [1.4.33] 1.4.32 真机验收第1部分失败项整改：USB卡死/零损失闸门/通知栏切歌/
        // 进度条重播/智能过渡重复开头/隐藏场景置灰+收起+分界线/专辑右滑/莫奈分界线/苏芳底栏。
        // 1.4.32 已出包（96），本轮递增到 97。
        // [1.4.36] 真机反馈二次整改：空白区弹窗死代码/通知焦点token判据/渐变收口同源/
        // 彩色列表全局放行/专辑字母栏补位/进度条落点/自动切歌无声envelope链/DAC验证三连。
        // 1.4.35 已出包（99），本轮递增到 100。
        // [1.4.38] 播放栏渐变整体回归最初始版本（v16 引入时实现，1.4.25~1.4.35 一致）。
        // [1.4.39] USB 四连修复（④验证态切歌不清/②验证音并发/③暂停恢复空转/①DSD日志补点）
        //   + 通知两修（⑤喜欢/循环图标自带色切换/⑥关大按钮点通知文字回原页）
        //   + ⑦播放栏渐变方案B（1.4.24 视觉机制 + forceTransition 四开关任一放行）。
        // 1.4.46 已出包（110），本轮递增到 111（四报错根治 + 插件开关 + 同名去重 + 四平台内置源）。
        // [1.4.53] V161 真机反馈根治首次编进 APK：B站流403带Cookie下载 / 在线页标准列表式UI /
        //   原生源仓库App内页 / 收藏夹弹窗标准样式 / 右侧拖拽条防误触三点菜单。
        // 1.4.52 已出包（116），本轮递增到 117。
        // [V168] 研发数据累加 + App 内展示/GitHub 同步 + 界面预览图 + 文档统一。
        // [V169] B站取流403根治（桌面UA）+ 真流播（边下边播）+ 支付跳转 + 研发数据口径整改。
        // [V170] 赞助方向纠错（收款码存相册）+ 字幕选轨 + 弹窗就绪 + 日志开关 + 联系开发者。
        // [V171] 底栏尺寸恢复/分组标题固定/收藏夹排序行删除/编辑弹窗对齐标准/字幕改 wbi 接口。
        // [V174] 收藏夹菜单去取消收藏(8项)/查看UP主反查mid直达主页/在线歌曲信息补背景/设置项蓝字随主题。
        // [V176] 弹窗结构纠正：底部=标题栏(上圆角)+直角内容；居中=灰卡(四角圆)+白直角内容。
        // [V177] 卡片圆角治理：同卡多项 RowShape.at；档位组首尾圆角。
        // [V178] 在线卡片统一标准卡/输入法焦点根治/编辑收藏夹保存入口修复。
        versionCode = 127
        versionName = "1.5.4"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["appLabel"] = "锤子音乐"

        // 1.4.11 · S12：三包收敛为 1 个正式版。原 B/A/C 三套真实播放引擎全部编进本包，
        // 由 EngineModeStore 做运行时模式切换（设置里选，重启生效），功能一个不丢。
        // 保留 PLAYBACK_ENGINE/ENGINE_LABEL 两个 BuildConfig 字段（历史 30+ 引用点不动），
        // 值固定 official；真正的当前引擎由 FlavorDecodeFrontend/FlavorPlaybackEngine 门面分派。
        buildConfigField("String", "PLAYBACK_ENGINE", "\"official\"")
        buildConfigField("String", "ENGINE_LABEL", "\"正式版·三引擎可选(v1.4.24)\"")
        // 整改版本标识：来自 gradle.properties 单点定义，日志头会打印，用于区分 v9/v10/v11 各轮。
        // [v21] 修正中文标识乱码：java.util.Properties 规范按 ISO-8859-1 读，直接 findProperty
        // 拿到的是"æ›º"这类乱码（v19 包内 build= 已实测是乱码）。这里显式按 UTF-8 读文件，
        // 再把非 ASCII 字符转成 \uXXXX 写进 Java 字符串字面量，日志头的 build= 才是正常中文。
        val buildLabel: String =
            run {
                val f = rootProject.file("gradle.properties")
                val p = Properties()
                if (f.exists()) {
                    f.inputStream().use { p.load(InputStreamReader(it, Charsets.UTF_8)) }
                }
                p.getProperty("music.buildLabel") ?: "dev"
            }
        val buildLabelLiteral =
            buildLabel
                .map { c ->
                    when {
                        c == '"' -> "\\\""
                        c == '\\' -> "\\\\"
                        c.code in 32..126 -> c.toString()
                        else -> String.format("\\u%04x", c.code)
                    }
                }
                .joinToString("")
        buildConfigField("String", "BUILD_LABEL", "\"$buildLabelLiteral\"")
    }

    signingConfigs {
        create("release") {
            storeFile = file(System.getenv("SMARTISAN_KEYSTORE") ?: "/workspace/chuizi-music.jks")
            storePassword = System.getenv("SMARTISAN_STORE_PASS") ?: "chuizi2025"
            keyAlias = System.getenv("SMARTISAN_KEY_ALIAS") ?: "chuizi"
            keyPassword = System.getenv("SMARTISAN_KEY_PASS") ?: "chuizi2025"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    // 关键：让 .so 以「解压落盘」方式安装到 nativeLibraryDir。
    // targetSdk>=29 有 W^X 限制，app 数据目录（filesDir 等）里的二进制禁止 exec；
    // 而 nativeLibraryDir 是系统信任的可执行目录。APE 转码需要以独立进程运行内置
    // ffmpeg，因此必须让 libffmpegbin.so 落盘到这里，才能被 ProcessBuilder 直接执行。
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // USB 独占（UAC 直出）的原生层：usbfs 等时传输必须走 native，
    // Java/Kotlin 侧拿不到 usbfs 的 fd ioctl 能力。
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    defaultConfig {
        externalNativeBuild {
            cmake {
                // 只编 64 位：NDK r26 + 16KB 页对齐，armeabi-v7a 无实际收益且增加体积
                abiFilters += listOf("arm64-v8a")
            }
        }
        // nativeLibraryDir 里只保留 arm64-v8a，与上面 CMake 的编译口径一致。
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }
    ndkVersion = "26.1.10909125"

    testOptions {
        // [效果验证] Robolectric 渲染真实资源（dimen/color/drawable）必需
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            test.systemProperty("robolectric.graphicsMode", "NATIVE")
            // [效果验证] 严格审计门禁：./gradlew testDebugUnitTest -DstrictEffectAudit=true
            // 把 Gradle JVM 的 -D 转发到 fork 出的测试 JVM（否则测试读 System.getProperty 为空）
            test.systemProperty(
                "strictEffectAudit",
                System.getProperty("strictEffectAudit", "false"),
            )
        }
    }

    // [效果验证·注意] 两个历史空壳测试 AppIconManagerTest / LovedSongsModelsTest
    // 引用了源码中不存在的符号（AppIcon/resolveAppIcon、sortLovedSongEntries/LovedSongsSortMode），
    // 使 compileDebugUnitTestKotlin 整体失败——项目历来只出包不跑 unit test，故从未暴露。
    // 这是"登记了但没做"的又一铁证。已把它们移到 artifact/disabled-tests 备份，
    // 待用户拍板「补实现」或「正式删除」。不篡改内容、随时可还原。
}

// [效果验证] Roborazzi 快照测试配置
// baseline 存到 app/src/test/screenshots（纳入版本管理，便于 review 每次视觉变更）
roborazzi {
    outputDir.set(file("src/test/screenshots"))
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set(
                output.versionName.map { versionName ->
                    "ChuiziMusic-$versionName.apk"
                }
            )
        }
    }
}

dependencies {
    // [架构升级] Hilt 2.58（AGP 9 / KSP2 兼容），先接入 Android 入口与 domain 使用点。
    implementation(project(":core:domain"))
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.appcompat.resources)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.media3.common)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    // [在线音乐] 网络层 + 扫码登录 + 网络封面 + Lua 插件运行时
    implementation(libs.okhttp)
    implementation(libs.gson)
    implementation(libs.zxing.core)
    implementation(libs.coil)
    implementation(libs.coil.compose)
    implementation(libs.luaj.jse)
    // 音频标签读写（编辑歌曲信息直接写回文件本身）
    implementation(libs.jaudiotagger)
    implementation(libs.material.color.utilities)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    constraints {
        implementation(libs.androidx.dynamicanimation) {
            because("Align the transitive transition runtime with the title-bar reference test")
        }
    }
    ksp(libs.androidx.room.compiler)
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    // [效果验证] Roborazzi 快照测试：Compose 效果自动对比（纯 JVM，无需模拟器）
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui)
    testImplementation(libs.androidx.compose.ui.graphics)
    testImplementation(libs.androidx.compose.material3)
    testImplementation(libs.androidx.compose.foundation)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    testImplementation(libs.robolectric)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.dynamicanimation)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

// ============================================================================
// [1.4.25·R76] BASS native 调用隔离 —— 构建期强制检查
// ----------------------------------------------------------------------------
// 背景：1.4.24 的「点歌闪退」(fid==null on BASS_ChannelGetInfo) 根因是 Kotlin 侧
// 用 by lazy 每次访问都去 native 重读句柄，close() 之后仍有代码去读 —— 典型的
// C 句柄 use-after-free。BASS 是裸 Int 句柄 + C API：没有所有权、没有 RAII、
// 没有编译器保护。调用点一旦散落，这类崩溃只能靠人记，迟早复发。
//
// 硬规则：app/src/main/java 下，除 playback/BassEngine.kt 外，禁止出现任何
// BASS native 函数调用。
//   · 放行：全大写标识符 = 常量或纯数据构造
//           （BASS_FX.BASS_BFX_BQF_PEAKINGEQ、BASSmix.BASS_MIXER_NODE(...)）
//   · 拦截：含小写字母的 PascalCase 标识符 = native 函数
//           （BASS_ChannelGetInfo / BASS_FX_TempoCreate / BASS_Mixer_ChannelRemove）
// 命中即让 preBuild 失败，因此 assembleRelease / bundleRelease 全部跑不过。
// 正确改法：在 BassEngine 里加一个 withLock + closed 短路的封装方法，外部只调它。
// ============================================================================
val bassIsolationCheck =
    tasks.register("verifyBassIsolation") {
        group = "verification"
        description = "R76：BASS native 调用必须只出现在 BassEngine.kt"
        val srcRoot = file("src/main/java")
        val allowedPath =
            file("src/main/java/com/smartisan/music/playback/BassEngine.kt").canonicalPath
        val reportFile = layout.buildDirectory.file("reports/bass-isolation.txt")
        inputs.dir(srcRoot)
            .withPropertyName("bassIsolationSources")
            .withPathSensitivity(org.gradle.api.tasks.PathSensitivity.RELATIVE)
        outputs.file(reportFile)
        doLast {
            val blockComment = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)
            val lineComment = Regex("""//[^\n]*""")
            // 类名限定调用：BASS.xxx( / BASSmix.xxx( / BASS_FX.xxx(
            // 注意：前面允许是 "."，因为全限定写法 com.un4seen.bass.BASS.BASS_xxx(...)
            // 必须能拦到；用 \b 保证不会误伤 MyBASS.Foo( 这类自定义标识符。
            val qualified =
                Regex(
                    """\b(BASS|BASS_FX|BASSmix|BASSFLAC|BASSOPUS|BASS_DSD|BASSWASAPI|BASSDirect)""" +
                        """\s*\.\s*([A-Za-z_][A-Za-z0-9_]*)\s*\(""",
                )
            // 裸调用：import 后直接 BASS_xxx(
            val bare = Regex("""\b(BASS_[A-Za-z0-9_]+)\s*\(""")

            val violations = mutableListOf<String>()
            srcRoot
                .walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.path }
                .forEach { f ->
                    if (f.canonicalPath == allowedPath) return@forEach
                    // 剥注释，但保留换行数，保证报出的行号是源码真实行号。
                    val noBlock =
                        blockComment.replace(f.readText()) { m ->
                            "\n".repeat(m.value.count { it == '\n' })
                        }
                    val code = lineComment.replace(noBlock, "")
                    fun lineOf(idx: Int) = code.substring(0, idx).count { it == '\n' } + 1
                    fun isFunction(name: String) = name.any { it.isLowerCase() }

                    // 先扫限定调用，记下已覆盖的区间，避免同一次调用被 bare 规则重复报一遍。
                    val covered = mutableListOf<IntRange>()
                    qualified.findAll(code).forEach { m ->
                        if (isFunction(m.groupValues[2])) {
                            covered += m.range
                            violations +=
                                "${f.relativeTo(srcRoot)}:${lineOf(m.range.first)} → ${m.value.trim()}"
                        }
                    }
                    bare.findAll(code).forEach { m ->
                        val inside = covered.any { m.range.first >= it.first && m.range.last <= it.last }
                        if (!inside && isFunction(m.groupValues[1])) {
                            violations +=
                                "${f.relativeTo(srcRoot)}:${lineOf(m.range.first)} → ${m.value.trim()}"
                        }
                    }
                }

            val out = reportFile.get().asFile
            out.parentFile?.mkdirs()
            out.writeText(
                if (violations.isEmpty()) {
                    "OK: BASS native calls are confined to BassEngine.kt\n"
                } else {
                    violations.joinToString("\n", postfix = "\n")
                },
            )

            if (violations.isNotEmpty()) {
                throw org.gradle.api.GradleException(
                    "R76 硬规则被破坏：BASS native 调用只允许出现在 BassEngine.kt。\n" +
                        violations.joinToString("\n") +
                        "\n改法：在 BassEngine 内新增 withLock + closed 短路的封装方法，外部只调封装。" +
                        "\n依据：docs/下版本提醒事项.md · R76；技术文档总集 §9.9",
                )
            }
        }
    }

tasks.named("preBuild") { dependsOn(bassIsolationCheck) }

// ============================================================================
// [1.4.29·R130] 构建后 JNI 符号校验
// ----------------------------------------------------------------------------
// 为什么要有这一步：R128 的 BASS 结构体被 R8 删空，整条构建链没有任何检查，
// 直到真机点歌 SIGABRT 才暴露。这里在 assembleRelease 之后解包 APK，
// 直接读 classes*.dex 的字符串池，断言 native 侧 GetFieldID 要用的字段名
// 与 JNI 方法名都还在；少一个就让构建失败。
// 与 R76 的 verifyBassIsolation 互补：那条查源码调用边界，这条查产物。
// ============================================================================
fun dexStringPool(bytes: ByteArray): Set<String> {
    fun u32(off: Int): Int =
        (bytes[off].toInt() and 0xFF) or
            ((bytes[off + 1].toInt() and 0xFF) shl 8) or
            ((bytes[off + 2].toInt() and 0xFF) shl 16) or
            ((bytes[off + 3].toInt() and 0xFF) shl 24)
    if (bytes.size < 0x40) return emptySet()
    val count = u32(0x38)
    val base = u32(0x3C)
    if (count <= 0 || base <= 0 || base >= bytes.size) return emptySet()
    val out = HashSet<String>(count.coerceAtLeast(16))
    for (i in 0 until count) {
        val idOff = base + i * 4
        if (idOff + 3 >= bytes.size) break
        var p = u32(idOff)
        if (p <= 0 || p >= bytes.size) continue
        // string_data_item: uleb128 utf16_size, 然后 MUTF-8 字节，0 结尾。
        while (p < bytes.size) {
            val b = bytes[p].toInt() and 0xFF
            p++
            if (b and 0x80 == 0) break
        }
        val start = p
        while (p < bytes.size && bytes[p].toInt() != 0) p++
        // 断言用的名字全是 ASCII；非 ASCII 字符串按 Latin-1 读出也不会误判成目标名。
        out += String(bytes, start, p - start, Charsets.ISO_8859_1)
    }
    return out
}

val verifyReleaseJniSymbols =
    tasks.register("verifyReleaseJniSymbols") {
        group = "verification"
        description = "R130：解包 release APK，断言 JNI 结构体字段与 native 方法未被 R8 删除"
        mustRunAfter("assembleRelease")
        doLast {
            val apkDir = layout.buildDirectory.dir("outputs/apk/release").get().asFile
            val apk =
                apkDir.listFiles()
                    ?.filter { it.isFile && it.extension == "apk" }
                    ?.maxByOrNull { it.lastModified() }
                    ?: throw org.gradle.api.GradleException(
                        "R130 找不到 release APK，请先运行 assembleRelease",
                    )
            val required =
                listOf(
                    // BASS_CHANNELINFO（BASS_ChannelGetInfo 回写）
                    "freq", "chans", "ctype", "origres", "plugin", "sample",
                    // BASS_BFX_BQF（BASS_FXSetParameters 回写；EQ 每一段都靠它）
                    "lFilter", "fCenter", "fGain", "fBandwidth", "fQ", "fS", "lChannel",
                    // BASS_MIXER_NODE（交叉淡化混音节点）
                    "pos",
                    // USB 独占 JNI：这些方法必须在，否则独占打不开/写不进 PCM。
                    // [1.4.30] nativeDrain 换成 nativeFlush：drain 已随 R162/R179 删除
                    // （它会阻塞到环形缓冲播完，是"拖进度条卡住"的根因）。
                    "nativeOpen", "nativeWrite", "nativeStart", "nativeFlush",
                    "nativeClose", "nativeSetVolume", "nativeVolumeRange",
                )
            val pool = HashSet<String>()
            ZipFile(apk).use { zip ->
                zip.entries()
                    .asSequence()
                    .filter { it.name.matches(Regex("classes\\d*\\.dex")) }
                    .forEach { entry ->
                        zip.getInputStream(entry).use { pool += dexStringPool(it.readBytes()) }
                    }
            }
            val missing = required.filter { it !in pool }
            val report = layout.buildDirectory.file("reports/jni-symbols.txt").get().asFile
            report.parentFile?.mkdirs()
            report.writeText(
                buildString {
                    appendLine("APK: ${apk.name}")
                    appendLine("dex strings: ${pool.size}")
                    if (missing.isEmpty()) {
                        appendLine("OK: all JNI symbols present")
                    } else {
                        missing.forEach { appendLine("MISSING: $it") }
                    }
                },
            )
            if (missing.isNotEmpty()) {
                throw org.gradle.api.GradleException(
                    "R130 JNI 符号校验失败：${missing.joinToString()} 在 dex 字符串池中不存在。\n" +
                        "说明 proguard keep 规则失效，或对应字段/方法已被删除。\n" +
                        "先查 app/proguard-rules.pro 的 BASS / USB keep 段；报告见 ${report.path}",
                )
            }
        }
    }

tasks.matching { it.name == "assembleRelease" }.configureEach {
    finalizedBy(verifyReleaseJniSymbols)
}
