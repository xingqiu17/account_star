package com.asterfall.accountbook.navigation

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModel
import com.asterfall.accountbook.domain.repository.AutoCaptureRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.net.URI
import java.net.URISyntaxException
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow

internal const val EXTRA_CAPTURE_EVENT_ID = "capture_event_id"
internal const val EXTRA_CAPTURE_TOKEN = "capture_token"

internal sealed interface PendingAppAction {
    data class ImportSpreadsheet(val uri: String) : PendingAppAction
    data class EditCaptured(val eventId: String, val token: String) : PendingAppAction
}

internal fun parseAction(
    action: String?,
    uri: String?,
    eventId: String?,
    token: String?
): PendingAppAction? {
    if (action != Intent.ACTION_VIEW && action != Intent.ACTION_SEND) {
        return if (!eventId.isNullOrBlank() && !token.isNullOrBlank()) {
            PendingAppAction.EditCaptured(eventId, token)
        } else {
            null
        }
    }
    return try {
        val parsed = URI(uri.orEmpty())
        uri?.takeIf { parsed.scheme == "content" && !parsed.authority.isNullOrBlank() }
            ?.let(PendingAppAction::ImportSpreadsheet)
    } catch (_: URISyntaxException) {
        null
    }
}

internal fun Intent.pendingAction(): PendingAppAction? {
    val stream = when (action) {
        Intent.ACTION_VIEW -> data

        Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(
            this,
            Intent.EXTRA_STREAM,
            Uri::class.java
        )
            ?: clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.uri

        else -> null
    }
    return parseAction(
        action,
        stream?.toString(),
        getStringExtra(EXTRA_CAPTURE_EVENT_ID),
        getStringExtra(EXTRA_CAPTURE_TOKEN)
    )
}

@HiltViewModel
internal class PendingActions @Inject constructor(private val capture: AutoCaptureRepository) :
    ViewModel() {
    val queue = MutableStateFlow(emptyList<PendingAppAction>())

    fun enqueue(action: PendingAppAction) {
        queue.value += action
    }

    fun consume() {
        queue.value = queue.value.drop(1)
    }

    suspend fun resolveEditable(eventId: String, token: String) =
        capture.resolveEditableTransaction(eventId, token)
}
