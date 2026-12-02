package com.mansaketh.chitta.cloud

import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Transaction
import com.mansaketh.chitta.core.database.PlanRepository
import com.mansaketh.chitta.core.domain.SharedBudgets
import com.mansaketh.chitta.core.model.CategoryLimit
import com.mansaketh.chitta.diagnostics.Diagnostics
import com.mansaketh.chitta.di.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/** What a member's phone holds of the owner's shared budgets (Phase 13b). In memory only: it is read again on every round. */
data class SharedBudgetsState(
    val copies: List<SharedBudgets.Shared> = emptyList(),
    /** The owner gave this person the Budgets toggle at the Edit level. */
    val canEdit: Boolean = false,
    val problem: String = "",
)

/**
 * Budgets shared inside the household (Phase 13b, DECISIONS D322 to D328). One document per budget:
 *
 *   households/{h}/budgets/{ownerUid}-{budgetId}   ownerUid, budgetId, _u, editorUid (after somebody else edited), payload
 *
 *  - Owner's phone: while at least one member has the Budgets toggle, every budget that is not archived goes up (with its category limits),
 *    only when it differs from the server copy. Documents of budgets that were deleted or archived, or of everything when the last toggle is
 *    turned off, are removed. A member's later edit (`editorUid`, newer `_u`) is taken into the real budget: amount, categories and limits only.
 *  - Member's phone: the owner's documents are read into [state] and shown in their own list (screens come in 13d). A member with the Edit level
 *    writes `payload`, `_u` and `editorUid` in one transaction, refused when the server copy is newer than the one they started from.
 *  - Newest wins, like shared loans. Needs the connection; offline, an edit is not saved and not queued.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@Singleton
class HouseholdSharedBudgets @Inject constructor(
    private val fb: FirebaseSession,
    private val household: HouseholdPrefs,
    private val grants: HouseholdGrants,
    private val plan: PlanRepository,
    private val clock: Clock,
) {
    private companion object {
        const val SERVER_TIMEOUT_MS = 25_000L
        const val ROUND_EVERY_MS = 3 * 60_000L
        const val QUIET_MS = 3_000L
        const val OFFLINE = "Could not reach the server."
        const val NEWER = "newer copy on the server"
    }

    private val _state = MutableStateFlow(SharedBudgetsState())
    val state: StateFlow<SharedBudgetsState> = _state
    val myUid: String? get() = fb.uid

    private val roundLock = Mutex()
    private val kick = Channel<Unit>(Channel.CONFLATED)

    fun start(scope: CoroutineScope) {
        scope.launch {
            household.state.map { if (it.inHousehold) it.id else "" }.distinctUntilChanged().collectLatest { hid ->
                if (hid.isEmpty()) _state.value = SharedBudgetsState() else run(hid)
            }
        }
    }

    private suspend fun run(hid: String) = coroutineScope {
        launch {
            combine(plan.observeBudgets(), plan.observeLimits(), grants.state) { b, l, g -> Triple(b, l, g) }
                .debounce(QUIET_MS).collect { kick.trySend(Unit) }
        }
        launch { while (true) { delay(ROUND_EVERY_MS); kick.trySend(Unit) } }
        kick.trySend(Unit)
        for (ignored in kick) round(hid)
    }

    /** "Refresh now" for the screens of 13d. */
    fun refreshSoon() { kick.trySend(Unit) }

    private suspend fun round(hid: String) = roundLock.withLock {
        val uid = fb.uid ?: return@withLock
        val g = grants.state.value
        if (!g.loaded) return@withLock
        try {
            withTimeout(SERVER_TIMEOUT_MS) {
                if (household.state.value.isOwner) ownerRound(hid, uid, g) else memberRound(hid, uid, g)
            }
            if (_state.value.problem.isNotEmpty()) _state.value = _state.value.copy(problem = "")
        } catch (e: TimeoutCancellationException) {
            _state.value = _state.value.copy(problem = OFFLINE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diagnostics.record("Shared budgets", e)
            _state.value = _state.value.copy(problem = if (e is FirebaseFirestoreException && e.code == Code.UNAVAILABLE) OFFLINE else e.message.orEmpty())
        }
    }

    // ---- owner

    private suspend fun ownerRound(hid: String, uid: String, g: GrantsState) {
        val db = fb.db
        val col = db.collection("households/$hid/budgets")
        val serverDocs = col.whereEqualTo("ownerUid", uid).get().await().documents.associate { it.id to (it.data ?: emptyMap<String, Any?>()) }
        val sharedOut = SharedBudgets.isSharedOut(g.settings, uid, g.members)
        if (!sharedOut) {
            serverDocs.keys.forEach { col.document(it).delete().await() }
            return
        }
        val budgets = plan.observeBudgets().first()
        val limits = plan.observeLimits().first()
        // 1. take members' edits into the real budgets first, so the upload below never writes over one
        val taken = HashSet<String>()
        for ((docId, doc) in serverDocs) {
            val remote = SharedBudgets.fromDocument(doc) ?: continue
            val local = budgets.firstOrNull { it.id == remote.budget.id } ?: continue
            if (docId != SharedBudgets.docId(uid, local.id) || !SharedBudgets.isPendingEdit(remote, local)) continue
            val (budget, newLimits) = SharedBudgets.takeEdit(local, limits.filter { it.budgetId == local.id }, remote)
            plan.saveBudgetWithLimits(budget, newLimits)
            taken += local.id
        }
        val now = if (taken.isEmpty()) budgets else plan.observeBudgets().first()
        val nowLimits = if (taken.isEmpty()) limits else plan.observeLimits().first()
        // 2. upload what differs, remove what is gone
        val wanted = SharedBudgets.toShare(now)
        val wantedIds = wanted.map { SharedBudgets.docId(uid, it.id) }.toSet()
        for (b in wanted) {
            val docId = SharedBudgets.docId(uid, b.id)
            val mine = SharedBudgets.toDocument(uid, b, nowLimits.filter { it.budgetId == b.id }, b.modifiedAtMs ?: b.createdAtMs)
            val onServer = serverDocs[docId]?.let(SharedBudgets::fromDocument)
            val same = onServer != null && onServer.copy(editorUid = null) == SharedBudgets.fromDocument(mine)
            if (!same) col.document(docId).set(mine).await()
        }
        (serverDocs.keys - wantedIds).forEach { col.document(it).delete().await() }
        _state.value = SharedBudgetsState()
    }

    // ---- member

    private suspend fun memberRound(hid: String, uid: String, g: GrantsState) {
        val owner = g.ownerUid
        if (owner == null || !SharedBudgets.canSee(g.settings, owner, uid)) {
            if (_state.value.copies.isNotEmpty() || _state.value.canEdit) _state.value = SharedBudgetsState()
            return
        }
        val docs = fb.db.collection("households/$hid/budgets").whereEqualTo("ownerUid", owner).get().await().documents
        val copies = docs.mapNotNull { d -> d.data?.let(SharedBudgets::fromDocument) }.sortedBy { it.budget.name.lowercase() }
        _state.value = SharedBudgetsState(copies, SharedBudgets.canEdit(g.settings, owner, uid), _state.value.problem)
    }

    /**
     * A member's edit (Edit level only). Changes the amount, the categories that count and the category limits of the copy [budgetId] and
     * nothing else. Returns an error in words, or null when it worked.
     */
    suspend fun edit(budgetId: String, amount: Long, categoryIds: List<String>?, excludedCategoryIds: List<String>?, limits: List<CategoryLimit>): String? {
        val uid = fb.uid ?: return "Sign in with Google to share."
        val hid = household.state.value.id
        if (hid.isEmpty()) return "Join or create a household first."
        val g = grants.state.value
        val owner = g.ownerUid ?: return "Could not read the household. Try again when you are online."
        if (!SharedBudgets.canEdit(g.settings, owner, uid)) return "The owner has not let you edit budgets."
        val copy = _state.value.copies.firstOrNull { it.budget.id == budgetId && it.ownerUid == owner } ?: return "This budget is no longer shared with you."
        val written = SharedBudgets.applyEdit(copy, amount, categoryIds, excludedCategoryIds, limits, uid, clock.nowMs())
        val doc = SharedBudgets.toDocument(owner, written.budget, written.limits, written.updatedAtMs, uid)
        return try {
            val db = fb.db
            val ref = db.document("households/$hid/budgets/${SharedBudgets.docId(owner, budgetId)}")
            withTimeout(SERVER_TIMEOUT_MS) {
                db.runTransaction(Transaction.Function<Boolean> { tx ->
                    val snap = tx.get(ref)
                    if (!snap.exists()) throw FirebaseFirestoreException("gone", Code.NOT_FOUND)
                    if (!SharedBudgets.editStillValid(snap.getLong("_u") ?: 0L, copy.updatedAtMs)) throw FirebaseFirestoreException(NEWER, Code.ABORTED)
                    tx.update(ref, mapOf("payload" to doc["payload"], "_u" to written.updatedAtMs, "editorUid" to uid))
                    true
                }).await()
            }
            _state.value = _state.value.copy(copies = _state.value.copies.map { if (it.budget.id == budgetId) written else it })
            null
        } catch (e: TimeoutCancellationException) {
            "Nothing was saved. $OFFLINE"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diagnostics.record("Shared budget edit", e)
            when {
                e is FirebaseFirestoreException && e.code == Code.ABORTED && e.message == NEWER -> "Nothing was saved. Somebody changed it first. Look at the new version, then edit again."
                e is FirebaseFirestoreException && e.code == Code.NOT_FOUND -> "Nothing was saved. The owner has taken this budget back."
                e is FirebaseFirestoreException && e.code == Code.PERMISSION_DENIED -> "Nothing was saved. The owner no longer lets you edit budgets."
                e is FirebaseFirestoreException && (e.code == Code.UNAVAILABLE || e.code == Code.DEADLINE_EXCEEDED) -> "Nothing was saved. $OFFLINE"
                else -> "Nothing was saved. ${e.message.orEmpty()}".trim()
            }
        }
    }
}
