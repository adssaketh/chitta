package com.mansaketh.chitta.cloud

import com.mansaketh.chitta.core.domain.Sharing
import com.mansaketh.chitta.core.domain.SharingSettings
import com.mansaketh.chitta.diagnostics.Diagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/** What this phone last read of the household's sharing choices (Phase 13b). Read-only here: the owner's screens write them in 13d. */
data class GrantsState(
    val settings: SharingSettings = SharingSettings(),
    /** Everybody in the household, from `members`. */
    val members: Set<String> = emptySet(),
    /** The household owner's id (`households/{h}.ownerId`): the person whose data the grants are about. */
    val ownerUid: String? = null,
    val loaded: Boolean = false,
)

/**
 * Reads `households/{h}.partnerUid` and the `grants` documents of 13a (see [Sharing.settingsFromDocuments]). The household owner reads every
 * grant; a member reads only their own, which is all a member needs. Nothing is written here and nothing is held when the phone is not in a
 * household. A failed read keeps what was known before, so a bad connection never switches sharing off by itself.
 */
@Singleton
class HouseholdGrants @Inject constructor(private val fb: FirebaseSession, private val household: HouseholdPrefs) {
    private companion object {
        const val SERVER_TIMEOUT_MS = 25_000L
        const val ROUND_EVERY_MS = 3 * 60_000L
    }

    private val _state = MutableStateFlow(GrantsState())
    val state: StateFlow<GrantsState> = _state
    private val kick = Channel<Unit>(Channel.CONFLATED)

    /** Called once from the Application. */
    fun start(scope: CoroutineScope) {
        scope.launch {
            household.state.map { if (it.inHousehold) it.id else "" }.distinctUntilChanged().collectLatest { hid ->
                if (hid.isEmpty()) _state.value = GrantsState() else run(hid)
            }
        }
    }

    /** Asks for a fresh read soon (the owner just changed a choice). */
    fun refreshSoon() { kick.trySend(Unit) }

    private suspend fun run(hid: String) = coroutineScope {
        launch { while (true) { delay(ROUND_EVERY_MS); kick.trySend(Unit) } }
        kick.trySend(Unit)
        for (ignored in kick) readOnce(hid)
    }

    private suspend fun readOnce(hid: String) {
        val uid = fb.uid ?: return
        try {
            withTimeout(SERVER_TIMEOUT_MS) {
                val db = fb.db
                val h = db.document("households/$hid").get().await()
                val members = db.collection("households/$hid/members").get().await().documents.map { it.id }.toSet()
                val docs: Map<String, Map<String, Any?>> = if (household.state.value.isOwner) {
                    db.collection("households/$hid/grants").get().await().documents.associate { it.id to (it.data ?: emptyMap<String, Any?>()) }
                } else {
                    val own = db.document("households/$hid/grants/$uid").get().await()
                    if (own.exists()) mapOf(uid to (own.data ?: emptyMap<String, Any?>())) else emptyMap()
                }
                _state.value = GrantsState(Sharing.settingsFromDocuments(h.getString("partnerUid"), docs), members, h.getString("ownerId"), loaded = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diagnostics.record("Sharing choices", e)
        }
    }
}
