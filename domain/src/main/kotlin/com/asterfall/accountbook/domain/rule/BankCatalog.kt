package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.BankPreset

object BankCatalog {
    val presets = listOf(
        bank("ICBC", "中国工商银行", "95588", "com.icbc", "工商银行", "工行"),
        bank("CCB", "中国建设银行", "95533", "com.chinamworld.main", "建设银行", "建行"),
        bank("ABC", "中国农业银行", "95599", "com.android.bankabc", "农业银行", "农行"),
        bank("BOC", "中国银行", "95566", "com.chinamworld.bocmbci", "中行"),
        bank("BOCOM", "交通银行", "95559", "com.bankcomm.Bankcomm", "交行"),
        bank("PSBC", "中国邮政储蓄银行", "95580", "com.yitong.mbank.psbc", "邮储银行", "邮储"),
        bank("CMB", "招商银行", "95555", "cmb.pb", "招行"),
        bank("CIB", "兴业银行", "95561", "com.cib.cibmb", "兴业"),
        bank("CMBC", "中国民生银行", "95568", "cn.com.cmbc.newmbank", "民生银行", "民生"),
        bank("CITIC", "中信银行", "95558", "com.ecitic.bank.mobile", "中信"),
        bank("PAB", "平安银行", "95511", "com.pingan.paces.ccms", "平安"),
        bank("SPDB", "浦发银行", "95528", "cn.com.spdb.mobilebank.per", "上海浦东发展银行", "浦发"),
        bank("CEB", "中国光大银行", "95595", "com.cebbank.mobile.cemb", "光大银行", "光大"),
        bank("CGB", "广发银行", "95508", "com.cgbchina.mobilebank", "广发"),
        bank("HXB", "华夏银行", "95577", "com.hxb.mobile.client", "华夏"),
        bank("BOB", "北京银行", "95526", "com.bankofbeijing.mobilebanking"),
        bank("BOS", "上海银行", "95594", "com.bankofshanghai.personal")
    )

    private val senderPattern = Regex("[0-9]{3,20}")
    private val gatewayPattern = Regex("106[95][0-9]+")

    fun isValidCustomSender(sender: String) = senderPattern.matches(sender)

    fun matchPackage(packageName: String) = presets.find { packageName in it.packageNames }

    fun matchSms(sender: String, body: String): BankPreset? {
        val direct = presets.find { sender in it.smsPrefixes }
        if (direct != null || !gatewayPattern.matches(sender)) return direct
        return presets.singleOrNull { bank -> bank.smsSignatures.any { "【$it】" in body } }
    }

    private fun bank(
        code: String,
        name: String,
        sender: String,
        packageName: String,
        vararg aliases: String
    ) = BankPreset(code, name, setOf(sender), setOf(name, *aliases), setOf(packageName))
}
