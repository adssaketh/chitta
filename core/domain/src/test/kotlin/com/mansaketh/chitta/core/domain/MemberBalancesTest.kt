package com.mansaketh.chitta.core.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MemberBalancesTest {
    private fun doc(uid: String, who: String, name: String, paise: Any, spending: Boolean, sort: Int) =
        MemberBalancesWire.toMap(uid, who, SharedAccountBalance(name, (paise as Number).toLong(), spending), sort, 99L)

    @Test fun documentIdIsPersonAndAccount() = assertEquals("u1-acc7", MemberBalancesWire.docId("u1", "acc7"))

    @Test fun groupsByPersonInAccountOrderAndKeepsPaiseExact() {
        val docs = listOf(
            doc("u2", "Partner", "SBI savings", 6_480_000L, false, 2),
            doc("u2", "Partner", "HDFC savings", 14_231_050L, true, 1),
            doc("u3", "Amma", "Cash", -2_150L, true, 1),
        )
        val g = MemberBalancesWire.group(docs)
        assertEquals(listOf("Amma", "Partner"), g.map { it.name })
        val p = g.first { it.uid == "u2" }
        assertEquals(listOf("HDFC savings", "SBI savings"), p.accounts.map { it.name })
        assertEquals(20_711_050L, p.totalPaise)
        assertEquals(14_231_050L, p.spendingPaise)
    }

    @Test fun ownDocumentsAreLeftOut() {
        val docs = listOf(doc("me", "Me", "A", 100L, true, 1), doc("u2", "P", "B", 200L, false, 1))
        assertEquals(listOf("u2"), MemberBalancesWire.group(docs, exceptUid = "me").map { it.uid })
    }

    @Test fun badDocumentsAreSkippedAndIntsAreAccepted() {
        val docs = listOf<Map<String, Any?>>(
            mapOf("ownerId" to "u2", "name" to "A", "paise" to 100, "ownerName" to " "),
            mapOf("ownerId" to "u2", "name" to "B"),
            mapOf("name" to "C", "paise" to 5L),
            mapOf("ownerId" to "u2", "paise" to 5L),
        )
        val g = MemberBalancesWire.group(docs)
        assertEquals(1, g.size)
        assertEquals("Member", g[0].name)
        assertEquals(listOf(100L), g[0].accounts.map { it.paise })
        assertTrue(MemberBalancesWire.group(emptyList()).isEmpty())
    }
}
