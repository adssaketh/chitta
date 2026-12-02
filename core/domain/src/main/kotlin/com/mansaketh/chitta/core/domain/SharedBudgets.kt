package com.mansaketh.chitta.core.domain

import com.mansaketh.chitta.core.model.Budget
import com.mansaketh.chitta.core.model.BudgetFilter
import com.mansaketh.chitta.core.model.CategoryLimit
import com.mansaketh.chitta.core.model.Repeat
import com.mansaketh.chitta.core.model.Transaction

/**
 * Budgets shared inside the household (Phase 13b). Plain Kotlin, no Firebase, like [Sharing]. See DECISIONS D322 to D328.
 *
 * The household owner's budgets reach every member who has the Budgets toggle ([ShareGroup.Budgets]), as one document each:
 *   `households/{h}/budgets/{ownerUid}-{budgetId}`   ownerUid, budgetId, _u, editorUid (only after somebody else edited), payload
 *
 * What "spent" counts (the money rule changed in 13b):
 *  - On the owner's phone, once at least one member has the Budgets toggle: the owner's own entries (Mine only ones too, they are real
 *    spending) plus every other member's shared entry that matches the budget's categories ([ownerEntries]).
 *  - On a member's phone, the shared copy counts shared entries only, from everybody, the member's own included ([viewerEntries]). Nobody's
 *    "Mine only" entry is ever counted on a phone that cannot see it, so the two figures differ only by the owner's Mine only spending.
 *  - Another member's entry is matched by category only: the budget's account list is the owner's own accounts ([Budgets.contribution]).
 *  - Bills still to come, sinking funds, goals and the cash check stay on the owner's own book ([HomeFigures.hero]): her bills are not known.
 *  - A member's copy is shown in its own list and never feeds that member's Home, Safe to spend, alerts or widgets.
 */
object SharedBudgets {
    /** What a member with the Edit level may change on the owner's budget: the amount, which categories count, and the category limits. */
    const val EDITABLE = "amount, categories, category limits"

    fun docId(ownerUid: String, budgetId: String): String = "$ownerUid-$budgetId"

    /** The members who have the Budgets toggle, sorted. The owner is never a recipient of their own budgets. */
    fun recipients(settings: SharingSettings, ownerUid: String, memberUids: Collection<String>): List<String> =
        memberUids.filter { it != ownerUid && Sharing.grantFor(settings, it).allows(ShareGroup.Budgets) }.distinct().sorted()

    /** True when at least one member sees the owner's budgets: only then do budgets go up and other members' spending count. */
    fun isSharedOut(settings: SharingSettings, ownerUid: String, memberUids: Collection<String>): Boolean =
        recipients(settings, ownerUid, memberUids).isNotEmpty()

    /** The budgets that go up: every budget that is not archived. */
    fun toShare(budgets: List<Budget>): List<Budget> = budgets.filter { !it.archived }

    /** Whether [viewerUid] may open the owner's shared budgets / change them. Same checks as every other group. */
    fun canSee(settings: SharingSettings, ownerUid: String, viewerUid: String): Boolean = Sharing.canSee(settings, ownerUid, viewerUid, ShareGroup.Budgets)
    fun canEdit(settings: SharingSettings, ownerUid: String, viewerUid: String): Boolean = Sharing.canEdit(settings, ownerUid, viewerUid, ShareGroup.Budgets)

    // ---- what counts

    /**
     * The entries the owner's budgets read. [own] is the owner's own book; [household] is everything the phone holds of other members (their
     * placeholder accounts). When nothing is shared out this is [own] unchanged, so a household that never turns the toggle on sees no difference.
     * Only other members' entries that are not "Mine only" are added, whatever the phone happens to hold.
     */
    fun ownerEntries(own: List<Transaction>, household: List<Transaction>, sharedOut: Boolean): List<Transaction> =
        if (!sharedOut) own else own + householdOnly(household)

