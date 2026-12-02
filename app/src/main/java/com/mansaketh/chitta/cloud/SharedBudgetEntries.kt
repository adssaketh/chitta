package com.mansaketh.chitta.cloud

import com.mansaketh.chitta.core.database.LedgerRepository
import com.mansaketh.chitta.core.domain.SharedBudgets
import com.mansaketh.chitta.core.model.Transaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The other members' entries that count in the household owner's budgets (Phase 13b, D322). Empty unless this phone is the owner's and at
 * least one member has the Budgets toggle, so a household that never turns it on sees no change anywhere. Budget figures read the book plus
 * this list ([com.mansaketh.chitta.core.domain.HomeFigures.hero]); bills, balances, funds and goals never do.
 */
@Singleton
class SharedBudgetEntries @Inject constructor(
    private val ledger: LedgerRepository,
    private val grants: HouseholdGrants,
    private val household: HouseholdPrefs,
    private val fb: FirebaseSession,
) {
    fun observe(): Flow<List<Transaction>> =
        combine(ledger.observeEverything(), grants.state, household.state) { all, g, h ->
            val uid = fb.uid
            if (uid != null && h.inHousehold && h.isOwner && SharedBudgets.isSharedOut(g.settings, uid, g.members)) SharedBudgets.householdOnly(all) else emptyList()
        }.distinctUntilChanged()

    /** One look, for places that cannot follow a flow (the widget). */
    suspend fun current(): List<Transaction> = observe().first()
}
