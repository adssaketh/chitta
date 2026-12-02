package com.mansaketh.chitta.core.domain

import com.mansaketh.chitta.core.model.Budget
import com.mansaketh.chitta.core.model.BudgetFilter
import com.mansaketh.chitta.core.model.Category
import com.mansaketh.chitta.core.model.CategoryLimit
import com.mansaketh.chitta.core.model.Repeat
import com.mansaketh.chitta.core.model.Transaction
import com.mansaketh.chitta.core.money.Paise
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val IST = ZoneId.of("Asia/Kolkata")
private fun ms(y: Int, m: Int, d: Int, h: Int = 12) = ZonedDateTime.of(y, m, d, h, 0, 0, 0, IST).toInstant().toEpochMilli()
private fun rs(whole: Long) = Paise.rupees(whole).value

private const val ME = "me"
private const val WIFE = "wife"
private const val DAD = "dad"
private val NOW = ms(2026, 11, 12)

private fun cat(id: String) = Category(id, id, null, null, null, 0, null, 0, false, null, null)

/** A spending entry (negative amount). [account] "hh_wife" puts it in her placeholder account, as the household sync does. */
private fun spend(
    id: String, rupees: Long, category: String = "food", account: String = "hdfc", owner: String? = ME, private: Boolean = false, date: Long = ms(2026, 11, 5),
) = Transaction(
    id = id, pairedTransactionId = null, name = id, amount = -rs(rupees), currency = "INR", note = "", categoryId = category, subCategoryId = null, accountId = account,
    dateMs = date, modifiedAtMs = null, originalDueMs = null, income = false, periodLength = null, repeat = null, endDateMs = null, upcomingNotification = null,
    kind = null, paid = true, createdAnotherFuture = null, skipPaid = false, methodAdded = null, objectiveId = null, objectiveLoanId = null,
    excludeFromBudgetIds = emptyList(), ownerUid = owner, isPrivate = private, householdSyncedAtMs = null, anchorDay = null,
)

private fun hers(id: String, rupees: Long, category: String = "food", private: Boolean = false) =
    spend(id, rupees, category, account = HouseholdSharing.placeholderAccountId(WIFE), owner = WIFE, private = private)

private fun budget(
    amount: Long = rs(60_000), accounts: List<String>? = null, categories: List<String>? = null, id: String = "b1", archived: Boolean = false,
    filters: List<BudgetFilter>? = listOf(BudgetFilter.DEFAULT_FILTERS),
) = Budget(
    id, "November budget", amount, null, ms(2026, 11, 1, 0), ms(2026, 12, 1, 0) - 1, accounts, categories, null, false, archived, false, 1, Repeat.MONTHLY, 0, null,
    false, 0, "hdfc", filters, null, false,
)

private val cats = listOf(cat("food"), cat("fuel"), cat("rent"))
private fun spent(b: Budget, entries: List<Transaction>) = Budgets.spent(b, Budgets.periodAt(b, NOW, IST), entries, cats)

class SharedBudgetsMoneyRuleTest {
    @Test fun herEntryCountsEvenWhenTheBudgetIsLimitedToMyAccounts() {
        val b = budget(accounts = listOf("hdfc"))
        assertEquals(Paise(rs(2_500)), spent(b, listOf(spend("a", 2_000), hers("w", 500))))
    }

    @Test fun myOtherAccountStillDoesNotCount() {
        val b = budget(accounts = listOf("hdfc"))
        assertEquals(Paise(rs(2_000)), spent(b, listOf(spend("a", 2_000), spend("x", 700, account = "savings"))))
    }

    @Test fun herEntryIsMatchedByCategory() {
        val b = budget(categories = listOf("food"))
        assertEquals(Paise(rs(300)), spent(b, listOf(hers("w1", 300, "food"), hers("w2", 900, "fuel"))))
    }

