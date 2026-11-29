package com.mansaketh.chitta.core.domain

/** One account of one household member: its name and balance in integer paise (never a float, master section 12). */
/** [spending]: the account is one of this person's "for spending" accounts (the Home Cash check counts these). */
data class SharedAccountBalance(val name: String, val paise: Long, val spending: Boolean = false)

/** What one member lets the others see: their account balances as of [updatedMs]. */
data class MemberBalances(val uid: String, val name: String, val accounts: List<SharedAccountBalance>, val updatedMs: Long) {
    val totalPaise: Long get() = accounts.sumOf { it.paise }
    val spendingPaise: Long get() = accounts.filter { it.spending }.sumOf { it.paise }
}

/**
 * The Firestore shape of `households/{h}/balances/{uid}` (D307). Plain maps so it can be tested without Firebase.
 * Anything malformed is skipped, so one bad document never hides the rest.
 */
object MemberBalancesWire {
    fun toMap(name: String, accounts: List<SharedAccountBalance>, updatedMs: Long): Map<String, Any> = mapOf(
        "name" to name,
        "updatedMs" to updatedMs,
        "accounts" to accounts.map { mapOf("name" to it.name, "paise" to it.paise, "spending" to it.spending) },
    )

    fun fromMap(uid: String, data: Map<String, Any?>?): MemberBalances? {
        if (data == null) return null
        val list = (data["accounts"] as? List<*>) ?: return null
        val accounts = list.mapNotNull { row ->
            val m = row as? Map<*, *> ?: return@mapNotNull null
            val n = m["name"] as? String ?: return@mapNotNull null
            val p = (m["paise"] as? Number)?.toLong() ?: return@mapNotNull null
            SharedAccountBalance(n, p, m["spending"] == true)
        }
        val name = (data["name"] as? String)?.takeIf { it.isNotBlank() } ?: "Member"
        return MemberBalances(uid, name, accounts, (data["updatedMs"] as? Number)?.toLong() ?: 0L)
    }
}
