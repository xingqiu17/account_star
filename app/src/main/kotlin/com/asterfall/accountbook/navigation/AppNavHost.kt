package com.asterfall.accountbook.navigation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.ThemeMode
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.usecase.ledger.EntryMode
import com.asterfall.accountbook.feature.backup.CopyScreen
import com.asterfall.accountbook.feature.backup.FaultActions
import com.asterfall.accountbook.feature.backup.ProtectionSettings
import com.asterfall.accountbook.feature.backup.ProtectionViewModel
import com.asterfall.accountbook.feature.backup.RecoveryViewModel
import com.asterfall.accountbook.feature.capture.AutoCaptureScreen
import com.asterfall.accountbook.feature.capture.AutoCaptureViewModel
import com.asterfall.accountbook.feature.capture.CaptureMappingScreen
import com.asterfall.accountbook.feature.capture.catchUp
import com.asterfall.accountbook.feature.entry.EntryRoute
import com.asterfall.accountbook.feature.entry.EntryScreen
import com.asterfall.accountbook.feature.ledger.LedgerScreen
import com.asterfall.accountbook.feature.ledger.LedgerViewModel
import com.asterfall.accountbook.feature.ledger.MainActions
import com.asterfall.accountbook.feature.ledger.Startup
import com.asterfall.accountbook.feature.ledger.followDate
import com.asterfall.accountbook.feature.search.SearchScreen
import com.asterfall.accountbook.feature.settings.CaptureLink
import com.asterfall.accountbook.feature.settings.CategoryLinks
import com.asterfall.accountbook.feature.settings.CategoryScreen
import com.asterfall.accountbook.feature.settings.CategoryTransferScreen
import com.asterfall.accountbook.feature.settings.SettingsScreen
import com.asterfall.accountbook.ui.component.rememberMotionDisabled
import com.asterfall.accountbook.ui.icon.IconHost
import com.asterfall.accountbook.ui.icon.LocalCustomIconLoader
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

@Composable
internal fun AppNavHost(
    mode: ThemeMode,
    applyTheme: (ThemeMode) -> Unit,
    actions: PendingActions,
    model: LedgerViewModel = hiltViewModel()
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current.applicationContext
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.refreshDate() }
    LaunchedEffect(lifecycle, context, model) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = model.refreshDate()
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_DATE_CHANGED)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }
            ContextCompat.registerReceiver(
                context,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            try {
                model.followDate()
            } finally {
                context.unregisterReceiver(receiver)
            }
        }
    }
    val startup by model.startup.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (val state = startup) {
            Startup.Loading -> Text(
                stringResource(R.string.loading),
                Modifier.safeDrawingPadding().padding(24.dp)
            )

            is Startup.Fault -> FaultScreen(state.error) {
                val recovery: RecoveryViewModel = hiltViewModel()
                LaunchedEffect(state) { recovery.report(state.error) }
                FaultActions(model::open, recovery)
            }

            is Startup.Ready -> key(state.sessionEpoch) {
                LaunchedEffect(state.sessionEpoch) {
                    withContext(Dispatchers.IO) { context.catchUp(anchorOnly = true) }
                }
                val host: IconHost = hiltViewModel()
                val loader = remember(state) { host.cache.bind(state.handle, state.sessionEpoch) }
                DisposableEffect(loader) { onDispose { host.cache.release(loader) } }
                LaunchedEffect(loader) {
                    val categories = model.enabledCategories.filterNotNull().first()
                    withContext(Dispatchers.Default) { loader.warm(categories) }
                }
                CompositionLocalProvider(LocalCustomIconLoader provides loader) {
                    MainRoutes(model, state.handle, mode, applyTheme, actions)
                }
            }
        }
    }
}

