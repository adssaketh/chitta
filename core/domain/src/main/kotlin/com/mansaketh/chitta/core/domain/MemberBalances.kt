package com.mansaketh.chitta.core.domain

/**
 * One account of one household member: its name and balance in integer paise (never a float, master section 12).
 * [spending]: the account is one of this person's "for spending" accounts (the Home Cash check counts these).
 */
data class SharedAccountBalance(val name: String, val paise: Long, val spending: Boolean = false)

/** What one member lets the others see: their account balances as of [updatedMs]. */
data class MemberBalances(val uid: String, val name: String, val accounts: List<SharedAccountBalance>, val updatedMs: Long) {
    val totalPaise: Long get() = accounts.sumOf { it.paise }
    val spendingPaise: Long get() = accounts.filter { it.spending }.sumOf { it.paise }
}

/**
 * The Firestore shape of members' balances (D307): one document per account at `households/{h}/balances/{uid}-{accountId}`, which is
 * what the published rules already allow (`match /balances/{a}`: create and change need `ownerId` to be you; others read only while the
 * owner's switch is on). Plain maps so it can be tested without Firebase. Malformed documents are skipped, so one bad one never hides the rest.
 */
object MemberBalancesWire {
    fun docId(uid: String, accountId: String) = "$uid-$accountId"

    fun toMap(uid: String, ownerName: String, row: SharedAccountBalance, sort: Int, updatedMs: Long): Map<String, Any> = mapOf(
        "ownerId" to uid, "ownerName" to ownerName, "name" to row.name, "paise" to row.paise,
        "spending" to row.spending, "sort" to sort, "updatedMs" to updatedMs,
    )

    /** All the documents read from the collection, grouped by person (own documents are left out by the caller or by [exceptUid]). */
    fun group(docs: List<Map<String, Any?>>, exceptUid: String? = null): List<MemberBalances> {
        class Row(val uid: String, val who: String, val sort: Int, val bal: SharedAccountBalance, val ms: Long)
        val rows = docs.mapNotNull { d ->
            val owner = d["ownerId"] as? String ?: return@mapNotNull null
            if (owner == exceptUid) return@mapNotNull null
            val name = d["name"] as? String ?: return@mapNotNull null
            val paise = (d["paise"] as? Number)?.toLong() ?: return@mapNotNull null
            val who = (d["ownerName"] as? String)?.takeIf { it.isNotBlank() } ?: "Member"
            Row(owner, who, (d["sort"] as? Number)?.toInt() ?: 0, SharedAccountBalance(name, paise, d["spending"] == true), (d["updatedMs"] as? Number)?.toLong() ?: 0L)
        }
        return rows.groupBy { it.uid }.map { (uid, list) ->
            MemberBalances(uid, list.first().who, list.sortedBy { it.sort }.map { it.bal }, list.maxOf { it.ms })
        }.sortedBy { it.name.lowercase() }
    }
}
