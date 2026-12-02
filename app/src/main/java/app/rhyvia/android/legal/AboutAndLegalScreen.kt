package app.rhyvia.android.legal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rhyvia.android.core.model.OpenSourceNotice
import app.rhyvia.android.core.model.OpenSourceNoticesCatalog
import app.rhyvia.android.core.network.RhyviaEnvironment

data class AboutAppMetadata(
    val versionName: String,
    val versionCode: Int,
    val environment: RhyviaEnvironment,
)

@Composable
fun AboutAndLegalSection(
    metadata: AboutAppMetadata,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedNotice by remember { mutableStateOf<OpenSourceNotice?>(null) }
    var showRhyviaNotice by rememberSaveable { mutableStateOf(false) }
    val filteredNotices = remember(searchQuery) { OpenSourceNoticesCatalog.search(searchQuery) }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxSize(),
    ) {
        item { AppBuildInfoCard(metadata = metadata) }
        item {
            LegalAndSupportCard(
                environment = metadata.environment,
                onOpenUrl = { url -> runCatching { uriHandler.openUri(url) } },
            )
        }
        item { PlatformDisclosuresCard() }
        item {
            OpenSourceNoticesHeader(
                searchQuery = searchQuery,
                onSearchChange = { searchQuery = it },
                onViewRhyviaNotice = { showRhyviaNotice = true },
            )
        }
        items(filteredNotices, key = { it.id }) { notice ->
            OpenSourceNoticeCard(
                notice = notice,
                onInspect = { selectedNotice = notice },
            )
        }
    }

    if (showRhyviaNotice) {
        NoticeTextDialog(
            title = "RHYVIA Android NOTICE & Apache-2.0",
            body =
                OpenSourceNoticesCatalog.RHYVIA_NOTICE_TEXT +
                    "\n\n---\n\n" +
                    OpenSourceNoticesCatalog.licenseFullText("Apache-2.0"),
            onDismiss = { showRhyviaNotice = false },
        )
    }

    selectedNotice?.let { notice ->
        NoticeTextDialog(
            title = "${notice.name} (${notice.spdxLicense})",
            body =
                buildString {
                    appendLine("Component: ${notice.coordinate}")
                    appendLine("Version: ${notice.version}")
                    appendLine("Copyright: ${notice.copyrightHolder}")
                    appendLine("Source: ${notice.sourceUrl}")
                    appendLine()
                    appendLine(notice.notes)
                    appendLine()
                    appendLine("---")
                    appendLine()
                    append(OpenSourceNoticesCatalog.licenseFullText(notice.spdxLicense))
                },
            onDismiss = { selectedNotice = null },
        )
    }
}

@Composable
private fun AppBuildInfoCard(metadata: AboutAppMetadata) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(14.dp)) {
            Text("RHYVIA Android", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                text = "Version ${metadata.versionName} (build ${metadata.versionCode})",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "Environment: ${metadata.environment.name} · Origin: ${metadata.environment.webOrigin}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LegalAndSupportCard(
    environment: RhyviaEnvironment,
    onOpenUrl: (String) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
            Text("Policies & Support", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { onOpenUrl(environment.privacyPolicyUrl) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text("Privacy Policy")
                }
                OutlinedButton(
                    onClick = { onOpenUrl(environment.termsOfServiceUrl) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text("Terms")
                }
            }
            OutlinedButton(
                onClick = { onOpenUrl(environment.accountDeletionUrl) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Account Deletion & Data Info")
            }
            HorizontalDivider()
            SupportSectionContent(environment = environment, onOpenUrl = onOpenUrl)
        }
    }
}

@Composable
private fun SupportSectionContent(
    environment: RhyviaEnvironment,
    onOpenUrl: (String) -> Unit,
) {
    if (environment.hasConfiguredSupport) {
        environment.validatedSupportUrl?.let { url ->
            OutlinedButton(
                onClick = { onOpenUrl(url) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Open Support Portal")
            }
        }
        environment.validatedSupportEmail?.let { email ->
            Text(
                text = "Support Email: $email",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        Text(
            text =
                "Support channel pending configuration: no dedicated support email or help portal " +
                    "is configured for this pre-release build yet.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    OutlinedButton(
        onClick = { onOpenUrl(OpenSourceNoticesCatalog.RHYVIA_ANDROID_REPO_URL) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Text("View Android Source Repository")
    }
}

@Composable
private fun PlatformDisclosuresCard() {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(14.dp)) {
            Text(
                text = "Pre-Release Readiness Notes",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text =
                    "Push notifications: Token lifecycle is implemented, while live FCM provider delivery " +
                        "remains disabled until separately provisioned.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text =
                    "Moderation: All permissions are enforced server-side. Initial forum pin/lock/hide " +
                        "controls are restricted to administrators.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text =
                    "Diagnostics: Zero third-party crash-reporting, advertising, or behavioral analytics " +
                        "SDKs are included in this application.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun OpenSourceNoticesHeader(
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onViewRhyviaNotice: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(14.dp)) {
            Text("Open-Source Notices", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                text =
                    "RHYVIA Android is licensed under Apache-2.0 (excluding trademarks). " +
                        "Third-party components retain their original licenses below.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onViewRhyviaNotice,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Read RHYVIA NOTICE & Apache-2.0 License")
            }
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                label = { Text("Search libraries or licenses") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun OpenSourceNoticeCard(
    notice: OpenSourceNotice,
    onInspect: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(14.dp)) {
            Text(notice.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                text = "${notice.coordinate} · ${notice.version}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "License: ${notice.spdxLicense} · ${notice.copyrightHolder}",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onInspect) {
                Text("View License & Notice")
            }
        }
    }
}

@Composable
private fun NoticeTextDialog(
    title: String,
    body: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
