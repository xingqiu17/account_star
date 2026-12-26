package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.BankPreset

data class SmsNotificationMatch(val bankCode: String?, val senderKey: String?)

object BankCatalog {
    private val cardPackages = mapOf(
        "ICBC" to "com.icbc.elife",
        "CCB" to "com.ccb.longzhifu",
        "BOC" to "com.forms",
        "BOCOM" to "com.bankcomm.maidanba",
        "PSBC" to "com.yitong.mbank.psbc.creditcard",
        "CMB" to "com.cmbchina.ccd.pluto.cmbActivity",
        "CIB" to "com.cib.xyk",
        "CMBC" to "com.cmbc.cc.mbank",
        "CITIC" to "com.citiccard.mobilebank",
        "SPDB" to "com.spdbccc.app",
        "CEB" to "com.cebbank.creditcard",
        "CGB" to "com.cs_credit_bank",
        "HXB" to "com.hxb.xyk",
        "BOB" to "com.bankofbeijing.creditcard",
        "BOS" to "com.bankofshanghai.creditcard"
    )

    val presets = listOf(
        bank("ICBC", "中国工商银行", "95588", "com.icbc", "工行", "工商银行", "工银信使", "工银融e联"),
        bank("CCB", "中国建设银行", "95533", "com.chinamworld.main", "建行", "建设银行", "建行龙卡"),
        bank("ABC", "中国农业银行", "95599", "com.android.bankabc", "农行", "农业银行"),
        bank("BOC", "中国银行", "95566", "com.chinamworld.bocmbci", "中行"),
        bank("BOCOM", "交通银行", "95559", "com.bankcomm.Bankcomm", "交行"),
        bank("PSBC", "中国邮政储蓄银行", "95580", "com.yitong.mbank.psbc", "邮储", "邮储银行"),
        bank("CMB", "招商银行", "95555", "cmb.pb", "招行"),
        bank("CIB", "兴业银行", "95561", "com.cib.cibmb", "兴业"),
        bank("CMBC", "中国民生银行", "95568", "cn.com.cmbc.newmbank", "民生", "民生银行"),
        bank("CITIC", "中信银行", "95558", "com.ecitic.bank.mobile", "中信"),
        bank("PAB", "平安银行", "95511", "com.pingan.paces.ccms", "平安"),
        bank("SPDB", "浦发银行", "95528", "cn.com.spdb.mobilebank.per", "浦发", "上海浦东发展银行"),
        bank("CEB", "中国光大银行", "95595", "com.cebbank.mobile.cemb", "光大", "光大银行"),
        bank("CGB", "广发银行", "95508", "com.cgbchina.mobilebank", "广发"),
        bank("HXB", "华夏银行", "95577", "com.hxb.mobile.client", "华夏"),
        bank("BOB", "北京银行", "95526", "com.bankofbeijing.mobilebanking", "北京银行"),
        bank("BOS", "上海银行", "95594", "com.bankofshanghai.personal", "上海银行")
    )

    private val senderPattern = Regex("[0-9]{3,20}")
    private val gatewayPattern = Regex("106[0-9]{4,}")
    private val titleParts = Regex("[+0-9-]+|[^+0-9()（）\\s-]+")

    fun normalizeSender(sender: String) =
        sender.filterNot { it.isWhitespace() || it == '-' }.removePrefix("+86")

    fun isValidCustomSender(sender: String) = senderPattern.matches(sender)

    fun matchSmsNotification(
        title: String,
        body: String,
        customSenders: Set<String>
    ): SmsNotificationMatch? {
        val (numbers, labels) = titleParts.findAll(title).map { it.value }
            .partition { it.first() in "0123456789+-" }
        val number = normalizeSender(numbers.joinToString("")).takeIf(::isValidCustomSender)
        val numbered = presets.find { number in it.smsPrefixes }
        val mixed = labels.isNotEmpty() && numbers.isNotEmpty()
        val invalidTitle = mixed &&
            (numbered == null || labels.singleOrNull() !in numbered.smsSignatures)
        val senders = numbers.map(::normalizeSender)
        val banks = presets.filter { bank ->
            bank == numbered || senders.any { it in bank.smsPrefixes } ||
                labels.any { it in bank.smsSignatures } || bank.hasSignature(body)
        }
        val bank = banks.singleOrNull()
        val custom = number != null && customSenders.any { normalizeSender(it) == number }
        val recognized = bank != null || (banks.isEmpty() && custom)
        if (invalidTitle || !recognized) return null
        return SmsNotificationMatch(bank?.code, number ?: bank?.smsPrefixes?.singleOrNull())
    }

    fun matchPackage(packageName: String) = presets.find { packageName in it.packageNames }

    fun matchSms(sender: String, body: String): BankPreset? {
        val normalized = normalizeSender(sender)
        return presets.find { normalized in it.smsPrefixes }
            ?: presets.singleOrNull { bank ->
                senderPattern.matches(normalized) &&
                    bank.smsPrefixes.any { normalized.startsWith(it) } &&
                    bank.hasSignature(body)
            }
            ?: presets.takeIf { gatewayPattern.matches(normalized) }
                ?.singleOrNull { it.hasSignature(body) }
    }

    private fun BankPreset.hasSignature(body: String) =
        smsSignatures.any { "【$it】" in body || "[$it]" in body }

    private fun bank(
        code: String,
        name: String,
        sender: String,
        packageName: String,
        vararg aliases: String
    ) = BankPreset(
        code,
        name,
        setOf(sender),
        setOf(name, *aliases).flatMap { listOf(it, "${it}信用卡") }.toSet(),
        setOfNotNull(packageName, cardPackages[code]),
        aliases.first()
    )
}
