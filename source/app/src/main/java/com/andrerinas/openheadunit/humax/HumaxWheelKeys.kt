package com.andrerinas.openheadunit.humax

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import com.andrerinas.openheadunit.carplay.CarPlayRuntime
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.Settings
import com.shilapi.xcertplay.media.HumaxCallCard
import com.shilapi.xcertplay.media.HumaxCalls
import com.shilapi.xcertplay.media.MediaCommand

/**
 * HUMAX 方向盘按键接收与门控。
 *
 * 移植自 kiaplay 的 HumaxWheelKeys（GPL-3.0），本项目以 AGPL-3.0 发布
 * （见仓库 LICENSE），保留此署名；已剥离其音源租约（仪表域，后置）、
 * 按键学习与车载蓝牙音频模式（fork 无此概念，媒体/电话键恒加，焦点门控保留）。
 *
 * 固件机制：不是系统广播。CarMainService 扫描声明了 GLOBAL_BUTTON 的 receiver、
 * 读其 `com.humaxdigital.metadata.GLOBAL_KEYS` XML 元数据建表，再定向投递
 * （extra 名 [Intent.EXTRA_KEY_EVENT]，值是完整 KeyEvent）。三个 receiver
 * 分管语音/媒体/通话，manifest 里以 INJECT_EVENTS 权限限制发送方防伪造。
 *
 * 不要用 PackageManager 动态启停 receiver 组件：固件缓存已发现的元数据，
 * 不跟踪会话期组件开关，禁用后语音键不恢复。receiver 恒 enabled/可发现，
 * 启停只在本对象 [enabled] 集合把关；进程启动时把组件状态复位为 DEFAULT
 * 清历史禁用残留。
 */
internal object HumaxWheelKeys {
    private val main = Handler(Looper.getMainLooper())
    private val router = HumaxKeyRouter()
    private var context: Context? = null
    private var running = false
    private var recovered = false

    /** 媒体焦点是否还在我们手里；丢焦点 = 用户切了原车音源，此时不再抢媒体键。 */
    private var mediaFocusOwned = true

    private val components = listOf(
        HumaxVoiceKeyReceiver::class.java,
        HumaxMediaKeyReceiver::class.java,
        HumaxCallKeyReceiver::class.java,
    )

    @Volatile
    private var enabled = emptySet<Class<*>>()

    @Volatile
    private var lastEvent = "none"

    @Volatile
    private var broadcasts = 0L

    @Volatile
    private var inactiveBroadcasts = 0L

