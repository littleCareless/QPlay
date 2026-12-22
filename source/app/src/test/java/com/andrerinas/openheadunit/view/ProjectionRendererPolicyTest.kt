package com.andrerinas.openheadunit.view

import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectionRendererPolicyTest {
    @Test fun `first install uses compatible texture default`() {
        assertEquals(1, ProjectionRendererPolicy.resolve(null))
    }
    @Test fun `upgrades preserve every explicitly selected renderer`() {
        for (mode in 0..2) assertEquals(mode, ProjectionRendererPolicy.resolve(mode))
    }
    @Test fun `invalid imported preferences fall back instead of crashing`() {
        assertEquals(1, ProjectionRendererPolicy.resolve(99))
        assertEquals(1, ProjectionRendererPolicy.resolve(-1))
    }
}
