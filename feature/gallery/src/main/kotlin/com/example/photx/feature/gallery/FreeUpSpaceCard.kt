package com.example.photx.feature.gallery

import android.app.Activity
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.example.photx.core.designsystem.PhotxTheme
import com.example.photx.core.domain.gallery.FreeUpSpaceSummary
import com.example.photx.core.ui.PhotxAlert
import com.example.photx.core.ui.PhotxListDivider
import com.example.photx.core.ui.PhotxListRow
import com.example.photx.core.ui.PhotxListSection
import java.util.Locale

private const val BYTES_PER_KB = 1024.0
private const val BYTES_PER_MB = BYTES_PER_KB * 1024.0
private const val BYTES_PER_GB = BYTES_PER_MB * 1024.0

@Composable
internal fun FreeUpSpaceCard(
    summary: FreeUpSpaceSummary,
    isPreparing: Boolean,
    progress: Pair<Int, Int>?,
    onConfirmFreeUp: () -> Unit
) {
    var showConfirmDialog by remember { mutableStateOf(false) }
    val spacing = PhotxTheme.spacing
    val formattedSize = formatReclaimableBytes(summary.totalBytes)

    PhotxListSection {
        PhotxListRow(
            title = "Free up device space",
            subtitle = if (summary.itemCount > 0) {
                "${summary.itemCount} backed-up item(s) • $formattedSize can be freed"
            } else {
                "No backed-up local copies to free up."
            }
        )
        if (isPreparing) {
            Column(modifier = Modifier.padding(start = spacing.md, end = spacing.md, bottom = spacing.md)) {
                FreeUpVerificationProgress(progress = progress)
            }
        } else if (summary.itemCount > 0) {
            PhotxListDivider()
            PhotxListRow(
                title = "Free up $formattedSize",
                titleColor = PhotxTheme.colorScheme.primary,
                onClick = { showConfirmDialog = true }
            )
        }
    }

    if (showConfirmDialog) {
        FreeUpConfirmDialog(
            itemCount = summary.itemCount,
            formattedSize = formattedSize,
            onDismiss = { showConfirmDialog = false },
            onConfirm = {
                showConfirmDialog = false
                onConfirmFreeUp()
            }
        )
    }
}

@Composable
private fun FreeUpVerificationProgress(progress: Pair<Int, Int>?) {
    val colors = PhotxTheme.colorScheme
    val spacing = PhotxTheme.spacing
    val label = progress?.let { (checked, total) ->
        "Verifying $checked of $total in Telegram Saved Messages…"
    } ?: "Verifying backed-up items in Telegram Saved Messages…"
    Text(text = label, style = PhotxTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    Spacer(modifier = Modifier.height(spacing.xs))
    if (progress != null && progress.second > 0) {
        LinearProgressIndicator(
            progress = { (progress.first.toFloat() / progress.second.toFloat()).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth()
        )
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun FreeUpConfirmDialog(itemCount: Int, formattedSize: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    PhotxAlert(
        title = "Free up $formattedSize?",
        message = "PhotX will verify all $itemCount backed-up item(s) in Telegram Saved Messages " +
            "before removing their local device copies. Cloud-only copies remain viewable and restorable.",
        confirmLabel = "Free Up",
        onConfirm = onConfirm,
        onDismiss = onDismiss
    )
}

@Composable
internal fun VerifiedDeleteRequestEffect(pendingDeleteUris: List<String>, onResult: (Boolean) -> Unit) {
    val context = LocalContext.current
    val deleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        onResult(result.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(pendingDeleteUris) {
        if (pendingDeleteUris.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intentSender = MediaStore.createDeleteRequest(
                context.contentResolver,
                pendingDeleteUris.map(Uri::parse)
            ).intentSender
            deleteLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
        }
    }
}

internal fun formatReclaimableBytes(bytes: Long): String = when {
    bytes >= BYTES_PER_GB -> String.format(Locale.US, "%.1f GB", bytes / BYTES_PER_GB)
    bytes >= BYTES_PER_MB -> String.format(Locale.US, "%.1f MB", bytes / BYTES_PER_MB)
    bytes >= BYTES_PER_KB -> String.format(Locale.US, "%.0f KB", bytes / BYTES_PER_KB)
    else -> "$bytes B"
}
