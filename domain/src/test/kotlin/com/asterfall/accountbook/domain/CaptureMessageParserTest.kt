package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.ProxyTarget
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.TransactionType.EXPENSE
import com.asterfall.accountbook.domain.model.TransactionType.INCOME
import com.asterfall.accountbook.domain.rule.BankCatalog
import com.asterfall.accountbook.domain.rule.CaptureMessageParser
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureMessageParserTest {
    private val now = Instant.parse("2026-12-31T16:00:00Z")
    private val parser = CaptureMessageParser(LedgerCalendar(Clock.fixed(now, ZoneOffset.UTC)))
    private val wechat = RawCaptureSignal(
        CaptureChannel.WECHAT_NOTIFICATION,
        "com.tencent.mm",
        "微信支付",
        "",
        now.toEpochMilli()
    )
    private val alipay = wechat.copy(channel = CaptureChannel.ALIPAY_NOTIFICATION, title = "支付宝")
    private val sms = wechat.copy(channel = CaptureChannel.BANK_SMS, title = "", bankCode = "CMB")

    @Test
    fun bankMovementsKeepDirectionAndDiscardBalanceAndDiscount() {
        BankCatalog.presets.forEach { bank ->
            val source = sms.copy(bankCode = bank.code)
            val app = source.copy(channel = CaptureChannel.BANK_APP_NOTIFICATION)
            val paid = parse("【${bank.displayName}】信用卡交易人民币-35.00，可用额度500元", source)
            assertEquals("${bank.shortName}卡支出", paid.name)
            assertEquals(3500L, paid.amountFen)
            val salary = parse("收入(工资)人民币6,000.00，余额7,200.00，登录手机银行查明细", app)
            assertEquals("${bank.shortName}卡收入", salary.name)
            assertEquals(600000L, salary.amountFen)
        }
        assertEquals(INCOME, parse("人民币+5000.00").type)
        assertEquals(EXPENSE, parse("金额：-128.50元").type)
        assertEquals("张三", parse("来账发生额(人民币)128.00元，对方：张三").name)
        assertEquals("美团", parse("刷卡（财付通-美团）RMB28.50，优惠2元").name)
        listOf("支出人民币+35.00", "收入-35元", "尾号-1234元", "交易2026-12-20元").forEach {
            assertNull(it, parser.parse(sms.copy(body = it)))
        }
    }

    @Test
    fun bankVerbsAndAmountsWithSummaries() {
        val incoming = "来账 代发 工资 结息 分红 报销 奖金 冲正 退税"
        val outgoing = "刷卡 取款 取现 扣收 划扣 缴款 缴费 网银在线 快捷交易 POS消费 银联代付"
        incoming.split(' ').forEach {
            assertEquals(INCOME, parse("$it（摘要）CNY+500.00，交易后余额1,234.00").type)
        }
        outgoing.split(' ').forEach {
            assertEquals(EXPENSE, parse("$it（摘要）RMB-12.34，可用余额人民币500").type)
        }
    }

    @Test
    fun walletNotificationsWithPointsOrPaymentMethodKeepActualPayment() {
        val reminder = alipay.copy(title = "交易提醒")
        val text = "你有一笔 18.50 元的支出，点击领取35个支付宝积分。"
        assertEquals(1850L, parse(text, reminder).amountFen)
        assertEquals(INCOME, parse("您有一笔 7.50 元的收入，点击查看详情。", reminder).type)
        assertNull(parser.parse(reminder.copy(body = text + "待支付")))
        for (source in listOf(wechat, alipay)) {
            val result = parse("支付成功 原价20元 已优惠¥1.50 实付¥18.50 商户名称：合成店 支付方式：零钱", source)
            assertEquals(1850L, result.amountFen)
            assertEquals("合成店", result.name)
            assertEquals(INCOME, parse("收款到账￥9.00，付款方式：银行卡", source).type)
            assertEquals(200L, parse("退款到账￥2，原实付金额￥20", source).amountFen)
            assertNull(parser.parse(source.copy(body = "支付成功 ¥20，实付¥18，实付¥19")))
        }
    }

    @Test
    fun walletPaymentVariantsNeedSettledEvidence() {
        assertEquals(EXPENSE, parse("消费成功 15元", alipay).type)
        assertEquals(INCOME, parse("微信支付收款到账 ¥66.00", wechat).type)
        assertEquals(INCOME, parse("微信支付：收款到账 ¥66.00", wechat.copy(title = "微信")).type)
        assertEquals(EXPENSE, parse("已向合成店付款 9.90元", alipay).type)
        assertEquals(INCOME, parse("微信紅包 已存入零錢 ¥8.88", wechat).type)
        for (body in listOf("支付成功1元", "合成甲：微信支付：支付成功1元", "微信支付：请付款1元")) {
            assertNull(body, parser.parse(wechat.copy(title = "微信", body = body)))
        }
    }

    @Test
    fun settledReceiptsOnBothPaymentChannels() {
        val service = wechat.copy(title = "服务通知")
        assertNull(parser.parse(service.copy(body = "付款成功12元")))
        assertEquals(EXPENSE, parse("微信支付成功12元", service).type)
        assertEquals(EXPENSE, parse("微信转账成功12元", service).type)
        assertEquals(INCOME, parse("微信退款到账12元", service).type)
        assertEquals(INCOME, parse("收款到账12元", wechat.copy(title = "微信收款商业版")).type)
        assertEquals(2850L, parse("支付成功 28.50 元（立减 1.50 元）", alipay).amountFen)
        assertNull(parser.parse(alipay.copy(body = "立减活动，支付成功10元")))
    }

    @Test
    fun ownBankCardIsNotATransferUnlessMoneyMovesToIt() {
        val expense = parse("本人银行卡尾号0000消费1.00元，交易对方：测试店")
        assertEquals(EXPENSE, expense.type)
        assertEquals(100L, expense.amountFen)
        assertNull(parser.parse(alipay.copy(body = "转账成功￥1.00，转账到我的银行卡")))
    }

    @Test
    fun settledPaymentsCanIncludeAuxiliaryLimitButYieldAndLimitNoticesCannot() {
        for (label in listOf("剩余额度", "可用额度")) {
            val paid = parse("花呗支付成功1.00元，${label}900.00元", alipay)
            assertEquals(EXPENSE, paid.type)
            assertEquals(100L, paid.amountFen)
        }
        for (title in listOf("收益提醒", "基金收益", "今日收益", "定期收益", "累计收益", "额度调整", "额度到期", "可用额度查询")) {
            assertNull(title, parser.parse(alipay.copy(title = title, body = "1.00元已到账")))
        }
        assertNull(parser.parse(alipay.copy(body = "今日收益1.00元已到账")))
    }

    @Test
    fun alipaySummariesReturnsAndLimitsAreNotMovements() {
        for ((title, body) in listOf(
            "花呗账单" to "本月支出100元",
            "信用卡账单" to "已付款1.00元",
            "月账单" to "本月支出1.00元",
            "余额宝" to "昨日收益1.00元已到账",
            "余额宝" to "收益1.00元已到账",
            "理财收益" to "1.00元已到账",
            "额度提醒" to "1.00元已到账",
            "交易提醒" to "本月支出1.00元，已支付1.00元"
        )) {
            assertNull(title, parser.parse(alipay.copy(title = title, body = body)))
        }
    }

    @Test
    fun alipayTradeReminderRequiresSettledMovement() {
        val source = alipay.copy(title = "交易提醒")
        val body = "你有一笔1.00元的支出，点此查看详情。"
        val expense = parse(body, source)
        assertEquals(EXPENSE, expense.type)
        assertEquals(100L, expense.amountFen)
        assertEquals("支付宝支出", expense.name)
        val income = parse("你有一笔12.50元的收入，点此查看详情。", source)
        assertEquals(INCOME, income.type)
        assertEquals(1250L, income.amountFen)
        assertEquals("支付宝收入", income.name)
        listOf(
            "账单提醒", "聊天", "群消息", "优惠券", "待支付", "待确认", "处理中",
            "余额宝", "花呗还款", "提现", "本人互转"
        ).forEach { assertNull(it, parser.parse(source.copy(body = body + it))) }
    }

    private fun parse(body: String, source: RawCaptureSignal = sms) =
        requireNotNull(parser.parse(source.copy(body = body))) { body }

    @Test
    fun onlyOfficialSettledWechatMovements() {
        val chat = wechat.copy(title = "普通聊天")
        assertNull(parser.parse(chat.copy(body = "请向测试店付款20元")))
        assertNull(parser.parse(chat.copy(body = "付款成功20元")))
        listOf("将于明日扣款20元", "本次扣款20元失败", "请向测试店付款20元", "收入并支出20元").forEach {
            assertNull(it, parser.parse(wechat.copy(body = it)))
        }
        val receipt = parse("收到一笔付款20元", wechat)
        assertEquals(INCOME, receipt.type)
        assertEquals(2000L, receipt.amountFen)
    }

    @Test
    fun alipayRejectsChatFailuresAndScheduledPayments() {
        listOf("昨天消费20元", "付款20元未成功", "预约转账成功20元", "推广：支付成功20元立减").forEach {
            assertNull(it, parser.parse(alipay.copy(body = it)))
        }
        assertEquals(INCOME, parse("收到了一笔付款20元", alipay).type)
    }

    @Test
    fun wechatPaymentAndAlipayReceipt() {
        val paid = parse("你已向Star小店付款￥1,234.56", wechat)
        assertEquals(EXPENSE, paid.type)
        assertEquals(123456L, paid.amountFen)
        assertEquals("Star小店", paid.name)
        assertEquals("star小店", paid.normalizedName)
        val receipt = parse("个人收款到账 0.01元", alipay)
        assertEquals(INCOME, receipt.type)
        assertEquals(1L, receipt.amountFen)
        assertEquals("支付宝收款", receipt.name)
        assertFalse(receipt.hasMerchantName)
    }

    @Test
    fun titleCanSupplyDirectionAndBodySuppliesMerchant() {
        val result = parse("¥12.00\n收款方：测试商店", alipay.copy(title = "付款成功"))
        assertEquals("测试商店", result.name)
        assertEquals(EXPENSE, result.type)
        assertEquals("微信支付", parse("支付成功12元", wechat).name)
        assertEquals(INCOME, parse("12元已到账", wechat).type)
        assertNull(parser.parse(wechat.copy(body = "12元")))
        assertEquals("招行卡支出", parse("消费12元").name)
    }

    @Test
    fun bankAppAndSmsIgnoreBalancesCreditAndFees() {
        val app = sms.copy(channel = CaptureChannel.BANK_APP_NOTIFICATION, bankCode = "CCB")
        val result = parse("【建设银行】在测试超市消费人民币12.30元，可用额度9,999元", app)
        assertEquals("测试超市", result.name)
        assertEquals(1230L, result.amountFen)
        val income = parse("【工商银行】当前余额CNY900，工资入账RMB800，手续费1元", sms.copy(bankCode = "ICBC"))
        assertEquals(INCOME, income.type)
        assertEquals(80000L, income.amountFen)
        assertEquals(100L, parse("【招商银行】扣款1元，可用余额100元，手续费0.5元").amountFen)
        assertEquals(200L, parse("原价4元，实际付款2元", alipay).amountFen)
    }

    @Test
    fun bankAppPreservesSourceAndDistinguishesDirectFromProxy() {
        val app = sms.copy(channel = CaptureChannel.BANK_APP_NOTIFICATION, title = "招商银行")
        val payment = parse("尾号0000卡快捷支付支出CNY 7.50，交易对方：财付通", app)
        assertEquals("CMB", payment.bankCode)
        assertEquals(ProxyTarget.WECHAT, payment.proxyTarget)
        val abc = app.copy(title = "农业银行", bankCode = "ABC")
        val direct = parse("消费金额：人民币 16.50元，商户：测试书店，可用余额50元", abc)
        assertEquals("测试书店", direct.name)
        assertEquals(1650L, direct.amountFen)
        assertFalse(direct.isThirdPartyProxy)
    }

    @Test
    fun impossibleOrAmbiguousAmountsAreIgnored() {
        listOf(
            "消费12", "消费0元", "付款1.234元", "扣款￥1,23元", "消费100000000元", "动账9元",
            "消费1元，消费2元", "支出金额如下：1元、2元", "支出提醒，当前余额3元", "手续费1元"
        ).forEach { assertNull(it, parser.parse(sms.copy(body = it))) }
        assertEquals(9999999999L, parse("支出￥99,999,999.99").amountFen)
    }

    @Test
    fun rejectsForeignCurrencyEvenWithRmbEquivalent() {
        listOf("USD", "hkd", "EUR", "JPY", "GBP", "美元", "欧元", "日元", "英镑", "港币", "$", "€").forEach {
            assertNull(it, parser.parse(sms.copy(body = "消费$it 12，折合人民币80元")))
        }
    }

    @Test
    fun nonTransactionsAndNeutralFlowsAreIgnored() {
        listOf(
            "验证码", "动态码", "登录", "营销", "广告", "余额查询", "账单提醒", "充值", "提现",
            "零钱通转入", "余额宝转出", "信用卡还款", "花呗还款", "白条还款", "本人账户互转",
            "交易关闭", "交易失败", "退款申请中", "退款处理中", "发起退款", "预计到账"
        ).forEach { assertNull(it, parser.parse(wechat.copy(body = "$it，付款12元"))) }
        listOf(
            "支付成功\n-￥12.50\n花呗\n自动还款",
            "账单详情\n-￥12.50\n转账到本人银行卡",
            "账单详情\n-￥12.50\n交易状态\n已关闭",
            "账单详情\n-￥12.50\n失败"
        ).forEach { assertNull(it, parser.parse(alipay.copy(body = it))) }
        listOf(
            "您尾号0000卡转出至本人账户1000元",
            "您有100元刷卡金待使用",
            "取款失败，金额人民币500.00元",
            "缴费失败，金额人民币12元"
        ).forEach { assertNull(it, parser.parse(sms.copy(body = it))) }
    }

    @Test
    fun settledPartialRefundUsesRefundNotOriginalPayment() {
        val refund = parse("原付款100元，部分退款12.34元已到账", alipay)
        assertEquals(1234L, refund.amountFen)
        assertEquals(INCOME, refund.type)
        assertEquals(INCOME, parse("退款到账10元", wechat).type)
        assertNull(parser.parse(wechat.copy(body = "付款100元，已经部分退款")))
    }

    @Test
    fun redEnvelopesAndTransfersUseActualDirection() {
        listOf("收到红包", "收到转账", "商户收款", "转入").forEach {
            assertEquals(INCOME, parse("${it}8元", wechat).type)
        }
        assertEquals(EXPENSE, parse("向测试商店转账8元", wechat).type)
        assertEquals("测试商店", parse("付款给测试商店8.10元", alipay).name)
        listOf("发出红包", "发出转账", "转出").forEach {
            assertEquals(EXPENSE, parse("${it}8元", alipay).type)
        }
    }

    @Test
    fun explicitDatesAndBeijingMidnight() {
        val yesterday = LocalDate.of(2026, 12, 31)
        val beforeMidnight = sms.copy(timestampMillis = now.toEpochMilli() - 1)
        assertEquals(yesterday, parse("支出1元", beforeMidnight).transactionDate)
        assertEquals(yesterday.plusDays(1), parse("支出1元").transactionDate)
        listOf("2026-12-31", "2026年12月31日", "12月31日", "12-31").forEach {
            assertEquals(yesterday, parse("于$it 23:59支出1元").transactionDate)
        }
        assertEquals(LocalDate.of(2024, 2, 29), parse("2月29日入账3元").transactionDate)
    }

    @Test
    fun invalidAndFutureDatesAreNotReplacedByToday() {
        listOf("2027-01-02", "1999年12月31日", "2026-02-29", "4月31日").forEach {
            assertNull(it, parser.parse(sms.copy(body = "${it}付款1元")))
        }
        assertEquals(LedgerCalendar.FIRST_DATE, parse("2000-01-01消费1元").transactionDate)
    }

    @Test
    fun cleansControlsAndTruncatesByCodePoint() {
        val expected = "店".repeat(99) + "🌟"
        val result = parse("消费1元，商户名称： \u0000$expected🌟")
        assertEquals(expected, result.name)
        assertTrue(result.hasMerchantName)
    }

    @Test
    fun onlyBankWithoutRealMerchantCanBeProxy() {
        val targets = mapOf(
            "微信支付" to ProxyTarget.WECHAT,
            "财付通支付" to ProxyTarget.WECHAT,
            "支付宝" to ProxyTarget.ALIPAY,
            "网联" to ProxyTarget.GENERIC
        )
        targets.forEach { (label, target) ->
            val result = parse("消费1元，商户：$label")
            assertTrue(result.isThirdPartyProxy)
            assertEquals(target, result.proxyTarget)
        }
        assertEquals(ProxyTarget.ALIPAY, parse("在支付宝消费12元").proxyTarget)
        assertEquals(ProxyTarget.WECHAT, parse("在微信支付消费12元").proxyTarget)
        val named = parse("消费1元，商户：财付通-测试店")
        assertEquals("测试店", named.name)
        assertFalse(named.isThirdPartyProxy)
        assertEquals(ProxyTarget.NONE, parse("微信支付消费1元", wechat).proxyTarget)
        assertFalse(parse("刷卡消费1元").isThirdPartyProxy)
    }

    @Test
    fun stableKeyOrMinuteBucketHashesOnlyCanonicalFields() {
        val body = "消费12元，商户：Shop"
        val keyed = wechat.copy(stableEventKey = "id")
        val hash = parse(body, keyed).exactFingerprint
        assertEquals("25b9172d376a93f91ef187c8a1407af4ad2aef9d0dba8a8a8cbe81f290924c51", hash)
        val later = now.toEpochMilli() + 60_000
        assertEquals(hash, parse(body, keyed.copy(timestampMillis = later)).exactFingerprint)
        val bucket = parse(body, wechat).exactFingerprint
        assertEquals(bucket, parse(body, wechat.copy(timestampMillis = later - 1)).exactFingerprint)
        assertNotEquals(bucket, parse(body, wechat.copy(timestampMillis = later)).exactFingerprint)
        assertFalse(wechat.copy(body = body).toString().contains(body))
    }

    @Test
    fun bankProxyPaymentWithCounterpartyNameDoesNotFlipDirectionOrDrop() {
        val bob = sms.copy(sourceKey = "95526", bankCode = "BOB")
        val group = parse(
            "【北京银行】您账户0000于12月23日17:46通过财付通支付10.50元。活期余额20.00元。对方户名:群收款。",
            bob
        )
        assertEquals(EXPENSE, group.type)
        assertEquals(1050L, group.amountFen)
        assertEquals("群收款", group.name)

        val transfer = parse(
            "【北京银行】您账户0000于12月23日17:49通过财付通支付1.00元。活期余额2.55元。对方户名:微信转账。",
            bob
        )
        assertEquals(EXPENSE, transfer.type)
        assertEquals(100L, transfer.amountFen)
        assertEquals("微信转账", transfer.name)

        val store = parse(
            "【北京银行】您账户0000于12月23日17:56通过财付通支付11.90元。活期余额2.65元。对方户名:测试便利超市有限公司。",
            bob
        )
        assertEquals(EXPENSE, store.type)
        assertEquals(1190L, store.amountFen)
        assertEquals("测试便利超市有限公司", store.name)
        assertTrue(store.hasMerchantName)
        assertFalse(store.isThirdPartyProxy)
    }

    @Test
    fun bankSmsWithTailLoginOrHotlineOrBracketCurrencyStillParses() {
        val icbc = sms.copy(sourceKey = "95588", bankCode = "ICBC")
        val withLogin = parse(
            "【工商银行】您尾号0000卡12月23日18:01快捷支付支出(人民币)12.30元，余额(人民币)100.00元。详情请登录手机银行查看。",
            icbc
        )
        assertEquals(EXPENSE, withLogin.type)
        assertEquals(1230L, withLogin.amountFen)

        val withHotline = parse(
            "【建设银行】您尾号0000储蓄卡12月23日18:05支取人民币15.00元，活期余额85.00元，客服400-88-95533。",
            sms.copy(sourceKey = "95533", bankCode = "CCB")
        )
        assertEquals(EXPENSE, withHotline.type)
        assertEquals(1500L, withHotline.amountFen)
        assertEquals(LocalDate.of(2026, 12, 23), withHotline.transactionDate)

        val hotlineBeforeDate = parse(
            "【招商银行】客服400-88-95555提示：您尾号0000卡12/23消费人民币25.00元，余额100.00元。",
            sms
        )
        assertEquals(EXPENSE, hotlineBeforeDate.type)
        assertEquals(2500L, hotlineBeforeDate.amountFen)
        assertEquals(LocalDate.of(2026, 12, 23), hotlineBeforeDate.transactionDate)
    }
}
