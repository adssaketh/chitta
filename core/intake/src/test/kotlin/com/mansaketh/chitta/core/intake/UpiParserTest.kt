package com.mansaketh.chitta.core.intake

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** All text here is invented. No real names, ids or account digits. */
class UpiParserTest {
    private val zone = ZoneId.of("Asia/Kolkata")

    private val phonePe = """
        Transaction Successful
        ₹697.43
        Paid to
        TEST CAFE
        testcafe@okbank
        Transfer Details
        Message
        lunch
        PhonePe Transaction ID
        T2611071234567890123
        Debited from
        XX1234
        ₹697.43
        UTR: 600000000001
        3:45 pm on 07 Nov 2026
    """.trimIndent()

    @Test fun phonePeScreenshotReadsExactPaiseAndFields() {
        val e = UpiParser.parsePhonePeScreenshot(phonePe)!!
        assertEquals(69743L, e.amountPaise)
        assertTrue(e.isExpense)
        assertFalse(e.amountUnconfirmed)
        assertEquals("Test Cafe", e.party)
        assertEquals(LocalDateTime.of(2026, 11, 7, 15, 45), e.date)
        assertEquals("600000000001", e.utr)
        assertEquals("lunch", e.message)
        assertEquals("1234", e.accountDigits.takeLast(4))
        assertEquals("T2611071234567890123", e.txnId)
    }

    @Test fun receivedPaymentIsIncome() {
        val e = UpiParser.parsePhonePeScreenshot("Transaction Successful\n₹1,200.00\nReceived from\nTEST SENDER\n₹1,200.00\n9:05 am on 08 Nov 2026")!!
        assertFalse(e.isExpense)
        assertEquals(120000L, e.amountPaise)
    }

    @Test fun failedOrDatelessPagesAreRefused() {
        assertNull(UpiParser.parsePhonePeScreenshot("Transaction Failed\n₹10\nPaid to\nX\n1:00 pm on 07 Nov 2026"))
        assertNull(UpiParser.parsePhonePeScreenshot("Transaction Successful\n₹10\nPaid to\nTEST"))
    }

    private fun page(top: String, bottom: String = top) =
        "Transaction Successful\n10:28 am on 10 Aug 2026\nPaid to\nZEPTO MARKETPLACE\n$top\nTransfer Details\nPhonePe Transaction ID\nT2608101028407665245203\nDebited from\nXXXXXX1327\n$bottom\nUTR: 452778932757"

    @Test fun rupeeSignReadAsSevenIsDroppedWhenTwoLinesAgree() {
        // Phase 13: "₹99" came out as "799" on both lines (the Zepto page); no rupee sign anywhere
        val e = UpiParser.parsePhonePeScreenshot(page("799"))!!
        assertEquals(9900L, e.amountPaise)
        assertFalse(e.amountUnconfirmed)
        // "₹6,115" as "76,115" and "₹286" as "7286"
        assertEquals(611500L, UpiParser.parsePhonePeScreenshot(page("76,115"))!!.amountPaise)
        assertEquals(28600L, UpiParser.parsePhonePeScreenshot(page("7286"))!!.amountPaise)
        assertEquals(53466L, UpiParser.parsePhonePeScreenshot(page("7534.66"))!!.amountPaise)
        assertFalse(UpiParser.parsePhonePeScreenshot(page("7534.66"))!!.amountUnconfirmed)
    }

    @Test fun sevenWithACommaOrPointIsARealDigit() {
        assertEquals(728600L, UpiParser.parsePhonePeScreenshot(page("7,286"))!!.amountPaise)
        assertEquals(750L, UpiParser.parsePhonePeScreenshot(page("7.50"))!!.amountPaise)
    }

    @Test fun oneUnsignedLineAloneStillNeedsACheck() {
        val e = UpiParser.parsePhonePeScreenshot("Transaction Successful\n799\nPaid to\nTEST SHOP\n1:00 pm on 07 Nov 2026")!!
        assertEquals(9900L, e.amountPaise)
        assertTrue(e.amountUnconfirmed)
        // two lines that disagree can be trusted even less
        assertTrue(UpiParser.parsePhonePeScreenshot(page("799", "7150"))!!.amountUnconfirmed)
    }

    @Test fun signedAmountsFromRealPagesAreExact() {
        assertEquals(236564L, UpiParser.parsePhonePeScreenshot(page("₹2,365.64"))!!.amountPaise)
        assertEquals(53466L, UpiParser.parsePhonePeScreenshot(page("₹534.66"))!!.amountPaise)
        assertEquals(611500L, UpiParser.parsePhonePeScreenshot(page("₹6,115"))!!.amountPaise)
    }

    @Test fun knownAccountWithNoWalletGoesIntoTheAccountOfThatName() {
        val known = KnownAccounts.parse("""{"version":1,"accounts":[{"key":"sbi:savings:1327","name":"Saketh - SBI Savings"}]}""")
        val row = UpiParser.toRow(UpiParser.parsePhonePeScreenshot(page("799"))!!, known, java.time.ZoneId.of("Asia/Kolkata"))
        assertEquals("Saketh - SBI Savings", row.walletName)
        assertTrue(row.tickByDefault)
    }

