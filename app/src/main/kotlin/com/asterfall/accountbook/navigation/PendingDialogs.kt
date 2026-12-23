package com.asterfall.accountbook.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.asterfall.accountbook.feature.backup.ProtectionDialogs
import com.asterfall.accountbook.feature.backup.ProtectionState
import com.asterfall.accountbook.feature.backup.ProtectionViewModel

internal fun canConsume(route: String?, previous: String?, state: ProtectionState): Boolean {
    // 从录入页进入类别管理时，上一页仍保留未提交的草稿。
    val editing = listOf(route, previous).any { it?.substringBefore('/') == "entry" }
    return route != null && !editing && state == ProtectionState(info = state.info)
}

@Composable
internal fun PendingDialogs(
    nav: NavHostController,
    protection: ProtectionViewModel,
    actions: PendingActions
) {
    val state by protection.state.collectAsStateWithLifecycle()
    val queue by actions.queue.collectAsStateWithLifecycle()
    val current by nav.currentBackStackEntryAsState()
    ProtectionDialogs(protection, state)
    LaunchedEffect(current, state, queue) {
        val action = queue.firstOrNull() ?: return@LaunchedEffect
        val source = current
        val previous = nav.previousBackStackEntry?.destination?.route
        if (canConsume(source?.destination?.route, previous, state)) {
            val edit = action as? PendingAppAction.EditCaptured
            val resolvedId = edit?.let { actions.resolveEditable(it.eventId, it.token) }
            // 查询期间可能已进入录入页，或另一份预览已开始。
            if (nav.currentBackStackEntry === source && protection.state.value == state) {
                when (action) {
                    is PendingAppAction.ImportSpreadsheet -> protection.previewSpreadsheet(
                        action.uri
                    )

                    is PendingAppAction.EditCaptured -> resolvedId?.let {
                        nav.navigate("entry/$it")
                    }
                }
                actions.consume()
            }
        }
    }
}
