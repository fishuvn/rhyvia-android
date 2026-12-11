package app.rhyvia.android.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rhyvia.android.core.auth.AuthCallbackOutcome
import app.rhyvia.android.core.designsystem.components.StatusPill
import app.rhyvia.android.core.designsystem.components.StatusTone
import app.rhyvia.android.core.model.AccountDeletionContract
import app.rhyvia.android.core.model.ProfileEditDraft
import app.rhyvia.android.core.network.OAuthProvider
import app.rhyvia.android.media.MediaUploadCallbacks
import app.rhyvia.android.media.MediaUploadStatusCard
import app.rhyvia.android.media.MediaUploadUiState
import app.rhyvia.android.media.isInFlight

@Suppress("LongParameterList")
@Composable
fun ProfileManagementSection(
    state: ProfileAndAccountUiState,
    callbacks: ProfileAccountCallbacks,
    modifier: Modifier = Modifier,
    avatarUploadState: MediaUploadUiState = MediaUploadUiState.Idle,
    avatarUploadCallbacks: MediaUploadCallbacks? = null,
    authCallbackOutcome: AuthCallbackOutcome = AuthCallbackOutcome.Idle,
    onDismissAuthCallbackOutcome: () -> Unit = {},
    isAuthConfigured: Boolean = false,
    onStartOAuthSignIn: (OAuthProvider) -> Unit = {},
) {
    var showDeleteDialog by remember { mutableStateOf(false) }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()),
    ) {
        AuthCallbackOutcomeBanner(
            outcome = authCallbackOutcome,
            onDismiss = onDismissAuthCallbackOutcome,
        )
        state.staleBanner?.let { StatusPill(label = it, tone = StatusTone.WARNING) }
        AccountActionStatusBanner(state.accountActionState)

        when {
            state.isLoading && state.profile == null -> CircularProgressIndicator()
            state.loadError != null && state.profile == null ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
                        Text(state.loadError.message, style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = callbacks.onRefreshProfile) { Text("Retry") }
                    }
                }
            state.draft != null -> {
                ProfileEditorCard(
                    state = state,
                    draft = state.draft,
                    callbacks = callbacks,
                    avatarUploadState = avatarUploadState,
                    avatarUploadCallbacks = avatarUploadCallbacks,
                )
                AccountLifecycleCard(
                    actionState = state.accountActionState,
                    onSignOut = callbacks.onSignOut,
                    onRequestDelete = { showDeleteDialog = true },
                )
            }
            else ->
                GuestSignInCard(
                    isAuthConfigured = isAuthConfigured,
                    isExchanging = authCallbackOutcome is AuthCallbackOutcome.Exchanging,
                    onStartOAuthSignIn = onStartOAuthSignIn,
                )
        }
    }

    if (showDeleteDialog) {
        DeleteAccountConfirmationDialog(
            isWorking = state.accountActionState is AccountActionState.Working,
            onConfirmDelete = { confirmation ->
                callbacks.onDeleteAccount(confirmation)
                showDeleteDialog = false
            },
            onDismiss = { showDeleteDialog = false },
        )
    }
}

@Composable
internal fun GuestSignInCard(
    isAuthConfigured: Boolean,
    isExchanging: Boolean,
    onStartOAuthSignIn: (OAuthProvider) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(14.dp)) {
            Text("Sign In", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                text = "Join discussions, report cabinet updates and see replies in your inbox.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (isAuthConfigured) {
                Button(
                    onClick = { onStartOAuthSignIn(OAuthProvider.DISCORD) },
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF4A51D6),
                            contentColor = Color.White,
                        ),
                    enabled = !isExchanging,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(OAuthProvider.DISCORD.label)
                }
                FilledTonalButton(
                    onClick = { onStartOAuthSignIn(OAuthProvider.GOOGLE) },
                    enabled = !isExchanging,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(OAuthProvider.GOOGLE.label)
                }
            } else {
                StatusPill(
                    label = "Sign-in is not configured in this build.",
                    tone = StatusTone.WARNING,
                )
            }
        }
    }
}

@Composable
internal fun AuthCallbackOutcomeBanner(
    outcome: AuthCallbackOutcome,
    onDismiss: () -> Unit,
) {
    when (outcome) {
        AuthCallbackOutcome.Idle -> Unit
        AuthCallbackOutcome.Exchanging ->
            StatusPill(label = "Completing sign-in...", tone = StatusTone.HEALTHY)
        is AuthCallbackOutcome.SignedIn ->
            DismissibleCallbackPill(label = "Signed in via callback", tone = StatusTone.HEALTHY, onDismiss = onDismiss)
        is AuthCallbackOutcome.PasswordRecoveryReady ->
            DismissibleCallbackPill(
                label = "Password recovery link verified",
                tone = StatusTone.HEALTHY,
                onDismiss = onDismiss,
            )
        is AuthCallbackOutcome.Failed ->
            DismissibleCallbackPill(label = outcome.message, tone = StatusTone.CRITICAL, onDismiss = onDismiss)
    }
}

