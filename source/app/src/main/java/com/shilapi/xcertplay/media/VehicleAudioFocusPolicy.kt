package com.shilapi.xcertplay.media

import android.media.AudioManager

/**
 * 焦点 gain 与多通道优先级。HUMAX 车机上通话/Siri 必须真抢焦点（单源 HAL 靠焦点切源），
 * 媒体永久丢失焦点时静音让位；非 HUMAX 保持移动端温和策略。
 *
 * Ported from kiaplay (GPL-3.0); this project is AGPL-3.0 (see LICENSE), attribution retained.
 */
internal object VehicleAudioFocusPolicy {
    fun gain(channel: AudioChannel, humax: Boolean): Int = when (channel) {
        AudioChannel.MEDIA -> AudioManager.AUDIOFOCUS_GAIN
        AudioChannel.PHONE ->
            if (humax) AudioManager.AUDIOFOCUS_GAIN else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        AudioChannel.RINGTONE -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        AudioChannel.ASSISTANT ->
            if (humax) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        AudioChannel.NAVIGATION -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
    }

    fun priority(channel: AudioChannel, humax: Boolean): Int = if (humax) when (channel) {
        AudioChannel.PHONE -> 4
        AudioChannel.ASSISTANT -> 3
        AudioChannel.RINGTONE -> 2
        AudioChannel.MEDIA -> 1
        AudioChannel.NAVIGATION -> 0
    } else when (channel) {
        AudioChannel.MEDIA -> 3
        AudioChannel.PHONE, AudioChannel.RINGTONE -> 2
        AudioChannel.ASSISTANT -> 1
        AudioChannel.NAVIGATION -> 0
    }
}
