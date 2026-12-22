package org.iloni.fetch.core.design

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import org.junit.Assert.assertEquals
import org.junit.Test

class FetchHapticsTest {
    private val played = mutableListOf<HapticFeedbackType>()
    private val haptics =
        FetchHaptics(
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    played += hapticFeedbackType
                }
            },
        )

    @Test
    fun eachIntentPlaysItsPattern() {
        haptics.pillSnap()
        haptics.holdArm()
        haptics.tabSwitch()
        haptics.itemMove()
        haptics.sheetOpen()
        haptics.confirm()
        haptics.reject()
        assertEquals(
            listOf(
                HapticFeedbackType.GestureThresholdActivate,
                HapticFeedbackType.LongPress,
                HapticFeedbackType.SegmentTick,
                HapticFeedbackType.SegmentFrequentTick,
                HapticFeedbackType.ContextClick,
                HapticFeedbackType.Confirm,
                HapticFeedbackType.Reject,
            ),
            played,
        )
    }

    @Test
    fun everyIntentFeelsDistinct() {
        val types = FetchHapticIntent.entries.map { it.type }
        assertEquals(types.size, types.toSet().size)
    }

    @Test
    fun performPlaysTheIntentsType() {
        for (intent in FetchHapticIntent.entries) haptics.perform(intent)
        assertEquals(FetchHapticIntent.entries.map { it.type }, played)
    }
}
