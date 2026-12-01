package app.rhyvia.android.moderation

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.rhyvia.android.core.designsystem.components.StatusPill
import app.rhyvia.android.core.designsystem.components.StatusTone
import app.rhyvia.android.core.model.AbuseReportDraft
import app.rhyvia.android.core.model.AbuseReportReasonCategory

@Composable
fun AbuseReportDialog(
    draft: AbuseReportDraft,
    submissionState: AbuseReportState,
    onUpdateDraft: ((AbuseReportDraft) -> AbuseReportDraft) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isSubmitting = submissionState is AbuseReportState.Submitting
    val isSubmitted = submissionState is AbuseReportState.Submitted

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Report ${draft.targetType.label}") },
        text = {
            AbuseReportDialogBody(
                draft = draft,
                submissionState = submissionState,
                enabled = !isSubmitting && !isSubmitted,
                onUpdateDraft = onUpdateDraft,
            )
        },
        confirmButton = {
            if (!isSubmitted) {
                Button(onClick = onSubmit, enabled = !isSubmitting && draft.validate() == null) {
                    Text(if (isSubmitting) "Submitting..." else "Confirm Report")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isSubmitted) "Done" else "Cancel")
            }
        },
    )
}

@Composable
private fun AbuseReportDialogBody(
    draft: AbuseReportDraft,
    submissionState: AbuseReportState,
    enabled: Boolean,
    onUpdateDraft: ((AbuseReportDraft) -> AbuseReportDraft) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text =
                "Reports are reviewed privately by moderators. " +
                    "Your identity is never shown to the reported author.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        ) {
            AbuseReportReasonCategory.entries.forEach { category ->
                FilterChip(
                    selected = draft.reasonCategory == category,
                    onClick = { onUpdateDraft { it.copy(reasonCategory = category) } },
                    label = { Text(category.label) },
                    enabled = enabled,
                )
            }
        }
        OutlinedTextField(
            value = draft.detail,
            onValueChange = { detail -> onUpdateDraft { it.copy(detail = detail) } },
            label = { Text("Additional details (optional unless Other, max 500 chars)") },
            minLines = 3,
            maxLines = 5,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
        when (submissionState) {
            is AbuseReportState.Failed ->
                StatusPill(label = submissionState.error.message, tone = StatusTone.CRITICAL)
            is AbuseReportState.Submitted ->
                StatusPill(label = submissionState.message, tone = StatusTone.HEALTHY)
            else -> Unit
        }
    }
}
