package com.andrerinas.openheadunit.hud

import android.util.Log

/**
 * HUMAX (Kia/Hyundai GEN5W, T3113C/DL3N) cluster TBT output skeleton.
 *
 * Protocol facts from littleCareless/hm-protocol-docs (CC BY-SA 4.0) and
 * littleCareless/aufn-carplay CLUSTER_PUSH_REPORT:
 *  - Cluster only consumes VHAL vendor properties VENDOR_CANTX_CLU_TBT_*;
 *    Baidu NavigationCluster is the sole stock writer (channel A).
 *  - CarPlay has a reserved TP slot ID_TX_CLU_CARPLAY=1266 (channel B)
 *    but no sender in the stock firmware.
 *
 * SAFETY: disabled by default. Stage 1 only logs mapped frames; no VHAL
 * write happens until [enabled] is flipped after on-car permission probe
 * (can a third-party APK write these properties / exec vhal_prop_set?).
 * AGPL-3.0, self-use adaptation (k5-adaptation branch).
 */
internal class HumaxClusterOutput(
    private val enabled: Boolean = false,
) {
    private var showing = false

    fun update(frame: HumaxGuidance?) {
        if (frame == null && !showing) return
        val props = frame?.let { HumaxTbtMapper.toProperties(it) }
        if (!enabled) {
            Log.i(TAG, "probe-only frame=$frame props=$props")
            showing = frame != null
            return
        }
        // Stage 2 (after on-car probe): write via VHAL property service or
        // /vendor/bin/vhal_prop_set on a single worker thread (exec takes
        // 400-800ms; never on USB/UI thread -- see aufn ANR postmortem).
        TODO("VHAL write path pending on-car permission probe")
    }

    companion object {
        private const val TAG = "HumaxCluster"
    }
}

/** iAP2 RouteGuidance snapshot, protocol-neutral. */
internal data class HumaxGuidance(
    /** iAP2 maneuver type (0x5201), see hm iap2_maneuver_types.csv. */
    val maneuverType: Int,
    val distanceMeters: Int,
    val road: String,
    val remainingMeters: Int = -1,
    val remainingSeconds: Int = -1,
)

internal object HumaxTbtMapper {
    // VHAL property IDs (hm CLUSTER_MAPPING_3SOURCES, CONFIRMED)
    const val PROP_DISP_TYPE = 557869057      // 0x21406801 arrow/MCAN code
    const val PROP_SIDE_STREET = 557869058    // 0x21406802 road name
    const val PROP_DIRECTION = 557869059      // 0x21406803 domain unconfirmed
    const val PROP_DIST_INT = 557869060       // 0x21406804 distance integer part
    const val PROP_COMBINED_STREET = 557869061
    const val PROP_SCALE = 557869062          // 0=m 1=km 2=mi 3=ft 4=yd 15=invalid
    const val PROP_DIST_FRAC = 557869063      // 0x21406807 distance fraction
    const val PROP_BAR_GRAPH = 557869088      // 0x21406820

    /**
     * iAP2 maneuver -> MCAN turn code.
     * Source: hm docs/90_tables/iap2_to_mcan_suggested.csv (confidence:
     * 待确认 / suggested). Values MUST be verified on-car against Baidu
     * navigation output before enabling writes.
     */
    private val maneuverToMcan = mapOf(
        0 to 65, 1 to 70, 2 to 67, 3 to 65, 4 to 72, 5 to 65,
        6 to 96, 7 to 96, 8 to 68, 9 to 69, 10 to 112, 11 to 0,
        12 to 112, 13 to 32, 14 to 33, 15 to 176, 16 to 176,
        17 to 176, 18 to 72, 19 to 96, 22 to 69, 23 to 68,
        24 to 70, 25 to 67, 26 to 72, 27 to 112, 28 to 96,
    )

    fun mcanCode(maneuverType: Int): Int? = maneuverToMcan[maneuverType]

    /** Returns propertyId -> value (Int or String), nulls omitted. */
    fun toProperties(g: HumaxGuidance): Map<Int, Any> {
        val out = mutableMapOf<Int, Any>()
        mcanCode(g.maneuverType)?.let { out[PROP_DISP_TYPE] = it }
        if (g.road.isNotEmpty()) out[PROP_SIDE_STREET] = g.road
        if (g.distanceMeters >= 0) {
            // Encoding (int/frac split, scale choice) to confirm against
            // Baidu NavigationCluster behavior on-car; placeholder: meters.
            out[PROP_DIST_INT] = g.distanceMeters
            out[PROP_DIST_FRAC] = 0
            out[PROP_SCALE] = 0
        }
        return out
    }
}
