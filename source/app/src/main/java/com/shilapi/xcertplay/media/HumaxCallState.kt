package com.shilapi.xcertplay.media

import com.shilapi.xcertplay.iap2.body.Iap2BodyReader
import com.shilapi.xcertplay.iap2.wire.Iap2Frame

/**
 * iAP2 通话状态（CallStateUpdate 0x4155），供方向盘接听/挂断键三态判定。
 *
 * 移植自 kiaplay 的 CarPlayCallState / CarPlayCalls（GPL-3.0），
 * 本项目以 AGPL-3.0 发布（见仓库 LICENSE），保留此署名；
 * 已剥离其 PhoneAudioRoute 电话音频路由部分（非 M4 范围）。
 *
 * 字段：remote id (0)、display name (1)、status (2)、call UUID (4)。
 * status：0 disconnected、1 sending、2 ringing、3 connecting、4 active、5 held、6 disconnecting。
 * 多通话并存（呼叫等待）时优先显示响铃，其次已接通（active/held），最后拨出中。
 * 日志与判定只用 phase，绝不记录号码/联系人/UUID。
 */
data class HumaxCallCard(val phase: Phase, val name: String, val activeSinceMillis: Long? = null) {
    enum class Phase { RINGING, DIALING, ACTIVE }
}

class HumaxCallState(private val clock: () -> Long = System::currentTimeMillis) {
    private data class Call(val status: Int, val name: String, val activeSince: Long?)

    private val calls = LinkedHashMap<String, Call>()
    private var last: HumaxCallCard? = null

    /** Returns true when the card changed; read it with [current]. */
    fun accept(frame: Iap2Frame): Boolean {
        if (frame.messageId != CALL_STATE_UPDATE) return false
        val body = runCatching { Iap2BodyReader.of(frame) }.getOrNull() ?: return false
        val status = runCatching { body.optionalU8(STATUS) }.getOrNull() ?: return false
        val remote = runCatching { body.optionalString(REMOTE_ID) }.getOrNull()?.trim().orEmpty()
        val display = runCatching { body.optionalString(DISPLAY_NAME) }.getOrNull()?.trim().orEmpty()
        val id = runCatching { body.optionalString(CALL_UUID) }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: remote
        if (status == DISCONNECTED || status == DISCONNECTING) {
            calls.remove(id)
        } else {
            val previous = calls[id]
            val connected = status == ACTIVE || status == HELD
            calls[id] = Call(
                status = status,
                name = display.ifEmpty { remote }.ifEmpty { previous?.name.orEmpty() },
                activeSince = previous?.activeSince ?: if (connected) clock() else null,
            )
        }
        val next = card()
        if (next == last) return false
        last = next
        return true
    }

    fun current(): HumaxCallCard? = last

    fun clear() {
        calls.clear()
        last = null
    }

    private fun card(): HumaxCallCard? {
        calls.values.firstOrNull { it.status == RINGING }
            ?.let { return HumaxCallCard(HumaxCallCard.Phase.RINGING, it.name) }
        (calls.values.firstOrNull { it.status == ACTIVE }
            ?: calls.values.firstOrNull { it.status == HELD })
            ?.let { return HumaxCallCard(HumaxCallCard.Phase.ACTIVE, it.name, it.activeSince) }
        calls.values.firstOrNull { it.status == SENDING || it.status == CONNECTING }
            ?.let { return HumaxCallCard(HumaxCallCard.Phase.DIALING, it.name) }
        return null
    }

    companion object {
        const val CALL_STATE_UPDATE = 0x4155
        private const val REMOTE_ID = 0
        private const val DISPLAY_NAME = 1
        private const val STATUS = 2
        private const val CALL_UUID = 4
        private const val DISCONNECTED = 0
        private const val SENDING = 1
        private const val RINGING = 2
        private const val CONNECTING = 3
        private const val ACTIVE = 4
        private const val HELD = 5
        private const val DISCONNECTING = 6
    }
}

/** 会话级通话状态单例：Controller 在 iAP2 帧分发处喂帧，会话结束/关闭时清空。 */
object HumaxCalls {
    private val state = HumaxCallState()

    @Synchronized
    fun current(): HumaxCallCard? = state.current()

    @Synchronized
    fun onFrame(frame: Iap2Frame) {
        state.accept(frame)
    }

    @Synchronized
    fun end() {
        state.clear()
    }
}
