package com.mansaketh.chitta.core.domain

/**
 * What the household owner lets each other member see and change (Phase 13a, domain only: no screens, no Firestore calls).
 * Plain Kotlin, like [Households] and [HouseholdSharing]. See DECISIONS D315 to D320.
 *
 * Shape on the server (see docs/firestore-rules-phase13-draft.rules):
 *  - `households/{h}.partnerUid`: the one Partner, or missing. One field, so "one Partner per household" cannot be broken.
 *  - `households/{h}/grants/{toUid}`: `{ownerUid, groups, level}`, written by the household owner only. No document = [defaultGrant],
 *    which is how every member works today, so members of old households and the old Flutter app keep working unchanged.
 *
 * The role words in `members/{uid}.role` stay "owner" and "member": the old app reads them, and an unknown word there is not safe.
 * Partner is therefore not a [HouseholdRole]; it is [SharingSettings.partnerUid].
 *
 * Never shareable, by design (they are not [ShareGroup]s): app lock, backup, and device settings.
 */
enum class ShareGroup(val code: String) {
    Entries("entries"),
    Balances("balances"),
    Budgets("budgets"),
    Goals("goals"),
    LoansDeposits("loansDeposits"),
    BillsSubscriptions("bills"),
    FundsAssets("fundsAssets"),
    NetWorth("netWorth"),
    Categories("categories");

    companion object {
        fun fromCode(code: String?): ShareGroup? = entries.firstOrNull { it.code == code }
    }
}

/** View only, or view and change. One level per person (user's choice, 2 Dec 2026). */
enum class AccessLevel(val code: String) {
    View("view"), Edit("edit");

    companion object {
        /** Anything unknown or missing counts as View: the safe side. */
        fun parse(code: String?): AccessLevel = if (code == Edit.code) Edit else View
    }
}

/** What one other member may use of the owner's data. */
data class Grant(val groups: Set<ShareGroup>, val level: AccessLevel) {
    fun allows(group: ShareGroup): Boolean = group in groups
}

/**
 * The owner's sharing choices for one household. [grants] holds only members who have a document; everyone else has [Sharing.defaultGrant].
 */
data class SharingSettings(val partnerUid: String? = null, val grants: Map<String, Grant> = emptyMap())

object Sharing {
    /** How members work today: they see shared entries, and change nothing of the owner's. */
    fun defaultGrant(): Grant = Grant(setOf(ShareGroup.Entries), AccessLevel.View)

    /** "Share everything with my wife": every group at [level]. */
    fun everythingGrant(level: AccessLevel): Grant = Grant(ShareGroup.entries.toSet(), level)

    fun grantFor(settings: SharingSettings, uid: String): Grant = settings.grants[uid] ?: defaultGrant()

    fun isPartner(settings: SharingSettings, uid: String): Boolean = settings.partnerUid != null && settings.partnerUid == uid

    /** Why [uid] cannot be the Partner, or null. Only the owner chooses, only a current member who is not the owner can be chosen. */
    fun partnerError(iAmOwner: Boolean, ownerUid: String, uid: String, memberUids: Set<String>): String? = when {
        !iAmOwner -> "Only the owner can choose the Partner."
        uid.isEmpty() -> "Pick a member."
        uid == ownerUid -> "You can't be your own Partner."
        uid !in memberUids -> "That person is no longer in the household."
        else -> null
    }

    /**
     * Makes [uid] the Partner and turns "Share everything" on for them at [level]. A Partner chosen before loses the role and goes back to
     * the default grant. The caller checks [partnerError] first.
     */
    fun setPartner(settings: SharingSettings, uid: String, level: AccessLevel): SharingSettings {
        val grants = settings.grants.toMutableMap()
        settings.partnerUid?.takeIf { it != uid }?.let { grants.remove(it) }
        grants[uid] = everythingGrant(level)
        return SharingSettings(partnerUid = uid, grants = grants)
    }

    /** The "Share everything" switch off: the Partner stays Partner but sees entries only, as any member. Back on: [setPartner]. */
    fun shareEverythingOff(settings: SharingSettings): SharingSettings {
        val p = settings.partnerUid ?: return settings
        return settings.copy(grants = settings.grants + (p to Grant(setOf(ShareGroup.Entries), grantFor(settings, p).level)))
    }

    /** True when the Partner has every group, i.e. the switch shows on. */
    fun shareEverythingOn(settings: SharingSettings): Boolean {
        val p = settings.partnerUid ?: return false
        return grantFor(settings, p).groups.containsAll(ShareGroup.entries)
    }

    /** One toggle for one member. Turning Entries off is allowed: that person then sees nothing of the owner's. */
    fun setGroup(settings: SharingSettings, uid: String, group: ShareGroup, on: Boolean): SharingSettings {
        val g = grantFor(settings, uid)
        return settings.copy(grants = settings.grants + (uid to g.copy(groups = if (on) g.groups + group else g.groups - group)))
    }

    fun setLevel(settings: SharingSettings, uid: String, level: AccessLevel): SharingSettings =
        settings.copy(grants = settings.grants + (uid to grantFor(settings, uid).copy(level = level)))

    /** A member left or was removed: their grant goes, and the Partner role with it. */
    fun removeMember(settings: SharingSettings, uid: String): SharingSettings =
        SharingSettings(if (settings.partnerUid == uid) null else settings.partnerUid, settings.grants - uid)

    /**
     * Whether [viewerUid] may see an item of [group] that belongs to the owner [ownerUid]. The owner always sees their own.
     * [mineOnly] is the "Mine only" mark on a single entry: it hides the entry from everybody else, Partner included (Q5), whatever the grant.
     */
    fun canSee(settings: SharingSettings, ownerUid: String, viewerUid: String, group: ShareGroup, mineOnly: Boolean = false): Boolean = when {
        viewerUid == ownerUid -> true
        mineOnly -> false
        else -> grantFor(settings, viewerUid).allows(group)
    }

    /** Whether [viewerUid] may change it. Needs the group and the Edit level, and never reaches a "Mine only" entry. */
    fun canEdit(settings: SharingSettings, ownerUid: String, viewerUid: String, group: ShareGroup, mineOnly: Boolean = false): Boolean {
        if (viewerUid == ownerUid) return true
        if (!canSee(settings, ownerUid, viewerUid, group, mineOnly)) return false
        return grantFor(settings, viewerUid).level == AccessLevel.Edit
    }

    // ---- server documents

    /** `households/{h}/grants/{toUid}`. Groups are sorted so the same grant always writes the same document. */
    fun grantToDocument(ownerUid: String, grant: Grant): Map<String, Any?> = linkedMapOf(
        "ownerUid" to ownerUid,
        "groups" to grant.groups.map { it.code }.sorted(),
        "level" to grant.level.code,
    )

    /** A grant from a document. Unknown group words are skipped; a missing or broken `groups` gives no groups (the safe side). */
    fun grantFromDocument(doc: Map<String, Any?>): Grant {
        val groups = (doc["groups"] as? List<*>).orEmpty().mapNotNull { ShareGroup.fromCode(it as? String) }.toSet()
        return Grant(groups, AccessLevel.parse(doc["level"] as? String))
    }

    /** Everything the app has read: the household's `partnerUid` and the grant documents by recipient. */
    fun settingsFromDocuments(partnerUid: String?, grantDocs: Map<String, Map<String, Any?>>): SharingSettings =
        SharingSettings(partnerUid?.takeIf { it.isNotEmpty() }, grantDocs.mapValues { grantFromDocument(it.value) })
}
