package com.shilapi.xcertplay.hud

import android.content.Context

/**
 * One user switch for the Humax (K5) instrument-cluster guidance output.
 * Default on, gated by [available]: without `/vendor/bin/vhal_prop_set`
 * (e.g. phone debugging) the bridge only dry-runs and writes nothing.
 * Adapted from kiaplay's OutputSettings.kiaCluster (GPL-3.0).
 */
object HumaxOutputSettings {
    private const val PREFS = "qplay_humax_outputs"
    private const val KEY_ENABLED = "humax_cluster_guidance"

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()

    /** Whether this head unit has the Humax VHAL writer, so settings can hide a switch that cannot work. */
    fun available(): Boolean = HumaxClusterBridge.available()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
