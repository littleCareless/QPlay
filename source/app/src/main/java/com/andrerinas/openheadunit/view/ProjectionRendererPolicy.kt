package com.andrerinas.openheadunit.view

/** Preserve explicit choices; first install defaults to texture output (mode 1). */
object ProjectionRendererPolicy {
    fun resolve(storedMode: Int?): Int {
        if (storedMode in 0..2) return storedMode!!
        return 1
    }
}
