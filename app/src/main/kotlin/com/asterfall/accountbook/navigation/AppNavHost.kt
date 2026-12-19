package com.asterfall.accountbook.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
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
import com.asterfall.accountbook.feature.entry.EntryRoute
import com.asterfall.accountbook.feature.entry.EntryScreen
import com.asterfall.accountbook.feature.ledger.LedgerScreen
import com.asterfall.accountbook.feature.ledger.LedgerViewModel
import com.asterfall.accountbook.feature.ledger.MainActions
import com.asterfall.accountbook.feature.ledger.Startup
import com.asterfall.accountbook.feature.search.SearchScreen
import com.asterfall.accountbook.feature.settings.CategoryScreen
import com.asterfall.accountbook.feature.settings.SettingsScreen
import java.time.LocalDate
import java.time.YearMonth

@Composable
internal fun AppNavHost(
    mode: ThemeMode,
    applyTheme: (ThemeMode) -> Unit,
    model: LedgerViewModel = hiltViewModel()
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.followDate() }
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
                MainRoutes(model, state.handle, mode, applyTheme)
            }
        }
    }
}

@Composable
private fun MainRoutes(
    model: LedgerViewModel,
    handle: LedgerHandle,
    mode: ThemeMode,
    applyTheme: (ThemeMode) -> Unit
) {
    val protection: ProtectionViewModel = hiltViewModel()
    LaunchedEffect(handle) { protection.activate(handle) }
    val nav = rememberNavController()
    val today by model.today.collectAsStateWithLifecycle()
    val feed by model.feed.collectAsStateWithLifecycle()
    val theme by rememberUpdatedState(mode)
    fun manage(type: TransactionType) {
        nav.navigate("categories/${type.name}") { launchSingleTop = true }
    }
    NavHost(
        nav,
        startDestination = "ledger",
        enterTransition = { EnterTransition.None },
        exitTransition = { ExitTransition.None }
    ) {
        composable("ledger") {
            feed?.let { current ->
                LedgerScreen(model, current, today, nav.actions(handle, protection)) {
                    SettingsScreen(theme, applyTheme, { manage(TransactionType.EXPENSE) }) {
                        ProtectionSettings(protection) {
                            nav.navigate("copies") { launchSingleTop = true }
                        }
                    }
                }
            }
        }
        composable("copies") { CopyScreen(protection) { nav.popBackStack() } }
        composable(SEARCH_ROUTE) { destination ->
            val args = requireNotNull(destination.arguments)
            val start = args.getString("start")?.takeUnless { it == "all" }?.let(LocalDate::parse)
            val end = args.getString("end")?.takeUnless { it == "all" }?.let(LocalDate::parse)
            val ids = setOfNotNull(args.getString("category")?.toLongOrNull())
            val initial = ExpenseFilter(startDate = start, endDate = end, categoryIds = ids)
            SearchScreen(handle, initial, today, { nav.popBackStack() }) { id ->
                if (nav.currentDestination?.route == SEARCH_ROUTE) nav.navigate("entry/$id")
            }
        }
        composable("categories/{type}") { destination ->
            val type = TransactionType.valueOf(
                requireNotNull(destination.arguments?.getString("type"))
            )
            CategoryScreen(handle, type, { model.fault(handle, it) }) { nav.popBackStack() }
        }
        val entry: @Composable (EntryMode) -> Unit = { action ->
            val route = EntryRoute(handle, today, feed?.month ?: YearMonth.from(today), action)
            EntryScreen(route, { model.fault(handle, it) }, { saved ->
                if (nav.currentDestination?.route?.startsWith("entry") == true) {
                    if (nav.previousBackStackEntry?.destination?.route == "ledger") {
                        saved?.let(model::saved)
                    }
                    nav.popBackStack()
                }
            }, ::manage)
        }
        composable("entry") { entry(EntryMode.Create) }
        composable("entry/{id}", listOf(navArgument("id") { type = NavType.LongType })) {
            entry(EntryMode.Edit(requireNotNull(it.arguments).getLong("id")))
        }
    }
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
