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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.feature.entry.EntryScreen
import com.asterfall.accountbook.feature.ledger.LedgerScreen
import com.asterfall.accountbook.feature.ledger.LedgerViewModel
import com.asterfall.accountbook.feature.ledger.Startup
import java.time.YearMonth

@Composable
internal fun AppNavHost(model: LedgerViewModel = hiltViewModel()) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.followDate() }
    }
    val startup by model.startup.collectAsStateWithLifecycle()
    val today by model.today.collectAsStateWithLifecycle()
    val feed by model.feed.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (val state = startup) {
            Startup.Loading -> Text(
                stringResource(R.string.loading),
                Modifier.safeDrawingPadding().padding(24.dp)
            )

            is Startup.Fault -> FaultScreen(state.error, model::open)

            is Startup.Ready -> {
                val nav = rememberNavController()
                NavHost(
                    nav,
                    startDestination = "ledger",
                    enterTransition = { EnterTransition.None },
                    exitTransition = { ExitTransition.None }
                ) {
                    composable("ledger") {
                        feed?.let { current ->
                            LedgerScreen(model, current, today) {
                                if (nav.currentDestination?.route == "ledger") {
                                    nav.navigate("entry") { launchSingleTop = true }
                                }
                            }
                        }
                    }
                    composable("entry") {
                        EntryScreen(
                            state.handle,
                            today,
                            feed?.month ?: YearMonth.from(today),
                            onFault = model::fault,
                            onExit = { saved ->
                                if (nav.currentDestination?.route == "entry") {
                                    saved?.let(model::saved)
                                    nav.popBackStack()
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun FaultScreen(error: AppError, retry: () -> Unit) {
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
        Button(onClick = retry) { Text(stringResource(R.string.reopen)) }
        Text(
            stringResource(R.string.fault_code, error.name),
            style = MaterialTheme.typography.bodySmall
        )
    }
}