@Composable
private fun DismissibleCallbackPill(
    label: String,
    tone: StatusTone,
    onDismiss: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        StatusPill(label = label, tone = tone, modifier = Modifier.weight(1f))
        TextButton(onClick = onDismiss) { Text("Dismiss") }
    }
}

@Composable
internal fun AccountActionStatusBanner(actionState: AccountActionState) {
    when (actionState) {
        is AccountActionState.SignedOut ->
            StatusPill(label = "Signed out and local account data cleared", tone = StatusTone.HEALTHY)
        is AccountActionState.Deleted ->
            StatusPill(label = "Account permanently deleted and local data cleared", tone = StatusTone.HEALTHY)
        is AccountActionState.Failed ->
            StatusPill(label = actionState.error.message, tone = StatusTone.CRITICAL)
        AccountActionState.Idle, AccountActionState.Working -> Unit
    }
}

@Suppress("LongMethod")
@Composable
private fun ProfileEditorCard(
    state: ProfileAndAccountUiState,
    draft: ProfileEditDraft,
    callbacks: ProfileAccountCallbacks,
    avatarUploadState: MediaUploadUiState,
    avatarUploadCallbacks: MediaUploadCallbacks?,
) {
    val isSuspended = state.profile?.isBanned == true
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(14.dp)) {
            Text("Profile", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            state.profile?.let { prof ->
                Text(
                    text = "Role: ${prof.role} (managed by server)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (avatarUploadCallbacks != null) {
                ProfileAvatarUploadBlock(
                    isSuspended = isSuspended,
                    uploadState = avatarUploadState,
                    callbacks = avatarUploadCallbacks,
                )
            }
            OutlinedTextField(
                value = draft.username,
                onValueChange = { v -> callbacks.onUpdateDraft { it.copy(username = v) } },
                label = { Text("Username (3-32 chars)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draft.displayName,
                onValueChange = { v -> callbacks.onUpdateDraft { it.copy(displayName = v) } },
                label = { Text("Display Name (optional, max 64)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draft.bio,
                onValueChange = { v -> callbacks.onUpdateDraft { it.copy(bio = v) } },
                label = { Text("Bio (optional, max 500)") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draft.homeCountry,
                onValueChange = { v -> callbacks.onUpdateDraft { it.copy(homeCountry = v.uppercase().take(2)) } },
                label = { Text("Home Country (2-letter ISO, e.g. JP)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (isSuspended) {
                StatusPill(
                    label = "Account suspended — profile editing is disabled (read-only mode).",
                    tone = StatusTone.CRITICAL,
                )
            }
            ProfileSaveStatus(state.saveState)
            Button(
                onClick = callbacks.onSaveProfile,
                enabled = !isSuspended && state.saveState !is ProfileSaveState.Saving,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(if (state.saveState is ProfileSaveState.Saving) "Saving..." else "Save Profile")
            }
        }
    }
}

@Composable
private fun ProfileAvatarUploadBlock(
    isSuspended: Boolean,
    uploadState: MediaUploadUiState,
    callbacks: MediaUploadCallbacks,
) {
    val avatarPickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                callbacks.onSelectPhotoUri(uri)
            }
        }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = {
                avatarPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            },
            enabled = !isSuspended && !uploadState.isInFlight(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text("Upload Profile Avatar")
        }
        if (uploadState != MediaUploadUiState.Idle) {
            MediaUploadStatusCard(
                state = uploadState,
                onRetry = callbacks.onRetryUpload,
                onCancel = callbacks.onCancelUpload,
                onDismiss = callbacks.onDismissStatus,
            )
        }
    }
}

@Composable
private fun ProfileSaveStatus(saveState: ProfileSaveState) {
    when (saveState) {
        ProfileSaveState.Saved -> StatusPill(label = "Profile saved", tone = StatusTone.HEALTHY)
        is ProfileSaveState.Failed -> StatusPill(label = saveState.error.message, tone = StatusTone.CRITICAL)
        ProfileSaveState.Idle, ProfileSaveState.Saving -> Unit
    }
}

@Composable
private fun AccountLifecycleCard(
    actionState: AccountActionState,
    onSignOut: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val busy = actionState is AccountActionState.Working
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(14.dp)) {
            Text("Account & Session", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            OutlinedButton(
                onClick = onSignOut,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Sign Out")
            }
            HorizontalDivider()
            Text(
                text =
                    "Deleting your account permanently removes your profile, push tokens, and uploaded media. " +
                        "Public forum posts and venue history remain attributed to Deleted User.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = onRequestDelete,
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Delete Account")
            }
        }
    }
}

@Composable
private fun DeleteAccountConfirmationDialog(
    isWorking: Boolean,
    onConfirmDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    val confirmed = AccountDeletionContract.isConfirmationValid(typed)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Permanently Delete Account?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "This action cannot be undone. Your account, saved profile, notifications, push tokens, " +
                        "and uploaded media will be removed. Type DELETE to confirm.",
                )
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    label = { Text("Type DELETE") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmDelete(typed) },
                enabled = confirmed && !isWorking,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            ) {
                Text(if (isWorking) "Deleting..." else "Confirm Delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