@Composable
private fun MainRoutes(
    model: LedgerViewModel,
    handle: LedgerHandle,
    mode: ThemeMode,
    applyTheme: (ThemeMode) -> Unit,
    actions: PendingActions
) {
    val capture: AutoCaptureViewModel = hiltViewModel()
    val permission =
        rememberLauncherForActivityResult(RequestPermission(), capture::permissionResult)
    val protection: ProtectionViewModel = hiltViewModel()
    LaunchedEffect(handle) { protection.activate(handle) }
    val nav = rememberNavController()
    val motionDisabled by rememberUpdatedState(rememberMotionDisabled())
    val today by model.today.collectAsStateWithLifecycle()
    val feed by model.feed.collectAsStateWithLifecycle()
    val theme by rememberUpdatedState(mode)
    fun manage(type: TransactionType = TransactionType.EXPENSE) =
        nav.navigate("categories/${type.name}") { launchSingleTop = true }
    NavHost(
        nav,
        startDestination = "ledger",
        enterTransition = { enterPage(targetState.destination.route, motionDisabled) },
        exitTransition = { exitPage(targetState.destination.route, motionDisabled, slide = false) },
        popEnterTransition = { enterPage(initialState.destination.route, motionDisabled, false) },
        popExitTransition = { exitPage(initialState.destination.route, motionDisabled) }
    ) {
        composable("ledger") {
            feed?.let { current ->
                LedgerScreen(model, current, today, nav.actions(handle, protection)) {
                    nav.Settings(theme, applyTheme, capture, protection) { manage() }
                }
            }
        }
        managementRoutes(nav, capture, handle, model, permission::launch)
        composable("copies") { source -> CopyScreen(protection) { nav.popFrom(source) } }
        composable(SEARCH_ROUTE) { destination ->
            val initial = requireNotNull(destination.arguments).expenseFilter()
            SearchScreen(handle, initial, today, { nav.popFrom(destination) }) { id ->
                if (nav.currentDestination?.route == SEARCH_ROUTE) nav.navigate("entry/$id")
            }
        }
        val entry: @Composable (NavBackStackEntry, EntryMode) -> Unit = { source, action ->
            val warm by model.enabledCategories.collectAsStateWithLifecycle()
            val page = EntryRoute(handle, today, feed?.month ?: YearMonth.from(today), action, warm)
            EntryScreen(page, { model.fault(handle, it) }, { saved ->
                if (nav.popFrom(source) && nav.currentDestination?.route == "ledger") {
                    saved?.let(model::saved)
                }
            }, ::manage)
        }
        composable("entry") { entry(it, EntryMode.Create) }
        composable("entry/{id}", listOf(navArgument("id") { type = NavType.LongType })) {
            entry(it, EntryMode.Edit(requireNotNull(it.arguments).getLong("id")))
        }
    }
    PendingDialogs(nav, protection, actions)
}

private fun NavGraphBuilder.managementRoutes(
    nav: NavHostController,
    capture: AutoCaptureViewModel,
    handle: LedgerHandle,
    model: LedgerViewModel,
    requestPermission: (String) -> Unit
) {
    composable("category_transfer") { source ->
        CategoryTransferScreen(handle, { model.fault(handle, it) }) { nav.popFrom(source) }
    }
    composable("categories/{type}") { source ->
        val type = TransactionType.valueOf(requireNotNull(source.arguments?.getString("type")))
        val warm by model.enabledCategories.collectAsStateWithLifecycle()
        CategoryScreen(handle, type, warm.orEmpty(), { model.fault(handle, it) }) {
            nav.popFrom(source)
        }
    }
    composable("auto_capture") { source ->
        AutoCaptureScreen(capture, requestPermission, { nav.popFrom(source) }) {
            nav.navigate("capture_mappings") { launchSingleTop = true }
        }
    }
    composable("capture_mappings") { source ->
        CaptureMappingScreen(handle, { model.fault(handle, it) }) { nav.popFrom(source) }
    }
}

@Composable
private fun NavHostController.Settings(
    theme: ThemeMode,
    applyTheme: (ThemeMode) -> Unit,
    capture: AutoCaptureViewModel,
    protection: ProtectionViewModel,
    categories: () -> Unit
) {
    val config by capture.config.collectAsStateWithLifecycle()
    val link =
        CaptureLink(config.masterEnabled) { navigate("auto_capture") { launchSingleTop = true } }
    val transfer = { navigate("category_transfer") { launchSingleTop = true } }
    SettingsScreen(theme, applyTheme, CategoryLinks(categories, transfer), link) {
        ProtectionSettings(protection) { navigate("copies") { launchSingleTop = true } }
    }
}

