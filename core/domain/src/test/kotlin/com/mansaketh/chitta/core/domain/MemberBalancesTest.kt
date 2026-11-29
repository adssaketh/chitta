package com.mansaketh.chitta.core.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MemberBalancesTest {
    @Test fun roundTripKeepsPaiseExact() {
        val rows = listOf(SharedAccountBalance("HDFC savings", 14_231_050L), SharedAccountBalance("Cash", -2_150L))
        val back = MemberBalancesWire.fromMap("u1", MemberBalancesWire.toMap("Partner", rows, 99L))!!
        assertEquals(rows, back.accounts)
        assertEquals("Partner", back.name)
        assertEquals(99L, back.updatedMs)
        assertEquals(14_228_900L, back.totalPaise)
    }

    @Test fun spendingAccountsAreSummedSeparately() {
        val rows = listOf(SharedAccountBalance("HDFC", 100_000L, true), SharedAccountBalance("SBI", 50_000L), SharedAccountBalance("Cash", 2_500L, true))
        val back = MemberBalancesWire.fromMap("u1", MemberBalancesWire.toMap("P", rows, 1L))!!
        assertEquals(102_500L, back.spendingPaise)
        assertEquals(152_500L, back.totalPaise)
    }

    @Test fun badRowsAreSkippedAndNumbersMayComeBackAsInt() {
        val data = mapOf<String, Any?>(
            "name" to "  ", "updatedMs" to 5,
            "accounts" to listOf(mapOf("name" to "A", "paise" to 100), mapOf("name" to "B"), "junk", mapOf("paise" to 1L)),
        )
        val m = MemberBalancesWire.fromMap("u2", data)!!
        assertEquals(listOf(SharedAccountBalance("A", 100L)), m.accounts)
        assertEquals("Member", m.name)
    }

    @Test fun noAccountsListMeansNoDocument() {
        assertNull(MemberBalancesWire.fromMap("u3", mapOf("name" to "X")))
        assertNull(MemberBalancesWire.fromMap("u3", null))
    }
}
