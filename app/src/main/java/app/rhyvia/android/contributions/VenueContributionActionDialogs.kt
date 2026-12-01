package app.rhyvia.android.contributions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.rhyvia.android.core.designsystem.components.StatusPill
import app.rhyvia.android.core.designsystem.components.StatusTone
import app.rhyvia.android.core.model.ProblemReportCategory
import app.rhyvia.android.core.model.ProblemReportDraft
import app.rhyvia.android.core.model.ProblemReportRecord
import app.rhyvia.android.core.model.ProblemReportSeverity
import app.rhyvia.android.core.model.VenueChangeRequestDraft
import app.rhyvia.android.core.model.VenueChangeRequestRecord

@Composable
fun CabinetConfirmActionButton(
    confirmState: CabinetConfirmState,
    onConfirmClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = modifier.fillMaxWidth()) {
        val label =
            when (confirmState) {
                CabinetConfirmState.Idle -> "Confirm working"
                CabinetConfirmState.Submitting -> "Confirming..."
                is CabinetConfirmState.Confirmed -> "Confirmed working"
                is CabinetConfirmState.Failed ->
                    if (confirmState.error.retryable) "Retry confirmation" else "Confirm working"
            }
        OutlinedButton(
            onClick = onConfirmClick,
            enabled = confirmState !is CabinetConfirmState.Submitting,
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
        ) {
            Text(label)
        }
        when (confirmState) {
            is CabinetConfirmState.Confirmed ->
                StatusPill(label = "Confirmed at ${confirmState.confirmedAt}", tone = StatusTone.HEALTHY)
            is CabinetConfirmState.Failed ->
                StatusPill(label = confirmState.error.message, tone = StatusTone.WARNING)
            else -> Unit
        }
    }
}

@Composable
fun ProblemReportDialog(
    draft: ProblemReportDraft,
    submissionState: SubmissionState<ProblemReportRecord>,
    onUpdateDraft: ((ProblemReportDraft) -> ProblemReportDraft) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Report a problem") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Category", style = MaterialTheme.typography.labelMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ProblemReportCategory.entries) { cat ->
                        FilterChip(
                            selected = draft.category == cat,
                            onClick = { onUpdateDraft { it.copy(category = cat) } },
                            label = { Text(cat.label) },
                        )
                    }
                }
                Text("Severity", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProblemReportSeverity.entries.forEach { sev ->
                        FilterChip(
                            selected = draft.severity == sev,
                            onClick = { onUpdateDraft { it.copy(severity = sev) } },
                            label = { Text(sev.label) },
                        )
                    }
                }
                OutlinedTextField(
                    value = draft.title,
                    onValueChange = { value -> onUpdateDraft { it.copy(title = value) } },
                    label = { Text("Summary (3-160 chars)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.description,
                    onValueChange = { value -> onUpdateDraft { it.copy(description = value) } },
                    label = { Text("Details (5-2000 chars)") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                SubmissionStatusPill(submissionState)
            }
        },
        confirmButton = {
            Button(
                onClick = onSubmit,
                enabled = submissionState !is SubmissionState.Submitting,
            ) {
                Text(if (submissionState is SubmissionState.Submitting) "Submitting..." else "Submit report")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
fun VenueChangeRequestDialog(
    draft: VenueChangeRequestDraft,
    submissionState: SubmissionState<VenueChangeRequestRecord>,
    onUpdateDraft: ((VenueChangeRequestDraft) -> VenueChangeRequestDraft) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Suggest venue edit") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft.reason,
                    onValueChange = { value -> onUpdateDraft { it.copy(reason = value) } },
                    label = { Text("Reason for change (required)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.payload.hoursText.orEmpty(),
                    onValueChange = { value ->
                        onUpdateDraft { it.copy(payload = it.payload.copy(hoursText = value)) }
                    },
                    label = { Text("Updated opening hours") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.payload.notes.orEmpty(),
                    onValueChange = { value ->
                        onUpdateDraft { it.copy(payload = it.payload.copy(notes = value)) }
                    },
                    label = { Text("Updated venue notes") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                SubmissionStatusPill(submissionState)
            }
        },
        confirmButton = {
            Button(
                onClick = onSubmit,
                enabled = submissionState !is SubmissionState.Submitting,
            ) {
                Text(if (submissionState is SubmissionState.Submitting) "Submitting..." else "Submit edit")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun <T> SubmissionStatusPill(state: SubmissionState<T>) {
    when (state) {
        is SubmissionState.Succeeded ->
            StatusPill(
                label = if (state.idempotentDuplicate) "Already submitted." else "Submitted for review.",
                tone = StatusTone.HEALTHY,
            )
        is SubmissionState.Failed ->
            StatusPill(label = state.error.message, tone = StatusTone.CRITICAL)
        else -> Unit
    }
}