// 退出动画期间旧页面仍能收到点击，只允许栈顶的原条目返回一次。
private fun NavHostController.popFrom(source: NavBackStackEntry): Boolean =
    currentBackStackEntry === source && previousBackStackEntry != null && popBackStack()

private fun Bundle.expenseFilter() = ExpenseFilter(
    startDate = getString("start")?.takeUnless { it == "all" }?.let(LocalDate::parse),
    endDate = getString("end")?.takeUnless { it == "all" }?.let(LocalDate::parse),
    categoryIds = setOfNotNull(getString("category")?.toLongOrNull())
)

private const val TRANSITION_MS = 180
private const val SLIDE_DIVISOR = 12

private const val SETTINGS_TRANSITION_MS = 200
private val settingsRoutes =
    setOf("categories/{type}", "category_transfer", "auto_capture", "capture_mappings", "copies")

private fun enterPage(
    route: String?,
    motionDisabled: Boolean,
    slide: Boolean = true
): EnterTransition = when {
    motionDisabled -> EnterTransition.None

    route in settingsRoutes -> fadeIn(tween(SETTINGS_TRANSITION_MS))

    slide && (route == "entry" || route == "entry/{id}") ->
        fadeIn(tween(TRANSITION_MS)) +
            slideInVertically(tween(TRANSITION_MS)) { it / SLIDE_DIVISOR }

    else -> fadeIn(tween(TRANSITION_MS))
}

private fun exitPage(
    route: String?,
    motionDisabled: Boolean,
    slide: Boolean = true
): ExitTransition = when {
    motionDisabled -> ExitTransition.None

    route in settingsRoutes -> fadeOut(tween(SETTINGS_TRANSITION_MS))

    slide && (route == "entry" || route == "entry/{id}") ->
        fadeOut(tween(TRANSITION_MS)) +
            slideOutVertically(tween(TRANSITION_MS)) { it / SLIDE_DIVISOR }

    else -> fadeOut(tween(TRANSITION_MS))
}

private const val SEARCH_ROUTE = "search/{start}/{end}/{category}"

private fun NavHostController.actions(handle: LedgerHandle, protection: ProtectionViewModel) =
    MainActions(
        handle,
        protection,
        entry = { id ->
            if (currentDestination?.route == "ledger") {
                navigate(if (id == null) "entry" else "entry/$id") { launchSingleTop = true }
            }
        },
        search = { filter ->
            if (currentDestination?.route == "ledger") {
                val category = filter.categoryIds.singleOrNull() ?: "all"
                navigate("search/${filter.startDate ?: "all"}/${filter.endDate ?: "all"}/$category")
            }
        }
    )

@Composable
internal fun FaultScreen(error: AppError, actions: @Composable () -> Unit) {
    val reason = when (error) {
        AppError.NO_SPACE -> R.string.no_space
        AppError.LEDGER_INCOMPLETE -> R.string.fault_incomplete
        AppError.LEDGER_MISMATCH -> R.string.fault_mismatch
        AppError.LEDGER_CORRUPT -> R.string.fault_corrupt
        AppError.UNSUPPORTED_VERSION -> R.string.fault_version
        AppError.MIGRATION_FAILED -> R.string.fault_migration
        AppError.STALE_SESSION -> R.string.fault_stale
        AppError.REVISION_LIMIT -> R.string.fault_limit
        else -> R.string.fault_unavailable
    }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(
            rememberScrollState()
        ).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
    ) {
        Text(stringResource(R.string.fault_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(reason), color = MaterialTheme.colorScheme.error)
        Text(stringResource(R.string.fault_detail))
        actions()
        Text(
            stringResource(R.string.fault_code, error.name),
            style = MaterialTheme.typography.bodySmall
        )
    }
}