    @Volatile
    private var malformedBroadcasts = 0L

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            if (running) main.postDelayed(this, 500)
        }
    }

    /**
     * 清历史禁用残留（kiaplay 0.2.24 踩坑）：固件缓存已发现的元数据，
     * 会话期组件开关不被跟踪。receiver 保持可发现，路由在下方把关。
     */
    fun recover(context: Context) {
        if (recovered) return
        recovered = true
        components.forEach { component(context, it) }
    }

    /** CarPlayRuntime 启动时调用；500ms tick 轮询会话/焦点/开关状态。 */
    fun start(context: Context) {
        if (!HumaxPlatform.detected()) return
        main.post {
            recover(context)
            this.context = context.applicationContext
            if (!running) {
                running = true
                tick.run()
            } else {
                refresh()
            }
        }
    }

    fun stop() {
        main.post {
            running = false
            main.removeCallbacks(tick)
            enabled = emptySet()
            mediaFocusOwned = true
            router.reset()
        }
    }

    /** 音频焦点变化转发（AndroidMediaSink 协调器 → CarPlayRuntime → 这里）。 */
    fun focusChanged(change: Int) {
        main.post {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> mediaFocusOwned = false
                AudioManager.AUDIOFOCUS_GAIN -> mediaFocusOwned = true
            }
            refresh()
        }
    }

    fun refreshSettings() {
        main.post { refresh() }
    }

    private fun refresh() {
        val app = context ?: return
        val active = CarPlayRuntime.state.value.connected &&
            HumaxPlatform.detected() && Settings(app).humaxControls
        val wanted = if (!active) emptySet() else buildSet {
            add(HumaxVoiceKeyReceiver::class.java)
            if (mediaFocusOwned) add(HumaxMediaKeyReceiver::class.java)
            add(HumaxCallKeyReceiver::class.java)
        }
        if (wanted != enabled) {
            enabled = wanted
            if (!active) router.reset()
            AppLog.i("Humax controls active=$active receivers=${wanted.size} mediaFocusOwned=$mediaFocusOwned")
        }
    }

    private fun component(context: Context, type: Class<*>) {
        runCatching {
            val name = ComponentName(context, type)
            val state = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            if (context.packageManager.getComponentEnabledSetting(name) != state) {
                context.packageManager.setComponentEnabledSetting(
                    name, state, PackageManager.DONT_KILL_APP,
                )
            }
        }.onFailure { AppLog.w("Humax receiver update failed: ${it.javaClass.simpleName}") }
    }

    fun receive(context: Context, intent: Intent, type: Class<*>) {
        if (intent.action != "android.intent.action.GLOBAL_BUTTON") return
        broadcasts++
        recover(context)
        @Suppress("DEPRECATION")
        val e = runCatching {
            intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
        }.getOrNull()
        if (e == null) {
            malformedBroadcasts++
            AppLog.w("Humax broadcast missing KeyEvent")
            return
        }
        // 实车判断"广播到底到没到"的唯一证据：无 iPhone 时按语音键看这行。
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
            AppLog.i("Humax broadcast received key=${e.keyCode} scan=${e.scanCode}")
        }
        if (!CarPlayRuntime.state.value.connected) {
            inactiveBroadcasts++
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
                AppLog.i("Humax broadcast key=${e.keyCode} ignored: no active CarPlay session")
            }
            return
        }
        val app = this.context ?: context.applicationContext
        if (!Settings(app).humaxControls || type !in enabled) return
        handleKeyEvent(e, "broadcast")
    }

    /**
     * 前台注入兜底：固件对部分键既广播又注入前台窗口，Router 去重保证只动作一次。
     * 返回 true = 已消费（哪怕 Router 判定为重复副本），不吞 Back/音量等表外键。
     */
    fun handleKeyEvent(e: KeyEvent, source: String): Boolean {
        val app = context ?: return false
        if (!CarPlayRuntime.state.value.connected ||
            !Settings(app).humaxControls || !ownsKey(e.keyCode)
        ) return false
        if (e.action != KeyEvent.ACTION_DOWN && e.action != KeyEvent.ACTION_UP) return false
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
            AppLog.i("Humax input source=$source key=${e.keyCode} downTime=${e.downTime}")
        }
        val action = router.accept(
            HumaxKeyRouter.Input(
                e.keyCode,
                e.action == KeyEvent.ACTION_DOWN,
                e.downTime,
                e.eventTime,
                e.repeatCount,
                e.isLongPress,
                e.isCanceled,
                e.deviceId,
            ),
        ) ?: return true
        val sent = when (action) {
            HumaxKeyRouter.Action.SIRI -> CarPlayRuntime.requestSiri()
            HumaxKeyRouter.Action.NEXT -> CarPlayRuntime.sendMediaKey(MediaCommand.NEXT)
            HumaxKeyRouter.Action.PREVIOUS -> CarPlayRuntime.sendMediaKey(MediaCommand.PREVIOUS)
            HumaxKeyRouter.Action.PLAY_PAUSE -> CarPlayRuntime.sendMediaKey(MediaCommand.TOGGLE)
            HumaxKeyRouter.Action.ANSWER_OR_DIAL -> when (HumaxCalls.current()?.phase) {
                HumaxCallCard.Phase.RINGING -> CarPlayRuntime.answerCall()
                HumaxCallCard.Phase.ACTIVE, HumaxCallCard.Phase.DIALING -> CarPlayRuntime.endCall()
                null -> CarPlayRuntime.requestSiri() // 空闲：Siri 拨号，无 InitiateCall 线格式
            }
            HumaxKeyRouter.Action.END ->
                if (HumaxCalls.current() != null) CarPlayRuntime.endCall() else false
        }
        lastEvent = "source=$source key=${e.keyCode} action=$action sent=$sent"
        AppLog.i("Humax $lastEvent") // never include number, contact or call UUID
        return true
    }

    fun ownsKey(keyCode: Int): Boolean = when (keyCode) {
        231 -> HumaxVoiceKeyReceiver::class.java in enabled
        274, 275, 166, 167 -> HumaxMediaKeyReceiver::class.java in enabled
        5, 6 -> HumaxCallKeyReceiver::class.java in enabled
        else -> false
    }

    fun report(): String = "Humax controls: receivers=${enabled.size} discovery=static-passive " +
        "platform=${HumaxPlatform.detected()} sessionActive=${CarPlayRuntime.state.value.connected} " +
        "setting=${context?.let { Settings(it).humaxControls }} " +
        "broadcasts=$broadcasts inactive=$inactiveBroadcasts malformed=$malformedBroadcasts " +
        "last=$lastEvent"
}

class HumaxVoiceKeyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) =
        HumaxWheelKeys.receive(context, intent, javaClass)
}

class HumaxMediaKeyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) =
        HumaxWheelKeys.receive(context, intent, javaClass)
}

class HumaxCallKeyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) =
        HumaxWheelKeys.receive(context, intent, javaClass)
}
