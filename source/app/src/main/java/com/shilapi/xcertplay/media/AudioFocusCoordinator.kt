package com.shilapi.xcertplay.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.shilapi.xcertplay.compat.AudioFocusRequestCompat

/**
 * 一个 sink 只持有一个焦点请求，覆盖所有非导航 track；导航不进协调器
 * （叠加播放不 duck 媒体，提示焦点见 [NavigationPromptFocus]）。
 *
 * 不申请焦点，原车收音机/UVO 不会让位，CarPlay 声音可能被单源 HAL 挡住或与原车叠音。
 * 焦点变化只调媒体 track 的相对增益（setStereoVolume），不动系统音量：
 * CAN_DUCK → 0.2；TRANSIENT → 静音（autoYield 开时）；GAIN → 1.0；
 * 永久 LOSS → HUMAX 时媒体静音但不停止 CarPlay 音频流（有些车机切回后不发 GAIN，
 * 停了就再也回不来），并经 [onFocusChanged] 通知方控门控让位。
 *
 * Ported from kiaplay's AndroidMediaSink.AudioFocusCoordinator (GPL-3.0);
 * this project is AGPL-3.0 (see LICENSE), attribution retained.
 */
internal class AudioFocusCoordinator(
    context: Context?,
    private val enabled: Boolean,
    private val humax: Boolean,
    private val muteMediaOnTransientLoss: Boolean = true,
    private val report: (String) -> Unit = {},
    private val onFocusChanged: (Int) -> Unit = {},
) {
    private data class Entry(
        val channel: AudioChannel,
        val attributes: AudioAttributes,
        var appliedVolume: Float = FULL_VOLUME,
    )

    private val manager = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val active = LinkedHashMap<AudioTrack, Entry>()
    private var request: AudioFocusRequestCompat? = null
    private var requestedChannel: AudioChannel? = null
    private var mediaVolume = FULL_VOLUME
    private var closed = false
    private var focusGeneration = 0L
    private var currentListener = listenerFor(focusGeneration)

    internal val listener: AudioManager.OnAudioFocusChangeListener get() = currentListener

    private fun listenerFor(generation: Long) = AudioManager.OnAudioFocusChangeListener { change ->
        synchronized(this) {
            // Android may have queued callbacks before a request was abandoned or replaced.
            if (generation != focusGeneration || request == null || active.isEmpty()) {
                runCatching {
                    report(
                        "Audio: focus change=$change dropped" +
                            " stale=${generation != focusGeneration} noRequest=${request == null}" +
                            " activeTracks=${active.size}",
                    )
                }
                return@synchronized
            }
            runCatching { report("Audio: focus change=$change activeTracks=${active.size}") }
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> setMediaVolume(DUCKED_VOLUME)
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    if (muteMediaOnTransientLoss) {
                        Log.i(TAG, "Audio: muting media during transient focus loss")
                        setMediaVolume(0f)
                    }
                }
                AudioManager.AUDIOFOCUS_GAIN -> setMediaVolume(FULL_VOLUME)
                AudioManager.AUDIOFOCUS_LOSS -> if (humax) setMediaVolume(0f)
                // Keep CarPlay audio running on permanent loss. Some head units
                // do not send a later gain callback after taking focus back.
            }
            // 方控门控联动：永久 LOSS 让出媒体键，GAIN 恢复（见 HumaxWheelKeys.focusChanged）。
            if (change == AudioManager.AUDIOFOCUS_LOSS ||
                change == AudioManager.AUDIOFOCUS_GAIN
            ) {
                runCatching { onFocusChanged(change) }
            }
        }
    }

    @Synchronized
    fun acquire(track: AudioTrack, channel: AudioChannel, attributes: AudioAttributes) {
        if (closed || !enabled || manager == null || channel == AudioChannel.NAVIGATION) return
        active[track] = Entry(channel, attributes)
        refreshRequest()
        applyMediaVolume(track, active.getValue(track))
    }

    @Synchronized
    fun release(track: AudioTrack) {
        if (active.remove(track) != null) refreshRequest()
    }

    fun onExternalFocusChange(change: Int) {
        val current = synchronized(this) { currentListener }
        current.onAudioFocusChange(change)
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        active.clear()
        refreshRequest()
    }

    private fun refreshRequest() {
        val primary = active.values.maxByOrNull {
            VehicleAudioFocusPolicy.priority(it.channel, humax)
        }
        if (primary == null) {
            focusGeneration += 1
            val abandoned = request
            request = null
            requestedChannel = null
            mediaVolume = FULL_VOLUME
            manager?.let { abandoned?.abandon(it) }
            return
        }
        if (request != null && requestedChannel == primary.channel) return
        focusGeneration += 1
        manager?.let { request?.abandon(it) }
        val gain = VehicleAudioFocusPolicy.gain(primary.channel, humax)
        currentListener = listenerFor(focusGeneration)
        val next = AudioFocusRequestCompat(
            gain, primary.attributes, currentListener, Handler(Looper.getMainLooper()),
        )
        request = next
        requestedChannel = primary.channel
        val result = manager?.let(next::request)
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) setMediaVolume(FULL_VOLUME)
        val line = "Audio: focus requested channel=${primary.channel} gain=$gain " +
            "granted=$result activeTracks=${active.size}"
        Log.i(TAG, line)
        runCatching { report(line) }
    }

    private fun setMediaVolume(volume: Float) {
        mediaVolume = volume
        active.forEach { (track, entry) -> applyMediaVolume(track, entry) }
    }

    private fun applyMediaVolume(track: AudioTrack, entry: Entry) {
        // Telephony and assistant speech remain audible, and navigation never enters this map.
        // This changes only the renderer's relative gain, never Android's user stream volume.
        if (entry.channel != AudioChannel.MEDIA || entry.appliedVolume == mediaVolume) return
        val applied = runCatching {
            track.setStereoVolume(mediaVolume, mediaVolume) == AudioTrack.SUCCESS
        }.getOrDefault(false)
        if (applied) entry.appliedVolume = mediaVolume
    }

    private companion object {
        const val TAG = "DiPlay-AudioFocus"
        const val FULL_VOLUME = 1f
        const val DUCKED_VOLUME = 0.2f
    }
}
