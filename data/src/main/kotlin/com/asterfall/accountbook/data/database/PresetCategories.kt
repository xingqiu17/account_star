package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.rule.SystemCategories

data class PresetCategory(
    val type: TransactionType,
    val name: String,
    val iconKey: String,
    val isEnabled: Boolean = true
)

object PresetCategories {
    // 仅在新建账本时按清单顺序分配 ID，历史账本不重新填充。
    val all = listOf(
        PresetCategory(TransactionType.EXPENSE, "餐饮", "meal"),
        PresetCategory(TransactionType.EXPENSE, "游戏", "game"),
        PresetCategory(TransactionType.EXPENSE, "通讯", "phone"),
        PresetCategory(TransactionType.EXPENSE, "运动", "sport"),
        PresetCategory(TransactionType.EXPENSE, "住房", "housing"),
        PresetCategory(TransactionType.EXPENSE, "社交", "social"),
        PresetCategory(TransactionType.EXPENSE, "汽车", "car"),
        PresetCategory(TransactionType.EXPENSE, "购物", "shopping"),
        PresetCategory(TransactionType.EXPENSE, "水果", "fruit"),
        PresetCategory(TransactionType.EXPENSE, "学习", "study"),
        PresetCategory(TransactionType.EXPENSE, "礼物", "gift"),
        PresetCategory(TransactionType.EXPENSE, "居家", "home"),
        PresetCategory(TransactionType.EXPENSE, "旅行", "travel"),
        PresetCategory(TransactionType.EXPENSE, "医疗", "medical"),
        PresetCategory(TransactionType.EXPENSE, "日用", "essentials"),
        PresetCategory(TransactionType.EXPENSE, "零食", "snacks"),
        PresetCategory(TransactionType.EXPENSE, "服饰", "clothing"),
        PresetCategory(TransactionType.EXPENSE, "蔬菜", "vegetables"),
        PresetCategory(TransactionType.EXPENSE, "孩子", "child"),
        PresetCategory(TransactionType.EXPENSE, "烟酒", "tobacco_alcohol"),
        PresetCategory(TransactionType.EXPENSE, "宠物", "pet"),
        PresetCategory(TransactionType.EXPENSE, "交通", "transit"),
        PresetCategory(TransactionType.EXPENSE, "娱乐", "entertainment"),
        PresetCategory(TransactionType.EXPENSE, "书籍", "books"),
        PresetCategory(TransactionType.EXPENSE, "美容", "beauty"),
        PresetCategory(TransactionType.EXPENSE, "长辈", "elders"),
        PresetCategory(TransactionType.EXPENSE, "数码", "digital"),
        PresetCategory(TransactionType.EXPENSE, "礼金", "gift_out"),
        PresetCategory(TransactionType.EXPENSE, "办公", "office"),
        PresetCategory(TransactionType.EXPENSE, "维修", "repair"),
        PresetCategory(TransactionType.EXPENSE, "捐赠", "donation"),
        PresetCategory(TransactionType.EXPENSE, "彩票", "lottery"),
        PresetCategory(TransactionType.EXPENSE, "亲友", "family"),
        PresetCategory(TransactionType.EXPENSE, "快递", "parcel"),
        PresetCategory(TransactionType.INCOME, "工资", "salary"),
        PresetCategory(TransactionType.INCOME, "兼职", "part_time"),
        PresetCategory(TransactionType.INCOME, "理财", "investment"),
        PresetCategory(TransactionType.INCOME, "礼金", "gift_in"),
        PresetCategory(TransactionType.INCOME, "其他", "other_income")
    ).also { items -> require(items.map { it.iconKey }.toSet() == CategoryIconKeys.selectable) }

    val systemHidden = TransactionType.entries.map { type ->
        PresetCategory(
            type,
            SystemCategories.UNDEFINED_NAME,
            SystemCategories.UNDEFINED_ICON_KEY,
            isEnabled = false
        )
    }.also { items -> require(items.map { it.iconKey }.toSet() == CategoryIconKeys.system) }

    val initial = all + systemHidden
    internal val ordered = initial.mapIndexed { index, preset ->
        preset to initial.take(index).count { it.type == preset.type }
    }
}
