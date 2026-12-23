package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.data.database.Rejected
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.BookCounts
import com.asterfall.accountbook.domain.repository.SpreadsheetIssueReason
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.io.File
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

internal class SheetFixture(private val temp: TemporaryFolder) {
    private val calendar = LedgerCalendar(
        Clock.fixed(Instant.parse("2026-12-19T00:00:00Z"), ZoneOffset.UTC)
    )
    val snapshot = SheetSnapshot(
        BookVersion("ledger", 1, ""),
        mapOf((TransactionType.EXPENSE to "food") to 7L, (TransactionType.INCOME to "未定义") to 8L),
        BookCounts(0, 0, 2),
        2L
    )

    fun parse(
        file: File,
        book: SheetSnapshot = snapshot,
        matches: (String, String) -> SheetMatches = { _, _ -> SheetMatches() }
    ) = runBlocking {
        SpreadsheetReader(file, temp.newFile(), book, calendar).read(file.name, "token") { a, b ->
            matches(a, b)
        }
    }

    fun csv(text: String, charset: Charset = Charsets.UTF_8) =
        parse(temp.newFile().apply { writeText(text, charset) })
}

internal fun FrozenSheet.entries() = buildList { rows { _, row -> add(row) } }

class SpreadsheetTest {
    @get:Rule
    val temp = TemporaryFolder()
    private val fixture = SheetFixture(temp)

    @Test
    fun inlineNamesAndExactNumericAmountsRoundTripInOrder() {
        val file = temp.newFile()
        val text = " <&>\"'😀 "
        val count = XlsxWriter.write(file) {
            it.row("2026-12-19", TransactionType.EXPENSE, " FOOD ", text, 9999999999)
            it.row("2026-12-19", TransactionType.INCOME, "Food", "=1+1", 1)
        }
        assertEquals(2L, count)
        ZipFile(file).use { zip ->
            assertEquals(6, zip.size())
            val xml = zip.getInputStream(
                zip.getEntry("xl/worksheets/sheet1.xml")
            ).reader().readText()
            assertTrue(xml.contains("<v>99999999.99</v>"))
            assertTrue(xml.contains("<v>0.01</v>"))
            assertFalse(xml.contains("<f>"))
        }
        val sheet = fixture.parse(file)
        assertEquals(listOf(text, "=1+1"), sheet.entries().map { it.name })
        assertEquals(listOf(7L, 8L), sheet.entries().map { it.categoryId })
        assertEquals(9999999999L, sheet.preview.dedup.expenseTotalFen)
        assertEquals(1L, sheet.preview.dedup.incomeTotalFen)
    }

    @Test
    fun headerOnlyPreviewsButCannotAppend() {
        val file = temp.newFile()
        assertEquals(0L, XlsxWriter.write(file) {})
        val empty = fixture.parse(file)
        assertEquals(0L, empty.preview.dedup.validCount)
        val failure = assertThrows(Rejected::class.java) { empty.checkPreview(empty.preview) }
        assertEquals(AppError.INVALID_SPREADSHEET, failure.error)
    }

    @Test
    fun wechatBomQuotesMultilineAndClosingStatuses() {
        val sheet = fixture.csv(
            "\uFEFF微信支付账单\r\n交易时间,交易类型,交易对方,商品,收/支,金额(元),当前状态\r\n" +
                "2026/1/1 09:00:01,FOOD,商户,\"A,\"\"B\"\"\r\nC\",支出,\"¥1,234.50\",成功\r" +
                "2026.1.2,,商户,/,收入,￥1,成功\n" +
                "2026.1.2,,商户,/,支出,1,已全额退款\r\n" +
                "2026.1.2,,商户,/,中性交易,1,成功\n"
        )
        assertEquals(listOf("A,\"B\" C", "商户"), sheet.entries().map { it.name })
        assertEquals(123450L, sheet.preview.dedup.expenseTotalFen)
        assertEquals(listOf(5, 6), sheet.preview.sampleIssues.map { it.rowNumber })
    }

