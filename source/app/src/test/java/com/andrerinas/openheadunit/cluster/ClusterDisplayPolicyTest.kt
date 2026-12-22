package com.andrerinas.openheadunit.cluster

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Generic secondary-display selection and viewport geometry for the cluster mirror, kept pure
 * and pinned here. No OEM-specific display names are matched: candidates are the public
 * presentation displays, a pinned name wins, otherwise the first candidate is used.
 */
class ClusterDisplayPolicyTest {

    // ------------------------------------------------------------------ selection

    @Test
    fun `pinned name wins over candidate order`() {
        assertEquals(
            "cluster-b",
            ClusterDisplayPolicy.selectDisplayName(listOf("cluster-a", "cluster-b"), "cluster-b"),
        )
    }

    @Test
    fun `first presentation display is the automatic choice`() {
        assertEquals(
            "cluster-a",
            ClusterDisplayPolicy.selectDisplayName(listOf("cluster-a", "cluster-b"), null),
        )
        assertEquals(
            "cluster-a",
            ClusterDisplayPolicy.selectDisplayName(listOf("cluster-a", "cluster-b"), ""),
        )
    }

    @Test
    fun `pinned name that is gone falls back to first candidate`() {
        assertEquals(
            "cluster-a",
            ClusterDisplayPolicy.selectDisplayName(listOf("cluster-a"), "gone"),
        )
    }

    @Test
    fun `no presentation displays means feature unavailable`() {
        assertNull(ClusterDisplayPolicy.selectDisplayName(emptyList(), null))
        assertNull(ClusterDisplayPolicy.selectDisplayName(emptyList(), "cluster-a"))
    }

    // ------------------------------------------------------------------ viewport

    @Test
    fun `auto and full bleed use the whole display`() {
        val full = ClusterDisplayPolicy.Viewport(0, 0, 1920, 720)
        assertEquals(
            full,
            ClusterDisplayPolicy.viewport("cluster-a", 1920, 720, ClusterDisplayPolicy.ViewportMode.AUTO),
        )
        assertEquals(
            full,
            ClusterDisplayPolicy.viewport("cluster-a", 1920, 720, ClusterDisplayPolicy.ViewportMode.FULL_BLEED),
        )
    }

    @Test
    fun `map band and side card scale with display size`() {
        assertEquals(
            ClusterDisplayPolicy.Viewport(0, 144, 1920, 480),
            ClusterDisplayPolicy.viewport("cluster-a", 1920, 720, ClusterDisplayPolicy.ViewportMode.MAP_BAND),
        )
        assertEquals(
            ClusterDisplayPolicy.Viewport(1320, 0, 600, 720),
            ClusterDisplayPolicy.viewport("cluster-a", 1920, 720, ClusterDisplayPolicy.ViewportMode.SIDE_CARD),
        )
        // Same fractions on a different resolution instead of falling back to full-bleed.
        assertEquals(
            ClusterDisplayPolicy.Viewport(0, 96, 1280, 320),
            ClusterDisplayPolicy.viewport("cluster-a", 1280, 480, ClusterDisplayPolicy.ViewportMode.MAP_BAND),
        )
    }

    @Test
    fun `degenerate sizes produce an empty viewport`() {
        assertEquals(
            ClusterDisplayPolicy.Viewport(0, 0, 0, 0),
            ClusterDisplayPolicy.viewport("cluster-a", 0, 720, ClusterDisplayPolicy.ViewportMode.FULL_BLEED),
        )
        assertEquals(
            ClusterDisplayPolicy.Viewport(0, 0, 0, 0),
            ClusterDisplayPolicy.viewport("cluster-a", 1920, -1, ClusterDisplayPolicy.ViewportMode.MAP_BAND),
        )
        assertFalse(ClusterDisplayPolicy.Viewport(0, 144, 1920, 480).isEmpty)
        assertTrue(ClusterDisplayPolicy.Viewport(0, 0, 0, 0).isEmpty)
    }

    @Test
    fun `unavailable reason names the displays that were seen`() {
        assertEquals("no displays of any kind", ClusterDisplayPolicy.unavailableReason(emptyList()))
        val reason = ClusterDisplayPolicy.unavailableReason(listOf("内置屏幕"))
        assertTrue(reason.contains("内置屏幕"))
    }
}
