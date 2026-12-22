package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.NameRules
import org.junit.Assert.assertEquals
import org.junit.Test

class PresetCategoriesTest {
    @Test
    fun hiddenPresetsFollowAllEnabledOptions() {
        val initial = PresetCategories.initial
        assertEquals(41, initial.size)
        assertEquals(PresetCategories.all, initial.filter { it.isEnabled })
        assertEquals(
            TransactionType.entries.map { PresetCategory(it, "未定义", "undefined", false) },
            initial.drop(39)
        )
    }

    @Test
    fun newLedgerFollowsTheApprovedOrderAndKeepsTwoGiftCategories() {
        val expense = "餐饮、游戏、通讯、运动、住房、社交、汽车、购物、水果、学习、礼物、居家、旅行、医疗、日用、零食、服饰、" +
            "蔬菜、孩子、烟酒、宠物、交通、娱乐、书籍、美容、长辈、数码、礼金、办公、维修、捐赠、彩票、亲友、快递"
        val income = "工资、兼职、理财、礼金、其他"
        val presets = PresetCategories.all
        assertEquals(CategoryIconKeys.selectable, presets.map { it.iconKey }.toSet())
        val expenses = presets.filter { it.type == TransactionType.EXPENSE }
        val incomes = presets.filter { it.type == TransactionType.INCOME }
        assertEquals(expense.split('、'), expenses.map { it.name })
        assertEquals(income.split('、'), incomes.map { it.name })
        assertEquals(39, presets.map { it.iconKey }.toSet().size)
        presets.forEach { assertEquals(AppResult.Success(it.name), NameRules.category(it.name)) }
    }
}
