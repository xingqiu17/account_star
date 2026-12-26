package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.rule.BankCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BankCatalogTest {
    @Test
    fun presetsResolveByExactSenderAndPackageOnly() {
        val senders = "95588 95533 95599 95566 95559 95580 95555 95561 95568 95558 " +
            "95511 95528 95595 95508 95577 95526 95594"
        assertEquals(senders.split(' '), BankCatalog.presets.map { it.smsPrefixes.single() })
        BankCatalog.presets.forEach { bank ->
            val sender = bank.smsPrefixes.single()
            assertEquals(bank, BankCatalog.matchSms(sender, ""))
            assertNull(BankCatalog.matchSms("1$sender", "【${bank.displayName}】"))
            assertNull(BankCatalog.matchSms("${sender}1", ""))
            bank.packageNames.forEach { assertEquals(bank, BankCatalog.matchPackage(it)) }
        }
        assertEquals("CMB", BankCatalog.matchPackage("cmb.pb")?.code)
        assertNull(BankCatalog.matchPackage("cmb.pb.test"))
    }

    @Test
    fun gatewayRequiresBothNumericPrefixAndUnambiguousSignature() {
        assertEquals("CCB", BankCatalog.matchSms("10691234", "支出【建设银行】")?.code)
        assertEquals("CCB", BankCatalog.matchSms("10691234", "支出[建设银行]")?.code)
        assertEquals("BOB", BankCatalog.matchSms("+8695526", "")?.code)
        assertEquals("BOB", BankCatalog.matchSms("9552601", "【北京银行】支出")?.code)
        assertEquals("ICBC", BankCatalog.matchSms("10651234", "【中国工商银行】支出")?.code)
        assertEquals("ICBC", BankCatalog.matchSms("10681234", "【工银信使】")?.code)
        assertEquals("CCB", BankCatalog.matchSms("1061234", "【建行龙卡】")?.code)
        assertNull(BankCatalog.matchSms("1061234", "【工银融e联】【招行信用卡】"))
        assertEquals("CMB", BankCatalog.matchPackage("com.cmbchina.ccd.pluto.cmbActivity")?.code)
        listOf("106812", "1069a", "1065", "x95588").forEach {
            assertNull(BankCatalog.matchSms(it, "【工商银行】"))
        }
        listOf("工商银行", "【工商银行活动】", "【工商银行】【招商银行】").forEach {
            assertNull(BankCatalog.matchSms("106995588", it))
        }
    }

    @Test
    fun notificationAcceptsSmartTitlesAndSignaturesButRejectsConflicts() {
        BankCatalog.presets.forEach { bank ->
            val number = bank.smsPrefixes.single()
            val title = " +86 ${number.take(2)}-${number.drop(2)} "
            assertEquals(bank, BankCatalog.matchSms(title, ""))
            val match = BankCatalog.matchSmsNotification(title, "", emptySet())
            assertEquals(number, match?.senderKey)
            assertEquals(bank.code, match?.bankCode)
            assertEquals(match, BankCatalog.matchSmsNotification(bank.shortName, "", emptySet()))
            val body = "【${bank.displayName}】支出"
            assertEquals(match, BankCatalog.matchSmsNotification("短信", body, emptySet()))
            assertNull(BankCatalog.matchSms("短信", body))
        }
        listOf("95588", "工行", "短信").forEach {
            assertNull(BankCatalog.matchSmsNotification(it, "【招行】【工行】", emptySet()))
        }
        assertNull(BankCatalog.matchSmsNotification("+86 955-88", "【招行】", emptySet()))
    }

    @Test
    fun mixedNotificationTitlesRequireConsistentBankIdentity() {
        val expected = BankCatalog.matchSmsNotification("95555", "", emptySet())
        for (title in listOf("95555 招商银行", "95555 (招商银行)", "+86 955-55（招行）")) {
            assertEquals(expected, BankCatalog.matchSmsNotification(title, "支出", emptySet()))
            assertNull(BankCatalog.matchSmsNotification(title, "【工行】支出", emptySet()))
        }
        assertNull(BankCatalog.matchSmsNotification("95555 工商银行", "", emptySet()))
        assertNull(BankCatalog.matchSmsNotification("95555x", "", emptySet()))
    }

    @Test
    fun nameFirstTitlesRejectConflictingNumbersAndSignatures() {
        val expected = BankCatalog.matchSmsNotification("95555", "", emptySet())
        for (title in listOf("招商银行（95555）", "招商银行 95555", "招行 (+86 955-55)")) {
            assertEquals(expected, BankCatalog.matchSmsNotification(title, "支出12元", emptySet()))
            assertNull(BankCatalog.matchSmsNotification(title, "【工商银行】支出12元", emptySet()))
        }
        for (title in listOf("工商银行（95555）", "工商银行 招商银行", "95555 95588")) {
            assertNull(BankCatalog.matchSmsNotification(title, "【招商银行】", emptySet()))
        }
    }

    @Test
    fun customNotificationRequiresExactNormalizedNumber() {
        val custom = setOf("+86 123-45")
        val match = BankCatalog.matchSmsNotification("123 45", "", custom)
        assertEquals("12345", match?.senderKey)
        assertNull(match?.bankCode)
        assertNull(BankCatalog.matchSmsNotification("123456", "", custom))
        assertNull(BankCatalog.matchSmsNotification("12345", "", emptySet()))
        assertFalse(BankCatalog.isValidCustomSender(custom.single()))
    }

    @Test
    fun customSendersAreThreeToTwentyAsciiDigits() {
        listOf("001", "0".repeat(20)).forEach { assertTrue(BankCatalog.isValidCustomSender(it)) }
        listOf("12", "1".repeat(21), "１２３", "+123", " 123", "123 ", "12-3", "1 23").forEach {
            assertFalse(BankCatalog.isValidCustomSender(it))
        }
    }
}
