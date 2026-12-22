package com.shilapi.xcertplay.hud

// Ported from kiaplay (GPL-3.0; see repository LICENSE / CARPLAY-STACK-NOTICE.txt),
// renamed Kia* -> Humax* for the K5 (HKMC/Humax head unit) adaptation. Logic unchanged
// except where noted. QPlay itself is AGPL-3.0; upstream attribution is preserved.

/** f10_destination: F4 + waypoint index + UTF-16BE, no NUL terminator or inner length. */
object HumaxTpText {
    fun destination(index: Int, name: String): ByteArray {
        require(index in 0..7)
        val clean = name.replace("\u0000", "")
        // 256-byte maximum including the two-byte prefix; never cut a surrogate pair.
        var length = minOf(clean.length, 127)
        if (length > 0 && Character.isHighSurrogate(clean[length - 1])) length--
        val text = clean.substring(0, length).toByteArray(Charsets.UTF_16BE)
            .takeIf { it.isNotEmpty() } ?: byteArrayOf(0, 0)
        return byteArrayOf(0xF4.toByte(), index.toByte()) + text
    }
}
