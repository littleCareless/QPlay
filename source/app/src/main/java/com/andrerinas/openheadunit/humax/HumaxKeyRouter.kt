package com.andrerinas.openheadunit.humax

/**
 * HUMAX 方向盘按键纯逻辑状态机（无 Android 依赖，可单测）。
 *
 * 移植自 kiaplay 的 HumaxKeyRouter（GPL-3.0），本项目以 AGPL-3.0 发布
 * （见仓库 LICENSE），保留此署名。
 *
 * 固件白名单只有 15 个键能进 GLOBAL_BUTTON 链，标准媒体键 85/87/88 不在其中，
 * 方向盘根本不产生——这里保留 85/87/88 映射只作前台注入兜底路的兼容。
 * 166/167 在本固件是播放/暂停（kiaplay 实车结论），不是键名语义的频道上下；
 * 若实车发现是切台/切歌，只改下面这张映射表一行。
 */
internal class HumaxKeyRouter {
    enum class Action { SIRI, NEXT, PREVIOUS, PLAY_PAUSE, ANSWER_OR_DIAL, END }

    data class Input(
        val key: Int,
        val down: Boolean,
        val downTime: Long,
        val eventTime: Long,
        val repeat: Int = 0,
        val longPress: Boolean = false,
        val canceled: Boolean = false,
        val device: Int = 0,
    )

    private data class Press(val at: Long, var fired: Boolean = false)

    private val presses = HashMap<Pair<Int, Int>, Press>()
    private val completed = HashMap<Pair<Int, Int>, Long>()

    fun reset() {
        presses.clear()
        completed.clear()
    }

    fun accept(e: Input): Action? {
        val action = when (e.key) {
            231 -> Action.SIRI // KEYCODE_VOICE_ASSIST
            274, 87 -> Action.NEXT // KEYCODE_MEDIA_STEP_FORWARD / KEYCODE_MEDIA_NEXT
            275, 88 -> Action.PREVIOUS // KEYCODE_MEDIA_STEP_BACKWARD / KEYCODE_MEDIA_PREVIOUS
            166, 167, 85 -> Action.PLAY_PAUSE // KEYCODE_CHANNEL_UP/DOWN 本固件=播放暂停
            5 -> Action.ANSWER_OR_DIAL // KEYCODE_CALL
            6 -> Action.END // KEYCODE_ENDCALL
            else -> return null // 音量/MODE/POWER/MUTE/HOME 留给原车，不抢
        }
        val key = e.device to e.key
        // The explicit broadcast can arrive after the foreground copy has finished.
        // Fence completed event timestamps, not downTime: some vendor injectors use downTime=0.
        if (e.canceled) {
            presses.remove(key)
            completed[key] = maxOf(completed[key] ?: Long.MIN_VALUE, e.eventTime)
            return null
        }
        if (e.eventTime <= (completed[key] ?: Long.MIN_VALUE)) return null
        if (e.down) {
            val old = presses[key]
            // A synthetic long DOWN keeps the original downTime. Never reset on repeat.
            val press = if (old == null || old.at != e.downTime) {
                if (e.repeat > 0 && !e.longPress) return null
                Press(e.downTime).also { presses[key] = it }
            } else old
            if (press.fired) return null
            if (action == Action.SIRI && !e.longPress) return null // 短按等 UP，长按事件即触发
            press.fired = true
            return action
        }
        val press = presses.remove(key) ?: return null // orphan/repeated UP must not fire
        if (press.at != e.downTime || e.eventTime < press.at) return null
        completed[key] = e.eventTime
        if (press.fired) return null
        return if (action == Action.SIRI) action else null
    }
}
