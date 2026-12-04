package com.talkora.ui.relay

import org.junit.Assert.assertEquals
import org.junit.Test

class VerifiedPlanTest {
    @Test
    fun `prices match the server's relay_plan_fee`() {
        // private.relay_plan_fee: 1 -> fee, 3 -> round(fee*3*0.85), 12 -> round(fee*12*0.70)
        assertEquals(100.0, VerifiedPlan.MONTH.price(100.0), 0.0)
        assertEquals(255.0, VerifiedPlan.QUARTER.price(100.0), 0.0)
        assertEquals(840.0, VerifiedPlan.YEAR.price(100.0), 0.0)
        assertEquals(1275.0, VerifiedPlan.QUARTER.price(500.0), 0.0)
        assertEquals(4200.0, VerifiedPlan.YEAR.price(500.0), 0.0)
        // Rounds half up like Postgres round(): 99 * 3 * 0.85 = 252.45 -> 252
        assertEquals(252.0, VerifiedPlan.QUARTER.price(99.0), 0.0)
    }

    @Test
    fun `plans are 1, 3 and 12 months`() {
        assertEquals(listOf(1, 3, 12), VerifiedPlan.entries.map { it.months })
    }
}
