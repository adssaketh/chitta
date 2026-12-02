package com.mansaketh.chitta.core.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharingPermissionsTest {
    private val owner = "me"
    private val wife = "wife"
    private val dad = "dad"
    private val members = setOf(owner, wife, dad)
    private val empty = SharingSettings()

    // ---- groups

    @Test fun nineGroupsAndNoneForLockBackupOrDevice() {
        assertEquals(9, ShareGroup.entries.size)
        val codes = ShareGroup.entries.map { it.code }
        assertEquals(codes.size, codes.toSet().size, "codes are unique")
        assertTrue(codes.none { it in setOf("lock", "backup", "device", "settings") })
    }

    @Test fun groupCodesRoundTrip() {
        ShareGroup.entries.forEach { assertEquals(it, ShareGroup.fromCode(it.code)) }
        assertNull(ShareGroup.fromCode("lock"))
        assertNull(ShareGroup.fromCode(null))
    }

    @Test fun levelUnknownMeansView() {
        assertEquals(AccessLevel.Edit, AccessLevel.parse("edit"))
        assertEquals(AccessLevel.View, AccessLevel.parse("view"))
        assertEquals(AccessLevel.View, AccessLevel.parse("owner"))
        assertEquals(AccessLevel.View, AccessLevel.parse(null))
    }

    // ---- defaults: how members work today

    @Test fun noGrantMeansEntriesOnlyViewOnly() {
        assertEquals(setOf(ShareGroup.Entries), Sharing.grantFor(empty, dad).groups)
        assertEquals(AccessLevel.View, Sharing.grantFor(empty, dad).level)
        assertTrue(Sharing.canSee(empty, owner, dad, ShareGroup.Entries))
        assertFalse(Sharing.canSee(empty, owner, dad, ShareGroup.Budgets))
        assertFalse(Sharing.canEdit(empty, owner, dad, ShareGroup.Entries), "members never change the owner's entries today")
    }

    @Test fun ownerAlwaysSeesAndChangesOwnData() {
        ShareGroup.entries.forEach {
            assertTrue(Sharing.canSee(empty, owner, owner, it))
            assertTrue(Sharing.canEdit(empty, owner, owner, it))
        }
        assertTrue(Sharing.canSee(empty, owner, owner, ShareGroup.Entries, mineOnly = true))
    }

    // ---- Partner

    @Test fun partnerChoiceRules() {
        assertNull(Sharing.partnerError(true, owner, wife, members))
        assertNotNull(Sharing.partnerError(false, owner, wife, members), "a member cannot choose")
        assertNotNull(Sharing.partnerError(true, owner, "", members))
        assertNotNull(Sharing.partnerError(true, owner, owner, members), "not yourself")
        assertNotNull(Sharing.partnerError(true, owner, "gone", members))
    }

    @Test fun settingPartnerSharesEverythingAtTheChosenLevel() {
        val s = Sharing.setPartner(empty, wife, AccessLevel.View)
        assertEquals(wife, s.partnerUid)
        assertTrue(Sharing.isPartner(s, wife))
        assertFalse(Sharing.isPartner(s, dad))
        assertTrue(Sharing.shareEverythingOn(s))
        ShareGroup.entries.forEach { assertTrue(Sharing.canSee(s, owner, wife, it), it.code) }
        ShareGroup.entries.forEach { assertFalse(Sharing.canEdit(s, owner, wife, it), "view only: ${it.code}") }
    }

    @Test fun editLevelLetsPartnerChangeEveryGroup() {
        val s = Sharing.setPartner(empty, wife, AccessLevel.Edit)
        ShareGroup.entries.forEach { assertTrue(Sharing.canEdit(s, owner, wife, it), it.code) }
    }

    @Test fun otherMembersAreUnaffectedByThePartner() {
        val s = Sharing.setPartner(empty, wife, AccessLevel.Edit)
        assertFalse(Sharing.canSee(s, owner, dad, ShareGroup.NetWorth))
        assertFalse(Sharing.canEdit(s, owner, dad, ShareGroup.Entries))
    }

    @Test fun mineOnlyEntryStaysHiddenFromThePartnerEvenWithEverythingOn() {
        val s = Sharing.setPartner(empty, wife, AccessLevel.Edit)
        assertFalse(Sharing.canSee(s, owner, wife, ShareGroup.Entries, mineOnly = true))
        assertFalse(Sharing.canEdit(s, owner, wife, ShareGroup.Entries, mineOnly = true))
        assertTrue(Sharing.canSee(s, owner, wife, ShareGroup.Entries, mineOnly = false))
    }

    @Test fun onlyOnePartner_newOneReplacesTheOldAndOldGoesBackToDefault() {
        val first = Sharing.setPartner(empty, wife, AccessLevel.Edit)
        val second = Sharing.setPartner(first, dad, AccessLevel.View)
        assertEquals(dad, second.partnerUid)
        assertFalse(Sharing.isPartner(second, wife))
        assertEquals(Sharing.defaultGrant(), Sharing.grantFor(second, wife))
        assertTrue(Sharing.shareEverythingOn(second))
    }

    @Test fun choosingTheSamePartnerAgainKeepsOneGrantAndUpdatesTheLevel() {
        val s = Sharing.setPartner(Sharing.setPartner(empty, wife, AccessLevel.View), wife, AccessLevel.Edit)
        assertEquals(1, s.grants.size)
        assertEquals(AccessLevel.Edit, Sharing.grantFor(s, wife).level)
    }

    @Test fun switchOffLeavesEntriesOnlyAndKeepsTheLevel() {
        val on = Sharing.setPartner(empty, wife, AccessLevel.Edit)
        val off = Sharing.shareEverythingOff(on)
        assertEquals(wife, off.partnerUid, "still the Partner")
        assertFalse(Sharing.shareEverythingOn(off))
        assertEquals(setOf(ShareGroup.Entries), Sharing.grantFor(off, wife).groups)
        assertEquals(AccessLevel.Edit, Sharing.grantFor(off, wife).level)
        assertFalse(Sharing.canSee(off, owner, wife, ShareGroup.Budgets))
        assertEquals(off, Sharing.shareEverythingOff(off), "off twice changes nothing")
        assertEquals(empty, Sharing.shareEverythingOff(empty), "no Partner: nothing to switch")
    }

    @Test fun switchIsOffWithoutAPartnerOrWithOneGroupMissing() {
        assertFalse(Sharing.shareEverythingOn(empty))
        val s = Sharing.setGroup(Sharing.setPartner(empty, wife, AccessLevel.View), wife, ShareGroup.NetWorth, false)
        assertFalse(Sharing.shareEverythingOn(s), "one group off: the switch reads off")
        assertTrue(Sharing.canSee(s, owner, wife, ShareGroup.Goals))
        assertFalse(Sharing.canSee(s, owner, wife, ShareGroup.NetWorth))
    }

    // ---- per-person toggles

    @Test fun togglesStartAtEntriesOnly_andChangeOneGroupAtATime() {
        val a = Sharing.setGroup(empty, dad, ShareGroup.Goals, true)
        assertEquals(setOf(ShareGroup.Entries, ShareGroup.Goals), Sharing.grantFor(a, dad).groups)
        val b = Sharing.setGroup(a, dad, ShareGroup.Goals, false)
        assertEquals(setOf(ShareGroup.Entries), Sharing.grantFor(b, dad).groups)
        assertEquals(AccessLevel.View, Sharing.grantFor(b, dad).level)
    }

    @Test fun entriesToggleOffHidesEntriesFromThatMember() {
        val s = Sharing.setGroup(empty, dad, ShareGroup.Entries, false)
        assertFalse(Sharing.canSee(s, owner, dad, ShareGroup.Entries))
    }

    @Test fun editNeedsTheGroupAsWellAsTheLevel() {
        val s = Sharing.setLevel(Sharing.setGroup(empty, dad, ShareGroup.Goals, true), dad, AccessLevel.Edit)
        assertTrue(Sharing.canEdit(s, owner, dad, ShareGroup.Goals))
        assertTrue(Sharing.canEdit(s, owner, dad, ShareGroup.Entries))
        assertFalse(Sharing.canEdit(s, owner, dad, ShareGroup.Budgets), "no Budgets toggle, so no edit")
    }

    // ---- leaving

    @Test fun removingThePartnerClearsTheRoleAndTheGrant() {
        val s = Sharing.setPartner(Sharing.setGroup(empty, dad, ShareGroup.Goals, true), wife, AccessLevel.Edit)
        val after = Sharing.removeMember(s, wife)
        assertNull(after.partnerUid)
        assertFalse(after.grants.containsKey(wife))
        assertTrue(after.grants.containsKey(dad), "others keep their grants")
        assertFalse(Sharing.canSee(after, owner, wife, ShareGroup.Budgets))
    }

    @Test fun removingAnotherMemberKeepsThePartner() {
        val s = Sharing.setPartner(Sharing.setGroup(empty, dad, ShareGroup.Goals, true), wife, AccessLevel.Edit)
        val after = Sharing.removeMember(s, dad)
        assertEquals(wife, after.partnerUid)
        assertTrue(Sharing.shareEverythingOn(after))
    }

    // ---- server documents

    @Test fun grantDocumentRoundTripsAndIsStable() {
        val g = Grant(setOf(ShareGroup.Goals, ShareGroup.Entries, ShareGroup.NetWorth), AccessLevel.Edit)
        val doc = Sharing.grantToDocument(owner, g)
        assertEquals(owner, doc["ownerUid"])
        assertEquals(listOf("entries", "goals", "netWorth"), doc["groups"])
        assertEquals("edit", doc["level"])
        assertEquals(g, Sharing.grantFromDocument(doc))
    }

    @Test fun brokenDocumentsFallToTheSafeSide() {
        assertEquals(Grant(emptySet(), AccessLevel.View), Sharing.grantFromDocument(emptyMap()))
        assertEquals(Grant(emptySet(), AccessLevel.View), Sharing.grantFromDocument(mapOf("groups" to "everything", "level" to 7)))
        val g = Sharing.grantFromDocument(mapOf("groups" to listOf("goals", "lock", 5, null), "level" to "admin"))
        assertEquals(setOf(ShareGroup.Goals), g.groups, "unknown words skipped")
        assertEquals(AccessLevel.View, g.level)
    }

    @Test fun settingsFromDocuments() {
        val s = Sharing.settingsFromDocuments(wife, mapOf(wife to Sharing.grantToDocument(owner, Sharing.everythingGrant(AccessLevel.View))))
        assertTrue(Sharing.shareEverythingOn(s))
        assertNull(Sharing.settingsFromDocuments("", emptyMap()).partnerUid, "blank partnerUid means none")
        assertNull(Sharing.settingsFromDocuments(null, emptyMap()).partnerUid)
    }
}
