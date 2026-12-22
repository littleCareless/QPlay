package com.andrerinas.openheadunit.cluster

/**
 * Secondary-display selection and viewport geometry for the cluster mirror.
 *
 * Everything here is pure (no Android types) so it can be unit-tested on the JVM; the Android side
 * ([ClusterDisplayLocator], [ClusterPresentation], [ClusterProjectionController]) only feeds it
 * display names and sizes.
 *
 * Selection is deliberately generic: candidates are the public presentation displays the window
 * manager already allows this app to draw on. A user-pinned name wins; otherwise the first
 * presentation display is used. No OEM-specific display names are matched.
 */
object ClusterDisplayPolicy {

    /** Where inside the secondary display the mirror may draw. */
    enum class ViewportMode {
        /** Whole display. */
        AUTO,

        /** Middle band: top 20% and bottom ~13% kept clear for stock read-outs. */
        MAP_BAND,

        /** Right-hand ~31% card. */
        SIDE_CARD,

        /** The whole display, explicitly. */
        FULL_BLEED,
    }

    /** A rectangle in display pixels. Deliberately not `android.graphics.Rect` so this file stays pure. */
    data class Viewport(val left: Int, val top: Int, val width: Int, val height: Int) {
        val right: Int get() = left + width
        val bottom: Int get() = top + height
        val isEmpty: Boolean get() = width <= 0 || height <= 0
    }

    /**
     * Picks the presentation display to mirror onto: the pinned [preferredName] when present,
     * otherwise the first candidate. Returns null when the unit exposes no presentation display,
     * which the caller must treat as "feature unavailable" rather than as an error.
     */
    fun selectDisplayName(names: List<String>, preferredName: String?): String? {
        if (!preferredName.isNullOrEmpty() && preferredName in names) return preferredName
        return names.firstOrNull()
    }

    /**
     * Geometry of the area the mirror may occupy, as fractions of the actual display size so it
     * works on any secondary display. [ViewportMode.AUTO] and [ViewportMode.FULL_BLEED] use the
     * whole display; the band/card modes keep part of the stock instrument panels visible, since
     * covering them would hide the speed and gear read-outs.
     */
    fun viewport(displayName: String?, width: Int, height: Int, mode: ViewportMode): Viewport {
        if (width <= 0 || height <= 0) return Viewport(0, 0, 0, 0)
        return when (mode) {
            ViewportMode.AUTO, ViewportMode.FULL_BLEED -> Viewport(0, 0, width, height)
            ViewportMode.SIDE_CARD -> {
                val cardWidth = width * 600 / 1920
                Viewport(width - cardWidth, 0, cardWidth, height)
            }
            ViewportMode.MAP_BAND -> {
                val top = height * 144 / 720
                Viewport(0, top, width, height * 480 / 720)
            }
        }
    }

    /** Human-readable reason a unit has no cluster mirror, for the settings screen. */
    fun unavailableReason(displayNames: List<String>): String =
        if (displayNames.isEmpty()) {
            "no displays of any kind" // cannot happen on a running device, kept for completeness
        } else {
            "no cluster display among [${displayNames.joinToString(", ")}]"
        }
}
