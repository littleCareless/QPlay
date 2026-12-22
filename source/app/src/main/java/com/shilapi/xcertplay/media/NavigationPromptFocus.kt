package com.shilapi.xcertplay.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.shilapi.xcertplay.compat.AudioFocusRequestCompat

/** The attributes the navigation renderer plays with, for a focus request made before its track exists. */
internal fun navigationRouteAttributes(): AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .build()

/**
 * 导航提示焦点：导航默认不申请焦点、叠加播放。但"只播焦点持有者声音"的车机上
 * 提示音会被挡，故 HUMAX 时开启：iPhone 每条提示前发 duckAudio、后发 unduckAudio，
 * duck 时以导航 attributes（usage 12/SPEECH）申请 GAIN_TRANSIENT_MAY_DUCK，
 * unduck 后延迟 1000ms 释放（覆盖缓冲播放延迟并合并连发提示），无 unduck 时 30s 超时释放。
 * 申请失败则 abandon 掉不留悬空请求。总焦点开关关时不申请。
 *
 * Ported from kiaplay (GPL-3.0); this project is AGPL-3.0 (see LICENSE), attribution retained.
 */
internal class NavigationPromptFocus(
    context: Context?,
    private val promptFocusEnabled: Boolean,
    private val audioFocusEnabled: Boolean,
    private val attributes: () -> AudioAttributes,
    private val report: (String) -> Unit = {},
    private val releaseDelayMillis: Long = RELEASE_DELAY_MILLIS,
    private val timeoutMillis: Long = TIMEOUT_MILLIS,
) {
    private val manager = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        runCatching { report("Audio: navigation prompt focus change=$change") }
    }
    private var request: AudioFocusRequestCompat? = null
    private var pendingRelease: Runnable? = null
    private var skipReported = false
    private var closed = false

    @Synchronized
    fun onDuck() {
        if (closed || !promptFocusEnabled) return
        if (!audioFocusEnabled) {
            if (!skipReported) {
                skipReported = true
                runCatching { report("Audio: navigation prompt focus skipped audioFocus=off") }
            }
            return
        }
        val manager = manager ?: return
        if (request == null && !requestFocus(manager)) return
        // Each duck restarts the timeout, and a duck right after an unduck keeps the same request.
        scheduleRelease("timeout", timeoutMillis)
    }

    /** The prompt's last audio is still in the buffers when the iPhone sends unduckAudio. */
    @Synchronized
    fun onUnduck() {
        if (closed || request == null) return
        scheduleRelease("unduck", releaseDelayMillis)
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        release("closed")
    }

    private fun requestFocus(manager: AudioManager): Boolean {
        val routeAttributes = attributes()
        val next = AudioFocusRequestCompat(
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, routeAttributes, listener, handler,
        )
        val result = runCatching { next.request(manager) }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        val granted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) request = next else runCatching { next.abandon(manager) }
        val line = "Audio: navigation prompt focus requested " +
            "gain=${AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK} " +
            "usage=${routeAttributes.usage} contentType=${routeAttributes.contentType} granted=$result"
        Log.i(TAG, line)
        runCatching { report(line) }
        return granted
    }

    private fun scheduleRelease(reason: String, delayMillis: Long) {
        cancelRelease()
        val task = object : Runnable {
            override fun run() {
                synchronized(this@NavigationPromptFocus) {
                    if (pendingRelease === this) release(reason)
                }
            }
        }
        pendingRelease = task
        handler.postDelayed(task, delayMillis)
    }

    private fun cancelRelease() {
        pendingRelease?.let(handler::removeCallbacks)
        pendingRelease = null
    }

    private fun release(reason: String) {
        cancelRelease()
        val held = request ?: return
        request = null
        val result = manager?.let { runCatching { held.abandon(it) }.getOrNull() }
        val line = "Audio: navigation prompt focus released reason=$reason result=$result"
        Log.i(TAG, line)
        runCatching { report(line) }
    }

    internal companion object {
        const val TAG = "DiPlay-AudioFocus"

        /** Covers the playout delay after unduckAudio and joins back-to-back prompts. */
        const val RELEASE_DELAY_MILLIS = 1_000L

        /** Longest hold without unduckAudio; reported prompts lasted up to about 15 s. */
        const val TIMEOUT_MILLIS = 30_000L
    }
}
