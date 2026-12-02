package com.mansaketh.chitta.core.domain

import java.time.YearMonth

/**
 * Whether Home shows the "<month> in review" row (UI polish 4, D315, D316). [MonthReviews.homeMonth] says which month the row is
 * for, and only during the first days of a month; this adds the person's two ways to hide it.
 */
object HomeReviewRow {
    /** [enabled] is the Customise switch; [dismissed] is the month last swiped away, as "2026-11" (`YearMonth.toString()`), or null. */
    fun shown(month: YearMonth?, enabled: Boolean, dismissed: String?): Boolean =
        month != null && enabled && dismissed != month.toString()
}
