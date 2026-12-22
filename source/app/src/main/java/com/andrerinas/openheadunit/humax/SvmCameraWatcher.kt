package com.andrerinas.openheadunit.humax

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.provider.Settings

/**
 * SVM/360 全景与倒车影像的让出信号：广播 + Settings.Global 双通道。
 *
 * 移植自 kiaplay 的 SvmCameraWatcher（GPL-3.0），本项目以 AGPL-3.0 发布
 * （见仓库 LICENSE），保留此署名。
 *
 * 全景是系统应用的全屏 Activity（不是悬浮层），投影页会正常 onPause→onStop、
 * Surface 被销毁；会话不拆，退出后靠恢复逻辑重挂画面。广播可能漏
 * （跨 UID、进程被杀时注册丢失），所以同时观察 Global 项兜底。
 * 注意固件拼写就是 STOPED（少一个 P）。
 */
internal class SvmCameraWatcher(
    private val handler: Handler,
    private val log: (String) -> Unit,
    private val changed: (Boolean) -> Unit,
) {
    companion object {
        const val ACTION_CAM_STARTED = "com.humaxdigital.automotive.camera.ACTION_CAM_STARTED"
        const val ACTION_CAM_STOPED = "com.humaxdigital.automotive.camera.ACTION_CAM_STOPED"
        const val GLOBAL_CAMERA_IS_STARTED = "CAMERA_IS_STARTED"
        const val GLOBAL_CAMERA_IS_STARTED_QUALIFIED = "android.extension.car.CAMERA_IS_STARTED"
    }

    private var registered = false
    private var observed = false

    /** 是否曾观察到该协议（广播或 Global 项有 0/1 值）；无此协议的车机不做额外恢复。 */
    var supported = false
        private set
    var active = false
        private set

    private fun update(value: Boolean, source: String, force: Boolean = false) {
        supported = true
        if (value == active && !force) return
        active = value
        log("SVM ${if (value) "started" else "stopped"} source=$source pid=${android.os.Process.myPid()}")
        changed(value)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_CAM_STARTED -> update(true, "broadcast")
                // force：即使 active 已是 false 也触发一次恢复，覆盖漏掉 STARTED 的情况。
                ACTION_CAM_STOPED -> update(false, "broadcast", force = true)
            }
        }
    }

    private var context: Context? = null
    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            context?.let(::refresh)
        }
    }

    /** 依次读全名、短名，取第一个 ∈{0,1} 的值（全名优先）；都不是则该设备无此协议，不动作。 */
    fun refresh(context: Context) {
        val values = listOf(GLOBAL_CAMERA_IS_STARTED_QUALIFIED, GLOBAL_CAMERA_IS_STARTED).map { name ->
            val value = runCatching {
                Settings.Global.getInt(context.contentResolver, name, -1)
            }.getOrDefault(-1)
            log("SVM $name=$value pid=${android.os.Process.myPid()}")
            value
        }
        val value = values.firstOrNull { it == 0 || it == 1 } ?: return
        update(value == 1, "global")
    }

    fun register(context: Context) {
        if (registered) return
        this.context = context
        val filter = IntentFilter(ACTION_CAM_STARTED).apply { addAction(ACTION_CAM_STOPED) }
        // Manufacturer priv-apps can have a different uid from both us and system_server.
        // These are advisory UI signals: they never authorize vehicle writes.
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION") context.registerReceiver(receiver, filter)
            }
            registered = true
            log("SVM watcher registered exported=true")
        }.onFailure { log("SVM broadcast registration failed: ${it.javaClass.simpleName}") }
        runCatching {
            for (name in listOf(GLOBAL_CAMERA_IS_STARTED_QUALIFIED, GLOBAL_CAMERA_IS_STARTED)) {
                context.contentResolver.registerContentObserver(
                    Settings.Global.getUriFor(name), false, observer,
                )
                observed = true
            }
        }.onFailure { log("SVM global observer unavailable: ${it.javaClass.simpleName}") }
        refresh(context)
    }

    fun close(context: Context) {
        if (registered) runCatching { context.unregisterReceiver(receiver) }
        if (observed) runCatching { context.contentResolver.unregisterContentObserver(observer) }
        registered = false
        observed = false
        this.context = null
    }
}