    @Test
    fun alipayGb18030ReusesCategoriesAndFallsBackByType() {
        val sheet = fixture.csv(
            "交易分类,交易对方,商品说明,收/支,金额（元）,交易状态,交易时间\n" +
                "Food,/,/,支出,1.1,成功,2025年2月3日\n" +
                "其他,/,原名,收入,RMB 2,成功,2025-02-03\n" +
                "${"长".repeat(21)},/,原名,消费,3,成功,2025-02-03\n",
            Charset.forName("GB18030")
        )
        assertEquals(listOf(7L, 8L, 0L), sheet.entries().map { it.categoryId })
        assertEquals(listOf("Food", "原名", "原名"), sheet.entries().map { it.name })
        assertEquals(1L, sheet.preview.dedup.undefinedIncomeCount)
        assertEquals(1L, sheet.preview.dedup.undefinedExpenseCount)
        assertTrue(sheet.preview.dedup.willCreateUndefinedExpense)
        assertFalse(sheet.preview.dedup.willCreateUndefinedIncome)
    }

    @Test
    fun lateDecoderFailureDiscardsUtf8PrefixAndSamples() {
        val sheet = fixture.csv(
            "date,name,amount\ninvalid,A,1\n" + "2025-01-01,B,1\n".repeat(1000) + "2025-01-02,测试,2",
            Charset.forName("GB18030")
        )
        assertEquals(1001L, sheet.preview.dedup.validCount)
        assertEquals(1L, sheet.preview.skippedCount)
        assertEquals("测试", sheet.entries().last().name)
        assertEquals(100200L, sheet.preview.dedup.incomeTotalFen)
    }

    @Test
    fun missingTypeColumnAndBlankTypeCellDiffer() {
        val plain = fixture.csv("date,amount,name\n2025-01-01,1,A\n2025-01-01,-2,B")
        assertEquals(1L, plain.preview.dedup.incomeCount)
        assertEquals(1L, plain.preview.dedup.expenseCount)
        val typed = fixture.csv(
            "date,amount,name,type\n2025-01-01,1,A,\n2025-01-01,+1,A,\n" +
                "2025-01-01,-1,A,\n2025-01-01,+1,A,unknown\n2025-01-01,-2,A,CREDIT"
        )
        assertEquals(1L, typed.preview.dedup.incomeCount)
        assertEquals(0L, typed.preview.dedup.expenseCount)
        assertEquals(4L, typed.preview.skippedCount)
        assertEquals(listOf(2, 3, 4, 5), typed.preview.sampleIssues.map { it.rowNumber })
        assertTrue(
            typed.preview.sampleIssues.all {
                it.reason == SpreadsheetIssueReason.INVALID_TYPE
            }
        )
    }

    @Test
    fun amountsRequireValidGroupingAndKeepCurrencySigns() {
        val amounts = listOf(
            "12,50", "1 2", "1,23,456", "1\u00A02", "1,234.50", "¥1,000", "-¥32.50",
            "+100.00", "\u3000￥-12.50 元", "CNY 2", "3 RMB"
        )
        val sheet = fixture.csv(
            "日期,名称,金额\n" + amounts.joinToString("\n") { "2025-01-01,A,\"$it\"" }
        )
        val reasons = sheet.preview.sampleIssues.map { it.reason }
        assertEquals(List(4) { SpreadsheetIssueReason.INVALID_AMOUNT }, reasons)
        val expected = listOf(123450L, 100000L, 3250L, 10000L, 1250L, 200L, 300L)
        assertEquals(expected, sheet.entries().map { it.amount })
        assertEquals(4500L, sheet.preview.dedup.expenseTotalFen)
    }

    @Test
    fun wechatTransferIsNeutralEvenWithExpenseLabel() {
        val preview = fixture.csv(
            "交易时间,交易类型,收/支,金额,当前状态\n2025-01-01,转账,支出,100.00,对方已收钱"
        ).preview
        assertEquals(0L, preview.dedup.validCount)
        assertEquals(SpreadsheetIssueReason.NEUTRAL, preview.sampleIssues.single().reason)
    }

    @Test
    fun rejectsWideCsvRowsBeforeAcceptingThem() {
        for (row in listOf(",".repeat(256), ("x".repeat(CELL_LIMIT) + ",").repeat(9))) {
            val failure = assertThrows(BackupLimit::class.java) { fixture.csv("日期,金额\n$row") }
            assertEquals(AppError.BACKUP_LIMIT, failure.backupError())
        }
    }