    @Test fun disagreeingSignedAmountsNeedACheck() {
        val e = UpiParser.parsePhonePeScreenshot("Transaction Successful\n₹100\nPaid to\nTEST SHOP\n₹900\n1:00 pm on 07 Nov 2026")!!
        assertTrue(e.amountUnconfirmed)
    }

    @Test fun anIdIsNeverTakenAsTheAmount() {
        // 600000000001 is above the plausible limit, so only ₹50 can be the amount
        val e = UpiParser.parsePhonePeScreenshot("Transaction Successful\n₹50\nPaid to\nTEST SHOP\nUTR ₹600000000001\n₹50\n1:00 pm on 07 Nov 2026")!!
        assertEquals(5000L, e.amountPaise)
    }

    @Test fun googlePayStylePageIsReadByTheOtherAppsReader() {
        val text = "Completed\n₹250\nTo TEST STORE\nUPI transaction ID\n600000000002\n7 Nov 2026, 4:10 pm\nGoogle Pay\nXXXX 4321"
        val e = UpiParser.parseScreenshot(text)!!
        assertEquals("Google Pay", e.app)
        assertEquals(25000L, e.amountPaise)
        assertEquals("Test Store", e.party)
        assertEquals("600000000002", e.utr)
        assertEquals(LocalDateTime.of(2026, 11, 7, 16, 10), e.date)
    }

    @Test fun statementTextGivesEachPaymentItsOwnBlock() {
        val text = """
            Nov 07, 2026
            03:45 PM
            Paid to TEST CAFE DEBIT ₹120.50
            Transaction ID T1234567890
            UTR No: 600000000003
            Nov 06, 2026
            Received from TEST SENDER CREDIT ₹1,000
            Nov 05, 2026
            Paid to FAILED SHOP DEBIT ₹5 FAILED
        """.trimIndent()
        val list = UpiParser.parseStatementText(text)
        assertEquals(2, list.size)
        assertEquals(12050L, list[0].amountPaise)
        assertTrue(list[0].isExpense)
        assertEquals("Test Cafe", list[0].party)
        assertFalse(list[1].isExpense)
        assertEquals(100000L, list[1].amountPaise)
    }

    @Test fun csvIsReadByColumnNamesWithDebitAndCreditColumns() {
        val csv = "Date,Time,Details,Debit,Credit,Status\n07/11/2026,03:45 PM,Paid to TEST CAFE,120.50,,SUCCESS\n06-11-2026,10:00,Received from TEST SENDER,,\"1,000.00\",SUCCESS\n05/11/2026,09:00,Paid to X,5,,FAILED\n"
        val list = UpiParser.parseCsv(csv)
        assertEquals(2, list.size)
        assertEquals(12050L, list[0].amountPaise)
        assertTrue(list[0].isExpense)
        assertEquals(LocalDateTime.of(2026, 11, 7, 15, 45), list[0].date)
        assertEquals(100000L, list[1].amountPaise)
        assertFalse(list[1].isExpense)
        assertEquals(emptyList(), UpiParser.parseCsv("hello,world\n1,2"))
    }

    @Test fun moreThanTwoDecimalsRoundHalfEven() {
        val csv = "Date,Amount,Type\n07/11/2026,10.005,DEBIT\n07/11/2026,10.015,DEBIT\n"
        assertEquals(listOf(1000L, 1002L), UpiParser.parseCsv(csv).map { it.amountPaise })
    }

    @Test fun bestReadingPrefersSignedThenMostVotesThenEarlier() {
        val a = UpiParser.parsePhonePeScreenshot(phonePe)!!
        val unsigned = a.copy(amountPaise = 99900, amountUnconfirmed = true)
        val other = a.copy(amountPaise = 12300)
        assertEquals(69743L, UpiParser.chooseBestReading(listOf(unsigned, unsigned, a))!!.amountPaise)
        assertEquals(69743L, UpiParser.chooseBestReading(listOf(a, other))!!.amountPaise) // tie: the earlier
        assertEquals(69743L, UpiParser.chooseBestReading(listOf(null, other, a, a))!!.amountPaise)
        assertEquals(99900L, UpiParser.chooseBestReading(listOf(unsigned))!!.amountPaise)
        assertNull(UpiParser.chooseBestReading(listOf(null, null)))
    }

    @Test fun rowsHaveStableIdsAndTheSamePaymentCountsOnce() {
        val e = UpiParser.parsePhonePeScreenshot(phonePe)!!
        val known = KnownAccounts.parse("""{"accounts":[{"key":"axis:account:1234","name":"Axis 1234","wallet":"Axis"}]}""")
        val r = UpiParser.toRow(e, known, zone)
        assertEquals("pp-T2611071234567890123", r.sourceId)
        assertEquals("Axis", r.walletName)
        assertTrue(r.knownAccount)
        assertTrue(r.isUpi)
        assertEquals(1, UpiParser.toIntake(listOf(e, e), known, zone).rows.size)
        assertEquals(1, UpiParser.toIntake(listOf(e, e), known, zone).skipped)
        val unknown = UpiParser.toRow(e, KnownAccounts.EMPTY, zone)
        assertEquals("Account ••1234", unknown.accountName)
        assertNotNull(unknown.note)
    }
}