    /** The other members' entries that may count: in a placeholder account, and not "Mine only". */
    fun householdOnly(all: List<Transaction>): List<Transaction> =
        all.filter { HouseholdSharing.isPlaceholderAccountId(it.accountId) && !it.isPrivate }

    /**
     * The entries a member's copy of a budget reads: what the household can see, from everybody. [everything] is every entry on the phone
     * (own book and other members' placeholder accounts).
     */
    fun viewerEntries(everything: List<Transaction>, myUid: String): List<Transaction> =
        everything.filter { HouseholdSharing.visible(true, HouseholdSharing.VIEW_EVERYONE, it.ownerUid, it.isPrivate, myUid) }

    /** The budget as a member computes it: the account list names the owner's accounts, which mean nothing here, so every account counts. */
    fun viewerBudget(shared: Budget): Budget = shared.copy(accountIds = null)

    // ---- documents

    /** A budget as it travels. [updatedAtMs] is `_u`; [editorUid] is set only when somebody other than the owner wrote last. */
    data class Shared(val ownerUid: String, val budget: Budget, val limits: List<CategoryLimit>, val updatedAtMs: Long, val editorUid: String? = null)

    /** `households/{h}/budgets/{docId}`. The owner's account list is left out: those ids mean nothing to anybody else. */
    fun toDocument(ownerUid: String, budget: Budget, limits: List<CategoryLimit>, updatedAtMs: Long, editorUid: String? = null): Map<String, Any?> {
        val doc = linkedMapOf<String, Any?>(
            "ownerUid" to ownerUid,
            "budgetId" to budget.id,
            "_u" to updatedAtMs,
            "payload" to payload(budget, limits),
        )
        if (editorUid != null) doc["editorUid"] = editorUid
        return doc
    }

    private fun payload(b: Budget, limits: List<CategoryLimit>): Map<String, Any?> = linkedMapOf(
        "id" to b.id, "name" to b.name, "amountPaise" to b.amount, "colour" to b.colour, "startMs" to b.startMs, "endMs" to b.endMs,
        "categoryIds" to b.categoryIds, "excludedCategoryIds" to b.excludedCategoryIds, "income" to b.income, "archived" to b.archived,
        "addedTransactionsOnly" to b.addedTransactionsOnly, "periodLength" to b.periodLength, "repeat" to b.repeat?.code,
        "filters" to b.filters?.map { it.code }, "absoluteSpendingLimit" to b.absoluteSpendingLimit, "rollover" to b.rollover,
        "createdAtMs" to b.createdAtMs,
        "limits" to limits.filter { it.budgetId == b.id }.sortedBy { it.id }.map { mapOf("id" to it.id, "categoryId" to it.categoryId, "amountPaise" to it.amount) },
    )

