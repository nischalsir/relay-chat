package com.talkora.ui.relay

import com.talkora.core.contracts.RelayInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class VerifiedPlanSheetTest {
    private fun info(verified: Boolean, planMonths: Int? = null, trialUsed: Boolean = false) = RelayInfo(
        conversation = null,
        verified = verified,
        admin = false,
        verificationOpen = true,
        request = null,
        pinned = null,
        announcementPushes = true,
        updatePushes = true,
        verifiedUntil = if (verified) Instant.now().plusSeconds(86_400L * 10) else null,
        planMonths = planMonths,
        trialUsed = trialUsed,
        fee = 100.0,
    )

    @Test
    fun `free trial, expired and granted badges subscribe, paid plans upgrade`() {
        assertEquals(VerifiedStanding.TRIAL, verifiedStanding(info(verified = true, trialUsed = true)))
        assertEquals(VerifiedStanding.PAID, verifiedStanding(info(verified = true, planMonths = 3, trialUsed = true)))
        assertEquals(VerifiedStanding.NONE, verifiedStanding(info(verified = false, planMonths = 3, trialUsed = true)))
        assertEquals(VerifiedStanding.NONE, verifiedStanding(info(verified = true)))
        assertEquals(VerifiedStanding.NONE, verifiedStanding(null))

        assertEquals("Subscribe", planButtonLabel(info(verified = true, trialUsed = true)))
        assertEquals("Subscribe", planButtonLabel(info(verified = false)))
        assertEquals("Upgrade", planButtonLabel(info(verified = true, planMonths = 1)))
        assertEquals("Upgrade", planButtonLabel(info(verified = true, planMonths = 3)))
        // Nothing is longer than a year: the button adds time instead of offering a fake upgrade.
        assertEquals("Extend", planButtonLabel(info(verified = true, planMonths = 12)))
    }

    @Test
    fun `subscribers see every plan to subscribe to, with the year picked`() {
        val options = planOptions(info(verified = true, trialUsed = true))
        assertEquals(VerifiedPlan.entries.toList(), options.map { it.plan })
        assertEquals(setOf(PlanAction.SUBSCRIBE), options.map { it.action }.toSet())
        assertEquals(VerifiedPlan.YEAR, defaultPlan(options))
    }

    @Test
    fun `a paid plan is never offered as an upgrade to itself`() {
        val options = planOptions(info(verified = true, planMonths = 3))
        assertEquals(
            listOf(PlanAction.ADD_TIME, PlanAction.CURRENT, PlanAction.UPGRADE),
            options.map { it.action },
        )
        assertEquals(VerifiedPlan.YEAR, defaultPlan(options))

        val yearly = planOptions(info(verified = true, planMonths = 12))
        assertEquals(listOf(PlanAction.ADD_TIME, PlanAction.ADD_TIME, PlanAction.CURRENT), yearly.map { it.action })
        assertEquals(VerifiedPlan.MONTH, defaultPlan(yearly))
    }

    @Test
    fun `the button says what the chosen plan does`() {
        assertEquals("Subscribe · 1 year", ctaLabel(PlanOption(VerifiedPlan.YEAR, PlanAction.SUBSCRIBE)))
        assertEquals("Upgrade to 1 year", ctaLabel(PlanOption(VerifiedPlan.YEAR, PlanAction.UPGRADE)))
        assertEquals("Add 1 month", ctaLabel(PlanOption(VerifiedPlan.MONTH, PlanAction.ADD_TIME)))
        assertEquals("Current plan", ctaLabel(PlanOption(VerifiedPlan.QUARTER, PlanAction.CURRENT)))
        assertNull(defaultPlan(emptyList()))
    }
}
