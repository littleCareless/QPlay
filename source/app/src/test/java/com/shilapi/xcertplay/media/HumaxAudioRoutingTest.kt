package com.shilapi.xcertplay.media

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** M4 音频 usage 路由映射 + 焦点策略（HUMAX 总线）。 */
class HumaxAudioRoutingTest {
    private fun channel(type: String, payload: Int = 100, automotive: Boolean = true) =
        AudioChannelMapper.map(
            type, payload,
            if (automotive) AudioChannelMappingMode.AUTOMOTIVE_BUS
            else AudioChannelMappingMode.MOBILE_COMPATIBLE,
        ).channel

    @Test
    fun automotiveBusMapping() {
        assertEquals(AudioChannel.MEDIA, channel("media"))
        assertEquals(AudioChannel.MEDIA, channel("compatibility"))
        assertEquals(AudioChannel.NAVIGATION, channel("default"))
        assertEquals(AudioChannel.NAVIGATION, channel("alert"))
        assertEquals(AudioChannel.PHONE, channel("telephony"))
        assertEquals(AudioChannel.RINGTONE, channel("ringtone"))
        assertEquals(AudioChannel.ASSISTANT, channel("speechRecognition"))
        assertEquals(AudioChannel.MEDIA, channel("unknown", payload = 102))
        assertEquals(AudioChannel.NAVIGATION, channel("unknown", payload = 100))
    }

    @Test
    fun mobileMappingKeepsRingtone() {
        assertEquals(AudioChannel.RINGTONE, channel("ringtone", automotive = false))
        assertEquals(AudioChannel.NAVIGATION, channel("compatibility", automotive = false))
        assertEquals(AudioChannel.MEDIA, channel("media", automotive = false))
    }

    @Test
    fun humaxFocusGainAndPriority() {
        assertEquals(
            AudioManager.AUDIOFOCUS_GAIN,
            VehicleAudioFocusPolicy.gain(AudioChannel.PHONE, humax = true),
        )
        assertEquals(
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
            VehicleAudioFocusPolicy.gain(AudioChannel.ASSISTANT, humax = true),
        )
        assertEquals(
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
            VehicleAudioFocusPolicy.gain(AudioChannel.RINGTONE, humax = true),
        )
        assertTrue(
            VehicleAudioFocusPolicy.priority(AudioChannel.PHONE, true) >
                VehicleAudioFocusPolicy.priority(AudioChannel.ASSISTANT, true),
        )
        assertTrue(
            VehicleAudioFocusPolicy.priority(AudioChannel.ASSISTANT, true) >
                VehicleAudioFocusPolicy.priority(AudioChannel.RINGTONE, true),
        )
        assertTrue(
            VehicleAudioFocusPolicy.priority(AudioChannel.RINGTONE, true) >
                VehicleAudioFocusPolicy.priority(AudioChannel.MEDIA, true),
        )
    }
}