    /** A shared budget from a document, or null when it cannot be used (missing owner, id, name, amount or dates). */
    fun fromDocument(doc: Map<String, Any?>): Shared? {
        val owner = (doc["ownerUid"] as? String)?.takeIf { it.isNotEmpty() } ?: return null
        val u = (doc["_u"] as? Number)?.toLong() ?: return null
        @Suppress("UNCHECKED_CAST") val p = doc["payload"] as? Map<String, Any?> ?: return null
        val id = (p["id"] as? String)?.takeIf { it.isNotEmpty() } ?: return null
        val name = p["name"] as? String ?: return null
        val amount = (p["amountPaise"] as? Number)?.toLong() ?: return null
        val start = (p["startMs"] as? Number)?.toLong() ?: return null
        val end = (p["endMs"] as? Number)?.toLong() ?: return null
        fun strings(v: Any?): List<String>? = (v as? List<*>)?.mapNotNull { it as? String }
        val budget = Budget(
            id = id, name = name, amount = amount, colour = p["colour"] as? String, startMs = start, endMs = end, accountIds = null,
            categoryIds = strings(p["categoryIds"]), excludedCategoryIds = strings(p["excludedCategoryIds"]),
            income = p["income"] as? Boolean ?: false, archived = p["archived"] as? Boolean ?: false,
            addedTransactionsOnly = p["addedTransactionsOnly"] as? Boolean ?: false, periodLength = (p["periodLength"] as? Number)?.toInt() ?: 1,
            repeat = Repeat.fromCode((p["repeat"] as? Number)?.toInt()), createdAtMs = (p["createdAtMs"] as? Number)?.toLong() ?: 0L, modifiedAtMs = u,
            pinned = false, sortOrder = 0, accountId = "",
            filters = (p["filters"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt()?.let(BudgetFilter::fromCode) },
            memberFilters = null, absoluteSpendingLimit = p["absoluteSpendingLimit"] as? Boolean ?: false, rollover = p["rollover"] as? Boolean ?: false,
        )
        val limits = (p["limits"] as? List<*>).orEmpty().mapNotNull { row ->
            val m = row as? Map<*, *> ?: return@mapNotNull null
            val lid = (m["id"] as? String)?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val cid = m["categoryId"] as? String ?: return@mapNotNull null
            val amt = (m["amountPaise"] as? Number)?.toLong() ?: return@mapNotNull null
            CategoryLimit(lid, cid, id, amt, u, "")
        }
        return Shared(owner, budget, limits, u, (doc["editorUid"] as? String)?.takeIf { it.isNotEmpty() })
    }

    // ---- edits by a member with the Edit level

    /**
     * A member's edit applied to a copy of the budget: only the amount, the categories that count and the category limits change; name,
     * dates, repeat, filters and everything else stay as they were. [limits] replaces the category limits of the budget.
     */
    fun applyEdit(original: Shared, amount: Long, categoryIds: List<String>?, excludedCategoryIds: List<String>?, limits: List<CategoryLimit>, editorUid: String, nowMs: Long): Shared {
        val u = editTime(nowMs, original.updatedAtMs)
        return original.copy(
            budget = original.budget.copy(amount = amount, categoryIds = categoryIds, excludedCategoryIds = excludedCategoryIds, modifiedAtMs = u),
            limits = limits.map { it.copy(budgetId = original.budget.id, modifiedAtMs = u) },
            updatedAtMs = u, editorUid = editorUid,
        )
    }

    /** `_u` of an edit: now, but always later than the copy it started from, so "newest wins" holds even with a slow clock. */
    fun editTime(nowMs: Long, startedFrom: Long): Long = maxOf(nowMs, startedFrom + 1)

    /** The server copy may be written only if it is still the one the editor started from. */
    fun editStillValid(serverU: Long, startedFrom: Long): Boolean = serverU <= startedFrom

    /**
     * On the owner's phone: whether a downloaded document is somebody else's edit that the real budget has not taken yet. The owner's own
     * uploads carry no `editorUid`, so they never come back as edits.
     */
    fun isPendingEdit(remote: Shared, local: Budget): Boolean =
        remote.editorUid != null && remote.editorUid != remote.ownerUid && remote.updatedAtMs > (local.modifiedAtMs ?: 0L)

    /**
     * The owner's real budget after taking a member's edit: the same four fields as [applyEdit], nothing else, and the owner's own account
     * list, colour, pin and order stay. Returns the budget and its new limit list (limits of other budgets are not touched by the caller).
     */
    fun takeEdit(local: Budget, localLimits: List<CategoryLimit>, remote: Shared): Pair<Budget, List<CategoryLimit>> {
        val budget = local.copy(
            amount = remote.budget.amount, categoryIds = remote.budget.categoryIds, excludedCategoryIds = remote.budget.excludedCategoryIds,
            modifiedAtMs = remote.updatedAtMs,
        )
        val keepAccount = localLimits.firstOrNull { it.budgetId == local.id }?.accountId ?: local.accountId
        val limits = remote.limits.map { it.copy(budgetId = local.id, accountId = keepAccount, modifiedAtMs = remote.updatedAtMs) }
        return budget to limits
    }
}
