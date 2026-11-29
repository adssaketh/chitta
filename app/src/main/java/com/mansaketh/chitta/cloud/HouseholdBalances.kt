package com.mansaketh.chitta.cloud

import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.mansaketh.chitta.core.database.AccountRepository
import com.mansaketh.chitta.core.database.LedgerRepository
import com.mansaketh.chitta.core.domain.Balances
import com.mansaketh.chitta.core.domain.MemberBalances
import com.mansaketh.chitta.core.domain.MemberBalancesWire
import com.mansaketh.chitta.core.domain.SharedAccountBalance
import com.mansaketh.chitta.di.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Members' balances (D307). While the owner has "Show account balances to members" on, each phone uploads its own rupee account
 * balances to `households/{h}/balances/{uid}` and reads the others'. Switched off (or left), the phone removes its own documents.
 * One document per account, which the published rules already allow (`/balances/{a}`): no rule change is needed.
 * Other members' balances are only shown, never added to this person's Net worth or any figure.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@Singleton
class HouseholdBalances @Inject constructor(
    private val fb: FirebaseSession,
    private val household: HouseholdPrefs,
    private val accounts: AccountRepository,
    private val ledger: LedgerRepository,
    private val prefs: com.mansaketh.chitta.data.UiPrefs,
    private val clock: Clock,
) {
    /** [on]: the owner has the switch on and this phone is in a household, so the section is shown. */
    data class State(val members: List<MemberBalances> = emptyList(), val problem: String? = null, val on: Boolean = false)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private data class Key(val hid: String, val show: Boolean)

    private companion object {
        const val QUIET_MS = 2_000L
        const val STEP_TIMEOUT_MS = 25_000L
        const val REFUSED = "The server refused. Ask the owner to check that balances are shown to members."
    }

    /** Called once from the Application. */
    fun start(scope: CoroutineScope) {
        scope.launch {
            household.state.map { Key(if (it.inHousehold) it.id else "", it.showBalances) }.distinctUntilChanged().collectLatest { k ->
                _state.value = State(on = k.show && k.hid.isNotEmpty())
                val uid = fb.uid
                if (k.hid.isEmpty() || uid == null) return@collectLatest
                if (k.show) run(k.hid, uid) else withdraw(k.hid, uid)
            }
        }
    }

    private fun col(hid: String) = fb.db.collection("households/$hid/balances")

    /** Switched off or left: remove my own documents (the rule lets me delete only mine). Best effort. */
    private suspend fun withdraw(hid: String, uid: String) {
        try {
            withTimeout(STEP_TIMEOUT_MS) {
                val mine = col(hid).whereEqualTo("ownerId", uid).get().await()
                if (!mine.isEmpty) fb.db.batch().also { b -> mine.documents.forEach { b.delete(it.reference) } }.commit().await()
            }
        } catch (_: Exception) { }
    }

    private suspend fun run(hid: String, uid: String) = coroutineScope {
        launch {
            combine(accounts.observeAll(), ledger.observeAll(), prefs.cashAccounts) { accs, entries, spend ->
                val bal = Balances.balances(entries)
                accs.filter { !it.archived && (it.currency ?: "INR").equals("INR", ignoreCase = true) }.sortedBy { it.sortOrder }
                    .map { it.id to SharedAccountBalance(it.name, (bal[it.id]?.value ?: 0L), it.id in spend) }
            }.distinctUntilChanged().debounce(QUIET_MS).collect { rows ->
                val name = household.state.value.nickname.ifBlank { fb.displayName ?: "Member" }
                try {
                    withTimeout(STEP_TIMEOUT_MS) {
                        val now = clock.nowMs()
                        val wanted = rows.map { MemberBalancesWire.docId(uid, it.first) }.toSet()
                        val batch = fb.db.batch()
                        rows.forEachIndexed { i, (accountId, row) ->
                            batch.set(col(hid).document(MemberBalancesWire.docId(uid, accountId)), MemberBalancesWire.toMap(uid, name, row, i, now))
                        }
                        // An account I archived or removed no longer shows to the others.
                        col(hid).whereEqualTo("ownerId", uid).get().await().documents.filter { it.id !in wanted }.forEach { batch.delete(it.reference) }
                        batch.commit().await()
                    }
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == Code.PERMISSION_DENIED) _state.value = _state.value.copy(problem = REFUSED)
                } catch (_: Exception) { /* offline: Firestore keeps the write and sends it later */ }
            }
        }
        launch {
            callbackFlow<List<MemberBalances>?> {
                val reg = col(hid).addSnapshotListener { snap, err ->
                    if (err != null) {
                        if (err is FirebaseFirestoreException && err.code == Code.PERMISSION_DENIED) _state.value = _state.value.copy(problem = REFUSED)
                    } else if (snap != null) {
                        trySend(MemberBalancesWire.group(snap.documents.map { it.data.orEmpty() }, exceptUid = uid))
                    }
                }
                awaitClose { reg.remove() }
            }.collect { list -> if (list != null) _state.value = State(list, null, on = true) }
        }
    }
}
