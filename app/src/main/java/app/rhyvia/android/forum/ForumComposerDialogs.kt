package app.rhyvia.android.forum

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.rhyvia.android.core.designsystem.components.StatusPill
import app.rhyvia.android.core.designsystem.components.StatusTone
import app.rhyvia.android.core.model.ForumCategory
import app.rhyvia.android.core.model.ForumThreadDraft
import app.rhyvia.android.core.model.ForumThreadSummary

@Composable
fun NewThreadDialog(
    categories: List<ForumCategory>,
    draft: ForumThreadDraft,
    writeState: ForumWriteState<ForumThreadSummary>,
    onUpdateDraft: ((ForumThreadDraft) -> ForumThreadDraft) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Start New Discussion") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                ) {
                    categories.forEach { cat ->
                        FilterChip(
                            selected = draft.categoryId == cat.id,
                            onClick = { onUpdateDraft { it.copy(categoryId = cat.id) } },
                            label = { Text(cat.name) },
                        )
                    }
                }
                OutlinedTextField(
                    value = draft.title,
                    onValueChange = { title -> onUpdateDraft { it.copy(title = title) } },
                    label = { Text("Title (3-180 chars)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.body,
                    onValueChange = { body -> onUpdateDraft { it.copy(body = body) } },
                    label = { Text("Body (5-10,000 chars)") },
                    minLines = 4,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (writeState is ForumWriteState.Failed) {
                    StatusPill(label = writeState.error.message, tone = StatusTone.CRITICAL)
                } else if (writeState is ForumWriteState.Succeeded) {
                    val label =
                        if (writeState.idempotentDuplicate) "Thread already published" else "Thread published"
                    StatusPill(label = label, tone = StatusTone.HEALTHY)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onSubmit,
                enabled = writeState !is ForumWriteState.Submitting,
            ) {
                Text(if (writeState is ForumWriteState.Submitting) "Publishing..." else "Publish")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
