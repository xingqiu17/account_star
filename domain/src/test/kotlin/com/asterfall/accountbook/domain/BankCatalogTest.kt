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
        listOf("106812", "1069a", "1065", " 95588").forEach {
            assertNull(BankCatalog.matchSms(it, "【工商银行】"))
        }
        listOf("工商银行", "【工商银行活动】", "【工商银行】【招商银行】").forEach {
            assertNull(BankCatalog.matchSms("106995588", it))
        }
    }

    @Test
    fun customSendersAreThreeToTwentyAsciiDigits() {
        listOf("001", "0".repeat(20)).forEach { assertTrue(BankCatalog.isValidCustomSender(it)) }
        listOf("12", "1".repeat(21), "１２３", "+123", "123 ").forEach {
            assertFalse(BankCatalog.isValidCustomSender(it))
        }
    }
}
