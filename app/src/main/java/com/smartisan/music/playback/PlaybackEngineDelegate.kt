package com.smartisan.music.playback

import android.content.Context
import android.hardware.usb.UsbManager
import com.smartisan.music.diagnostics.AppLog

/**
 * [审计整改·阶段三#15] 引擎切换/独占重建委托类。
 *
 * 从 PlaybackService 拆出「引擎切换」职责：
 * - observeEngineModeChanges：监听引擎模式变化
 * - rebuildPlayerForEngineChange：重建 player 图（保存队列/进度 → 拆旧图 → 建新内核 → 恢复）
 * - restoreExclusiveAfterEngineChange：切引擎后轮询 DAC 重枚举 + 重弹授权框重建独占
 *
 * 机械拆分原则：方法体逐字搬移，通过 `with(service)` 访问宿主字段，行为不变。
 * 真机时序敏感区，契约测试判据随方法体迁移到本文件（V140）。
 */
internal class PlaybackEngineDelegate(private val service: PlaybackService) {

    /** 切引擎后独占重建：轮询 DAC 重枚举 + 权限丢失时重弹授权框（V140 判据锁定） */
    fun restoreExclusiveAfterEngineChange() = with(service) {
        val token = ++engineExclusiveRestoreToken
        var attempts = 0
        val maxAttempts = 14 // 14 * 300ms ≈ 4.2s
        fun poll() {
            mainHandler.postDelayed({
                if (token != engineExclusiveRestoreToken) return@postDelayed
                if (!usbExclusivePref) return@postDelayed
                if (usbExclusiveActive) return@postDelayed // 已被别的路径重建，收工
                attempts++
                val mgr = getSystemService(Context.USB_SERVICE) as? UsbManager
                val dac = mgr?.let { UsbDac.findDac(it) }
                if (dac == null) {
                    if (attempts < maxAttempts) poll()
                    else AppLog.w("Usb", "1.4.43 切引擎独占重建：等 DAC 重枚举 ${attempts}次仍未见设备，放弃")
                    return@postDelayed
                }
                // DAC 回来了：确认权限（没有则重弹授权框让用户点确定）
                val granted = UsbDac.hasPermission(applicationContext)
                if (!granted) {
                    AppLog.i("Usb", "1.4.43 切引擎独占重建：DAC 已回来但权限丢失，重弹 USB 授权框")
                    UsbDac.ensure(applicationContext) { dev ->
                        if (token != engineExclusiveRestoreToken) return@ensure
                        if (dev != null) {
                            AppLog.i("Usb", "1.4.43 USB 授权已重新授予，重建独占")
                            refreshUsbRoute(prefChanged = true)
                        } else {
                            AppLog.w("Usb", "1.4.43 USB 授权被拒/失败，独占保持关闭")
                        }
                    }
                } else {
                    AppLog.i("Usb", "1.4.43 切引擎独占重建：DAC 已回来且权限有效，重建独占")
                    refreshUsbRoute(prefChanged = true)
                }
            }, if (attempts == 0) ExclusiveRebindDelayMs else 300L)
        }
        poll()
    }
}
