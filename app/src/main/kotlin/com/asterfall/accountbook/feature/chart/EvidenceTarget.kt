package com.asterfall.accountbook.feature.chart

import com.asterfall.accountbook.domain.change.ChangeReport
import com.asterfall.accountbook.domain.change.Evidence

internal const val ALL_PREVIOUS = -1

internal class EvidenceTarget(report: ChangeReport, evidence: Evidence?) {
    val group = report.categories.find { it.category.id == evidence?.categoryId }
    val name = group?.names?.find { it.normalized == evidence?.normalized }
    val stats = name?.stats ?: group?.stats
    val initialPeriod = if (stats?.current?.count == 0L) ALL_PREVIOUS else 0
    val categoryOnly = group != null && evidence == Evidence(group.category.id)
    private val lostName = evidence?.normalized != null && name == null
    fun unavailable(draft: ChangeDraft?) = draft == null && (group == null || lostName)
}
