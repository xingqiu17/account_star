package com.asterfall.accountbook.ui.component

import com.asterfall.accountbook.data.database.PresetCategories
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CategoryIconCatalogTest {
    @Test
    fun everyApprovedNameHasItsOriginalStableKeyAndDistinctResource() {
        val expected = listOf(
            "餐饮" to "meal",
            "游戏" to "game",
            "通讯" to "phone",
            "运动" to "sport",
            "住房" to "housing",
            "社交" to "social",
            "汽车" to "car",
            "购物" to "shopping",
            "水果" to "fruit",
            "学习" to "study",
            "礼物" to "gift",
            "居家" to "home",
            "旅行" to "travel",
            "医疗" to "medical",
            "日用" to "essentials",
            "零食" to "snacks",
            "服饰" to "clothing",
            "蔬菜" to "vegetables",
            "孩子" to "child",
            "烟酒" to "tobacco_alcohol",
            "宠物" to "pet",
            "交通" to "transit",
            "娱乐" to "entertainment",
            "书籍" to "books",
            "美容" to "beauty",
            "长辈" to "elders",
            "数码" to "digital",
            "礼金" to "gift_out",
            "办公" to "office",
            "维修" to "repair",
            "捐赠" to "donation",
            "彩票" to "lottery",
            "亲友" to "family",
            "快递" to "parcel",
            "工资" to "salary",
            "兼职" to "part_time",
            "理财" to "investment",
            "礼金" to "gift_in",
            "其他" to "other_income"
        )
        assertEquals(expected, PresetCategories.all.map { it.name to it.iconKey })
        assertEquals(expected.map { it.second }.toSet(), CategoryIconKeys.selectable)
        assertEquals(CategoryIconKeys.all, CategoryIconCatalog.keys)
        val resources = CategoryIconCatalog.keys.map { key ->
            requireNotNull(CategoryIconCatalog.drawable(key))
        }
        assertEquals(40, resources.distinct().size)
        assertNull(CategoryIconCatalog.drawable("not_a_preset"))
    }
}