    /** Master section 12 example: ₹60,000 − ₹26,520 − ₹5,978 = ₹27,502, with ₹6,520 of the ₹26,520 spent by her. */
    @Test fun workedExampleSafeToSpendWithHerSpendingCounted() {
        val b = budget()
        val mine = listOf(spend("m1", 12_000), spend("m2", 8_000, "fuel"))
        val herEntries = listOf(hers("w1", 4_000), hers("w2", 2_520, "fuel"))
        // 4 unpaid bills of mine that add up to ₹5,978 (her bills are not known and never counted)
        fun bill(id: String, rupees: Long, day: Int) = spend(id, rupees, "rent", date = ms(2026, 11, day)).copy(kind = com.mansaketh.chitta.core.model.TransactionKind.SUBSCRIPTION, paid = false)
        val bills = listOf(bill("b1", 3_000, 18), bill("b2", 2_000, 21), bill("b3", 649, 21), bill("b4", 329, 25))
        val book = mine + bills

        val own = HomeFigures.hero(b, book, cats, NOW, IST)
        assertEquals(Paise(rs(20_000)), own.summary.spent)
        assertEquals(Paise(rs(5_978)), own.billsDue)
        assertEquals(Paise(rs(34_022)), own.safe)

        val shared = HomeFigures.hero(b, book, cats, NOW, IST, householdEntries = herEntries)
        assertEquals(Paise(rs(26_520)), shared.summary.spent)
        assertEquals(Paise(rs(5_978)), shared.billsDue)
        assertEquals(Paise(rs(27_502)), shared.safe)
        assertEquals(Paise(rs(33_480)), shared.summary.left)
    }

    @Test fun herUnpaidBillsNeverLowerMySafeToSpend() {
        val b = budget()
        val herBill = hers("hb", 9_000, "rent").copy(kind = com.mansaketh.chitta.core.model.TransactionKind.SUBSCRIPTION, paid = false, dateMs = ms(2026, 11, 20))
        val h = HomeFigures.hero(b, listOf(spend("m", 1_000)), cats, NOW, IST, householdEntries = listOf(herBill))
        assertEquals(Paise.ZERO, h.billsDue)
        assertEquals(Paise(rs(1_000)), h.summary.spent)
        assertEquals(Paise(rs(59_000)), h.safe)
    }

    @Test fun noHouseholdEntriesMeansNoChange() {
        val b = budget()
        val book = listOf(spend("m", 1_234))
        assertEquals(HomeFigures.hero(b, book, cats, NOW, IST), HomeFigures.hero(b, book, cats, NOW, IST, householdEntries = emptyList()))
    }
}

class SharedBudgetsSharingTest {
    private val members = setOf(ME, WIFE, DAD)
    private val none = SharingSettings()

    @Test fun nobodySharedMeansNotSharedOut() {
        assertFalse(SharedBudgets.isSharedOut(none, ME, members))
        assertEquals(emptyList(), SharedBudgets.recipients(none, ME, members))
    }

    @Test fun partnerWithEverythingIsARecipientAndTheOwnerIsNot() {
        val s = Sharing.setPartner(none, WIFE, AccessLevel.View)
        assertEquals(listOf(WIFE), SharedBudgets.recipients(s, ME, members))
        assertTrue(SharedBudgets.isSharedOut(s, ME, members))
    }

    @Test fun entriesOnlyMembersGetNoBudgets() {
        val s = Sharing.setGroup(none, DAD, ShareGroup.Entries, true)
        assertFalse(SharedBudgets.isSharedOut(s, ME, members))
        assertFalse(SharedBudgets.canSee(s, ME, DAD))
    }

    @Test fun oneToggleForOnePersonIsEnough() {
        val s = Sharing.setGroup(none, DAD, ShareGroup.Budgets, true)
        assertEquals(listOf(DAD), SharedBudgets.recipients(s, ME, members))
        assertTrue(SharedBudgets.canSee(s, ME, DAD))
        assertFalse(SharedBudgets.canEdit(s, ME, DAD), "view level by default")
        assertTrue(SharedBudgets.canEdit(Sharing.setLevel(s, DAD, AccessLevel.Edit), ME, DAD))
    }

    @Test fun aMemberWhoLeftIsNotARecipient() {
        val s = Sharing.setPartner(none, WIFE, AccessLevel.View)
        assertEquals(emptyList(), SharedBudgets.recipients(s, ME, setOf(ME, DAD)))
    }

    @Test fun archivedBudgetsStayHome() {
        assertEquals(listOf("b1"), SharedBudgets.toShare(listOf(budget(id = "b1"), budget(id = "b2", archived = true))).map { it.id })
    }

