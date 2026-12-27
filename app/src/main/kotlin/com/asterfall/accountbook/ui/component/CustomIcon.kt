package com.asterfall.accountbook.ui.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.ui.icon.LocalCustomIconLoader
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import kotlinx.coroutines.flow.first

internal val LocalIconMotion = staticCompositionLocalOf<() -> Boolean> { { false } }

// 仅缓存未命中时在槽位协程内读取运动状态，列表和指针节点不订阅逐帧状态。
@Suppress("LongParameterList")
@Composable
internal fun IconList(
    modifier: Modifier,
    state: LazyListState = rememberLazyListState(),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    overscrollEffect: OverscrollEffect? = rememberOverscrollEffect(),
    moving: () -> Boolean = { false },
    content: LazyListScope.() -> Unit
) {
    val motion = remember(state, moving) { { state.isScrollInProgress || moving() } }
    CompositionLocalProvider(LocalIconMotion provides motion) {
        LazyColumn(
            modifier,
            state,
            verticalArrangement = verticalArrangement,
            overscrollEffect = overscrollEffect,
            content = content
        )
    }
}

@Composable
internal fun CustomIcon(key: String, mode: IconDisplayMode, modifier: Modifier) {
    val loader = LocalCustomIconLoader.current ?: return
    var image by remember(loader, key) { mutableStateOf(loader.peek(key)) }
    val current = image
    if (current == null) {
        val moving = LocalIconMotion.current
        LaunchedEffect(loader, key, moving) {
            snapshotFlow { moving() }.first { !it }
            image = loader.load(key)
        }
    } else {
        val tint = if (mode == IconDisplayMode.FOLLOW_THEME) {
            ColorFilter.tint(LocalAccountBookColors.current.categoryInk)
        } else {
            null
        }
        Image(current, null, modifier, colorFilter = tint)
    }
}
