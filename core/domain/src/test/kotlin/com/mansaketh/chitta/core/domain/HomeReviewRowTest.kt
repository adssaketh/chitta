package com.mansaketh.chitta.core.domain

import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeReviewRowTest {
    private val nov = YearMonth.of(2026, 11)

    @Test fun shownByDefaultWhenThereIsAMonth() = assertTrue(HomeReviewRow.shown(nov, enabled = true, dismissed = null))

    @Test fun neverShownWithoutAMonth() = assertFalse(HomeReviewRow.shown(null, enabled = true, dismissed = null))

    @Test fun hiddenWhenTheSwitchIsOff() = assertFalse(HomeReviewRow.shown(nov, enabled = false, dismissed = null))

    @Test fun hiddenForTheMonthThatWasSwipedAway() = assertFalse(HomeReviewRow.shown(nov, enabled = true, dismissed = "2026-11"))

    @Test fun comesBackForTheNextMonth() = assertTrue(HomeReviewRow.shown(YearMonth.of(2026, 12), enabled = true, dismissed = "2026-11"))

    @Test fun undoClearsTheDismissal() = assertTrue(HomeReviewRow.shown(nov, enabled = true, dismissed = null))
}