    // ---- what counts on each phone

    private val myPrivate = spend("mp", 1_000, private = true)
    private val myShared = spend("ms", 2_000)
    private val herShared = hers("ws", 500)
    private val herPrivate = hers("wp", 700, private = true) // would never reach this phone; the filter is a second guard

    @Test fun ownerPhoneCountsMyPrivateSpendingAndHerSharedSpending() {
        val b = budget()
        val e = SharedBudgets.ownerEntries(listOf(myPrivate, myShared), listOf(herShared, herPrivate), sharedOut = true)
        assertEquals(Paise(rs(3_500)), spent(b, e))
    }

    @Test fun ownerPhoneIsUnchangedWhenNothingIsSharedOut() {
        val own = listOf(myPrivate, myShared)
        assertEquals(own, SharedBudgets.ownerEntries(own, listOf(herShared), sharedOut = false))
    }

    @Test fun memberPhoneCountsSharedEntriesOnly() {
        val b = SharedBudgets.viewerBudget(budget(accounts = listOf("ownersHdfc")))
        // on her phone: her own entries sit in her accounts, his sit in his placeholder account
        val herOwn = spend("h1", 500, account = "herBank", owner = WIFE)
        val herOwnPrivate = spend("h2", 700, account = "herBank", owner = WIFE, private = true)
        val hisShared = spend("x1", 2_000, account = HouseholdSharing.placeholderAccountId(ME), owner = ME)
        val e = SharedBudgets.viewerEntries(listOf(herOwn, herOwnPrivate, hisShared), WIFE)
        assertEquals(Paise(rs(2_500)), spent(b, e))
    }

    @Test fun bothPhonesAgreeExceptForTheOwnersMineOnlySpending() {
        val ownerBook = listOf(myShared, myPrivate)
        val herBook = listOf(herShared)
        val b = budget()
        val onHis = spent(b, SharedBudgets.ownerEntries(ownerBook, herBook, true))
        // her phone: his shared entry arrives in his placeholder account; his Mine only entry never arrives
        val hisOnHer = spend("ms", 2_000, account = HouseholdSharing.placeholderAccountId(ME), owner = ME)
        val herOwn = spend("ws", 500, account = "herBank", owner = WIFE)
        val onHers = spent(SharedBudgets.viewerBudget(b), SharedBudgets.viewerEntries(listOf(herOwn, hisOnHer), WIFE))
        assertEquals(Paise(rs(3_500)), onHis)
        assertEquals(Paise(rs(2_500)), onHers)
        assertEquals(onHis - Paise(rs(1_000)), onHers) // exactly his Mine only entry
    }
}

class SharedBudgetsDocumentTest {
    private val limits = listOf(CategoryLimit("l2", "fuel", "b1", rs(5_000), null, "hdfc"), CategoryLimit("l1", "food", "b1", rs(15_000), null, "hdfc"), CategoryLimit("lx", "food", "other", 1, null, "hdfc"))

    @Test fun docIdNamesOwnerAndBudget() = assertEquals("me-b1", SharedBudgets.docId(ME, "b1"))

    @Test fun roundTripKeepsTheBudgetAndDropsTheOwnersAccountList() {
        val b = budget(accounts = listOf("hdfc"), categories = listOf("food", "fuel"), filters = listOf(BudgetFilter.INCLUDE_INCOME)).copy(rollover = true, colour = "teal")
        val doc = SharedBudgets.toDocument(ME, b, limits, 1_700_000_000_000L)
        val back = SharedBudgets.fromDocument(doc)
        assertNotNull(back)
        assertEquals(ME, back.ownerUid)
        assertNull(back.editorUid)
        assertNull(back.budget.accountIds)
        assertEquals(b.copy(accountIds = null, modifiedAtMs = 1_700_000_000_000L, accountId = ""), back.budget.copy(createdAtMs = b.createdAtMs, pinned = false))
        assertEquals(listOf("l1", "l2"), back.limits.map { it.id }, "only this budget's limits, in a fixed order")
        assertEquals(rs(15_000), back.limits.first().amount)
    }