    @Test
    fun skipsAreClassifiedCappedAndNeverRounded() {
        val preview = fixture.csv(
            "日期,金额,名称,类型,当前状态\n,,,,\n" +
                "bad,1,A,转账,\ninvalid,1,A,收入,交易关闭\n2025-01-01,1,A,?,\n" +
                "2025-02-29,1,A,收入,\n2026-12-19,1.000,A,支出,\n" +
                "1999-12-31,1,A,收入,\n2026-12-20,1,A,支出,\n" +
                "2000-01-01,0,A,收入,\n2000-01-01,100000000,A,收入,"
        ).preview
        assertEquals(0L, preview.dedup.validCount)
        assertEquals(9L, preview.skippedCount)
        assertEquals((3..7).toList(), preview.sampleIssues.map { it.rowNumber })
        assertEquals(SpreadsheetIssueReason.entries.take(5), preview.sampleIssues.map { it.reason })
    }

    @Test
    fun namesRespectCodePointsAndForbiddenCharacters() {
        val title = "😀".repeat(100)
        val sheet = fixture.csv(
            "日期,金额,名称\n2000-01-01,1,/\n2000-01-01,1,${title}A\n" +
                "2000-01-01,1,A\u0001B\n2000-01-01,1,$title"
        )
        assertEquals(title, sheet.entries().single().name)
        val reasons = sheet.preview.sampleIssues.map { it.reason }
        assertEquals(SpreadsheetIssueReason.entries.takeLast(3), reasons)
    }

    @Test
    fun rejectsMissingLateOrMalformedHeadersAndExcessiveCells() {
        listOf("日期,名称", "\n".repeat(30) + "日期,金额", "日期,金额\n\"oops", "日期,金额\n\"a\"b,1").forEach {
            assertThrows(IllegalArgumentException::class.java) { fixture.csv(it) }
        }
        assertThrows(BackupLimit::class.java) {
            fixture.csv("日期,金额\n" + "x".repeat(CELL_LIMIT + 1))
        }
        assertEquals(0L, fixture.csv("\n".repeat(29) + "日期,金额").preview.dedup.validCount)
    }

    @Test
    fun undecodableCsvNeverSubstitutesReplacementCharacters() {
        val file = temp.newFile()
        file.writeBytes("date,amount,name\n2025-01-01,1,".toByteArray() + 0x81.toByte())
        assertThrows(CharacterCodingException::class.java) { fixture.parse(file) }
    }

    @Test
    fun explicitDirectionsAndStatusAliasesHavePriorityOverSigns() {
        val rows = listOf("支出", "消费", "付款", "转出", "out", "expense", "debit").map {
            "2026-12-19,+1,A,$it,"
        } + listOf("收入", "收款", "入账", "退款", "in", "income", "credit").map {
            "2026-12-19,-1,A,$it,"
        } + listOf("不计收支", "中性交易", "转账", "内部转账", "other", "/", "-").map {
            "2026-12-19,1,A,$it,"
        } + listOf("交易关闭", "已关闭", "已全额退款", "退款失败").map {
            "2026-12-19,1,A,支出,订单$it"
        }
        val result = fixture.csv("日期,金额,名称,收支,交易状态\n" + rows.joinToString("\n")).preview
        assertEquals(7L, result.dedup.incomeCount)
        assertEquals(7L, result.dedup.expenseCount)
        assertEquals(11L, result.skippedCount)
    }

    @Test
    fun entireBookLimitsIncludeNewCategoriesAndJsonEscaping() {
        val sheet = fixture.csv("日期,金额,名称\n2025-01-01,-1,测试")
        val counts = BookCounts(0, MAX_ROWS - 1L, MAX_CATEGORIES - 1L)
        val limit = MAX_TRANSACTIONS_BYTES - sheet.dedupBytes
        sheet.validate(counts, limit)
        assertThrows(BackupLimit::class.java) { sheet.validate(counts.copy(income = 1), limit) }
        assertThrows(BackupLimit::class.java) {
            sheet.validate(counts.copy(categories = MAX_CATEGORIES.toLong()), limit)
        }
        assertThrows(BackupLimit::class.java) { sheet.validate(counts, limit + 1) }
        assertThrows(Rejected::class.java) { sheet.checkPreview(sheet.preview.copy(revision = 2)) }
    }
}
