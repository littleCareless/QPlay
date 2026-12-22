package com.andrerinas.openheadunit.humax

import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * 日夜联动轮询源：无广播可用，投影页 resumed 时每 2s 在单线程 worker 读
 * [HumaxPlatform.night]（含两次有界 vhal exec），结果 post 回主线程；
 * generation token 防 stop 后迟到回调。值变化才回调，避免重复下发。
 *
 * 移植自 kiaplay 的 KiaNightSource（GPL-3.0），本项目以 AGPL-3.0 发布
 * （见仓库 LICENSE），保留此署名。
 *
 * 降级：平台探测不过 → 不轮询、不下发（iPhone 自己决定外观）；
 * 自动档读不到 VHAL → 退 Android uiMode 夜色；uiMode 未定义 → 保持上一状态不翻转。
 */
internal class HumaxNightSource(
    context: Context,
    private val changed: (Boolean) -> Unit,
) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadScheduledExecutor {
        Thread(it, "humax-day-night").apply { isDaemon = true }
    }
    private var future: ScheduledFuture<*>? = null
    private var generation = 0
    private var lastDelivered: Boolean? = null

    fun start() {
        stop()
        if (!HumaxPlatform.detected()) return
        val token = generation
        future = io.scheduleWithFixedDelay({
            val result = runCatching { HumaxPlatform.night(app) }.getOrNull()
                ?: androidUiModeNight()
            if (result != null) {
                main.post {
                    if (generation == token && future != null && result != lastDelivered) {
                        lastDelivered = result
                        changed(result)
                    }
                }
            }
        }, 0, 2, TimeUnit.SECONDS)
    }

    fun stop() {
        generation++
        future?.cancel(true)
        future = null
    }

    fun close() {
        stop()
        io.shutdownNow()
    }

    /** VHAL 读不到时的降级；UI_MODE_NIGHT_UNDEFINED 返回 null（保持上一状态）。 */
    private fun androidUiModeNight(): Boolean? =
        when (app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) {
            Configuration.UI_MODE_NIGHT_YES -> true
            Configuration.UI_MODE_NIGHT_NO -> false
            else -> null
        }
}