    @Test fun sameBudgetAlwaysWritesTheSameDocument() {
        val b = budget()
        assertEquals(SharedBudgets.toDocument(ME, b, limits, 5L), SharedBudgets.toDocument(ME, b, limits.reversed(), 5L))
    }

    @Test fun brokenDocumentsAreRefused() {
        val ok = SharedBudgets.toDocument(ME, budget(), emptyList(), 5L)
        assertNotNull(SharedBudgets.fromDocument(ok))
        assertNull(SharedBudgets.fromDocument(ok - "ownerUid"))
        assertNull(SharedBudgets.fromDocument(ok - "_u"))
        assertNull(SharedBudgets.fromDocument(ok - "payload"))
        @Suppress("UNCHECKED_CAST") val p = ok["payload"] as Map<String, Any?>
        assertNull(SharedBudgets.fromDocument(ok + ("payload" to (p - "amountPaise"))))
        assertNull(SharedBudgets.fromDocument(ok + ("payload" to (p - "startMs"))))
    }

    // ---- edits

    private val original = SharedBudgets.fromDocument(SharedBudgets.toDocument(ME, budget(categories = listOf("food")), limits, 1_000L))!!

    @Test fun anEditChangesOnlyAmountCategoriesAndLimits() {
        val edited = SharedBudgets.applyEdit(original, rs(70_000), listOf("food", "fuel"), null, listOf(CategoryLimit("n1", "food", "zzz", rs(20_000), null, "")), WIFE, 5_000L)
        assertEquals(rs(70_000), edited.budget.amount)
        assertEquals(listOf("food", "fuel"), edited.budget.categoryIds)
        assertEquals(original.budget.name, edited.budget.name)
        assertEquals(original.budget.startMs, edited.budget.startMs)
        assertEquals(original.budget.repeat, edited.budget.repeat)
        assertEquals(listOf("b1"), edited.limits.map { it.budgetId }, "limits are tied to this budget whatever the editor sent")
        assertEquals(WIFE, edited.editorUid)
        assertEquals(5_000L, edited.updatedAtMs)
    }

    @Test fun anEditIsAlwaysNewerThanTheCopyItStartedFrom() {
        assertEquals(2_001L, SharedBudgets.editTime(10L, 2_000L))
        assertEquals(9_000L, SharedBudgets.editTime(9_000L, 2_000L))
        assertTrue(SharedBudgets.editStillValid(2_000L, 2_000L))
        assertFalse(SharedBudgets.editStillValid(2_001L, 2_000L), "somebody wrote first")
    }

    @Test fun ownerTakesAMembersEditOnceAndOnlyOnce() {
        val local = budget(accounts = listOf("hdfc"), categories = listOf("food")).copy(pinned = true, sortOrder = 3, modifiedAtMs = 1_000L)
        val localLimits = listOf(CategoryLimit("l1", "food", "b1", rs(15_000), 1_000L, "hdfc"))
        val edited = SharedBudgets.applyEdit(original, rs(70_000), listOf("food", "fuel"), null, listOf(CategoryLimit("n1", "fuel", "b1", rs(9_000), null, "")), WIFE, 5_000L)
        assertTrue(SharedBudgets.isPendingEdit(edited, local))
        val (taken, takenLimits) = SharedBudgets.takeEdit(local, localLimits, edited)
        assertEquals(rs(70_000), taken.amount)
        assertEquals(listOf("hdfc"), taken.accountIds, "my accounts stay")
        assertTrue(taken.pinned)
        assertEquals(3, taken.sortOrder)
        assertEquals(listOf("n1"), takenLimits.map { it.id })
        assertEquals("hdfc", takenLimits.single().accountId)
        assertFalse(SharedBudgets.isPendingEdit(edited, taken), "taken, so not pending again")
    }

    @Test fun myOwnUploadIsNeverAnEdit() {
        val mine = SharedBudgets.fromDocument(SharedBudgets.toDocument(ME, budget(), limits, 9_000L))!!
        assertFalse(SharedBudgets.isPendingEdit(mine, budget().copy(modifiedAtMs = 1L)))
        val ownerNamedAsEditor = mine.copy(editorUid = ME)
        assertFalse(SharedBudgets.isPendingEdit(ownerNamedAsEditor, budget().copy(modifiedAtMs = 1L)))
    }
}
