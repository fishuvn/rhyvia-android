package app.rhyvia.android.forum

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.rhyvia.android.core.designsystem.components.ArcadeBanner
import app.rhyvia.android.core.designsystem.components.ArcadeScene
import app.rhyvia.android.core.designsystem.components.DiscoveryMenu
import app.rhyvia.android.core.designsystem.components.DiscoverySearch
import app.rhyvia.android.core.designsystem.components.StatusPill
import app.rhyvia.android.core.designsystem.components.StatusTone
import app.rhyvia.android.core.model.AbuseReportTargetType
import app.rhyvia.android.core.model.ForumPostItem
import app.rhyvia.android.core.model.ForumReplyDraft
import app.rhyvia.android.core.model.ForumSortOption
import app.rhyvia.android.core.model.ForumThreadModerationPatch
import app.rhyvia.android.core.model.ForumThreadSummary
import kotlinx.coroutines.delay

@Composable
fun ForumScreen(
    state: ForumUiState,
    callbacks: ForumCallbacks,
    modifier: Modifier = Modifier,
    onSignIn: (() -> Unit)? = null,
) {
    var showNewThreadDialog by remember { mutableStateOf(false) }

    if (state.activeDetail != null) {
        BackHandler(onBack = callbacks.onCloseThread)
        ForumThreadDetailScreen(
            detail = state.activeDetail,
            replyDraft = state.replyDraft,
            replyWriteState = state.replyWriteState,
            callbacks = callbacks,
            modifier = modifier,
        )
    } else {
        ForumDiscoveryScreen(
            state = state,
            callbacks = callbacks,
            onSignIn = onSignIn,
            onOpenNewThread = {
                val defaultCat = state.selectedCategoryId ?: state.categories.firstOrNull()?.id.orEmpty()
                callbacks.onStartThreadDraft(defaultCat)
                showNewThreadDialog = true
            },
            modifier = modifier,
        )
    }

    if (showNewThreadDialog && state.threadDraft != null) {
        NewThreadDialog(
            categories = state.categories,
            draft = state.threadDraft,
            writeState = state.threadWriteState,
            callbacks = callbacks,
            onDismiss = { showNewThreadDialog = false },
        )
    }
}

@Composable
private fun ForumDiscoveryScreen(
    state: ForumUiState,
    callbacks: ForumCallbacks,
    onSignIn: (() -> Unit)?,
    onOpenNewThread: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.fillMaxSize().padding(16.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Community", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = callbacks.onRefresh) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh discussions")
            }
        }
        if (!callbacks.accountSafety.isBanned) {
            val title = if (onSignIn == null) "New thread" else "Join in"
            val action = onSignIn ?: onOpenNewThread
            if (LocalConfiguration.current.screenHeightDp < 620 || LocalDensity.current.fontScale > 1.5f) {
                TextButton(onClick = action) { Text(if (onSignIn == null) title else "Sign in to post") }
            } else {
                ArcadeBanner(
                    scene = ArcadeScene.COMMUNITY,
                    title = title,
                    detail = if (onSignIn == null) "Start a discussion" else "Sign in to post or reply",
                    onClick = action,
                )
            }
        }
        callbacks.accountSafety.restrictionBanner?.let { banner ->
            StatusPill(label = banner, tone = StatusTone.CRITICAL)
        }
        ForumFilterHeader(state = state, callbacks = callbacks)
        state.staleBanner?.let { StatusPill(label = it, tone = StatusTone.WARNING) }
        ForumThreadListBody(state = state, callbacks = callbacks, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ForumFilterHeader(
    state: ForumUiState,
    callbacks: ForumCallbacks,
) {
    var draft by rememberSaveable(state.searchQuery) { mutableStateOf(state.searchQuery) }
    DiscoverySearch(
        value = draft,
        prompt = "Search discussions",
        onChange = { draft = it },
        onSubmit = { callbacks.onSearchQueryChange(draft) },
        onClear = {
            draft = ""
            callbacks.onSearchQueryChange("")
        },
    )
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        DiscoveryMenu(
            options = listOf(null) + state.categories.map { it.id },
            selected = state.selectedCategoryId,
            label = { id -> state.categories.firstOrNull { it.id == id }?.name ?: "All topics" },
            onSelect = callbacks.onSelectCategory,
            modifier = Modifier.weight(1f, fill = false).semantics { contentDescription = "Filter by topic" },
        )
        DiscoveryMenu(
            options = ForumSortOption.entries,
            selected = state.sort,
            label = { it.label },
            onSelect = callbacks.onSelectSort,
            modifier = Modifier.weight(1f, fill = false).semantics { contentDescription = "Sort discussions" },
        )
    }
}

@Composable
private fun EmptyDiscussions(
    state: ForumUiState,
    callbacks: ForumCallbacks,
    modifier: Modifier = Modifier,
) {
    val searching = state.searchQuery.isNotBlank()
    val filtered = searching || state.selectedCategoryId != null
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
    ) {
        Icon(Icons.Outlined.Forum, contentDescription = null, modifier = Modifier.size(44.dp))
        Text(if (filtered) "No matching threads" else "No threads yet", style = MaterialTheme.typography.titleLarge)
        Text(
            text = if (filtered) "Try another topic or search." else "Be the first to share a tip or an arcade find.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (searching) {
            OutlinedButton(onClick = { callbacks.onSearchQueryChange("") }) { Text("Clear search") }
        } else if (filtered) {
            OutlinedButton(onClick = { callbacks.onSelectCategory(null) }) { Text("All topics") }
        }
    }
}

@Composable
private fun ForumThreadListBody(
    state: ForumUiState,
    callbacks: ForumCallbacks,
    modifier: Modifier = Modifier,
) {
    when {
        state.isLoadingThreads && state.threads.isEmpty() -> CircularProgressIndicator()
        state.error != null && state.threads.isEmpty() ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
                    Text(state.error.message, style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = callbacks.onRefresh) { Text("Retry") }
                }
            }
        state.threads.isEmpty() -> EmptyDiscussions(state, callbacks, modifier)
        else ->
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = modifier) {
                items(state.threads, key = { it.id }) { thread ->
                    ThreadSummaryCard(thread = thread, onClick = { callbacks.onOpenThread(thread.id) })
                }
                if (state.hasMoreThreads) {
                    item(key = "load_more_threads") {
                        OutlinedButton(
                            onClick = callbacks.onLoadMoreThreads,
                            enabled = !state.isLoadingMoreThreads,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text(if (state.isLoadingMoreThreads) "Loading..." else "Load more threads")
                        }
                    }
                }
            }
    }
}

@Composable
private fun ThreadSummaryCard(
    thread: ForumThreadSummary,
    onClick: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().clickable { onClick() }) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (thread.isPinned) StatusPill(label = "Pinned", tone = StatusTone.HEALTHY)
                if (thread.isLocked) StatusPill(label = "Locked", tone = StatusTone.WARNING)
                thread.categoryName?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Text(thread.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                text = thread.bodyExcerpt,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "${thread.author.displayLabel} · ${thread.replyCount} replies · ${thread.lastActivityAt}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ForumThreadDetailScreen(
    detail: ForumThreadDetailUiState,
    replyDraft: ForumReplyDraft?,
    replyWriteState: ForumWriteState<ForumPostItem>,
    callbacks: ForumCallbacks,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(detail.highlightedPostId, detail.posts.size) {
        val targetId = detail.highlightedPostId ?: return@LaunchedEffect
        val postIdx = detail.posts.indexOfFirst { it.id == targetId }
        if (postIdx >= 0) {
            listState.animateScrollToItem(postIdx + 1)
            delay(3_000L)
            callbacks.onClearHighlight()
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.fillMaxSize().padding(16.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            TextButton(onClick = callbacks.onCloseThread) { Text("Back to Forum") }
            TextButton(onClick = { callbacks.onOpenThread(detail.threadId) }) { Text("Refresh") }
        }
        detail.staleBanner?.let { StatusPill(label = it, tone = StatusTone.WARNING) }
        detail.targetPostUnavailableBanner?.let { StatusPill(label = it, tone = StatusTone.WARNING) }
        ForumThreadDetailContent(
            detail = detail,
            listState = listState,
            callbacks = callbacks,
            modifier = Modifier.weight(1f),
        )
        if (detail.thread != null && replyDraft != null) {
            ReplyComposerBar(
                isLocked = detail.thread.isLocked || detail.thread.isHidden || callbacks.accountSafety.isBanned,
                draft = replyDraft,
                writeState = replyWriteState,
                onUpdateDraft = callbacks.onUpdateReplyDraft,
                onSubmit = callbacks.onSubmitReply,
            )
        }
    }
}

@Composable
private fun ForumThreadDetailContent(
    detail: ForumThreadDetailUiState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    callbacks: ForumCallbacks,
    modifier: Modifier = Modifier,
) {
    when {
        detail.isLoading && detail.thread == null -> CircularProgressIndicator()
        detail.error != null && detail.thread == null ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
                    Text(detail.error.message, style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = { callbacks.onOpenThread(detail.threadId) }) { Text("Retry") }
                }
            }
        detail.thread != null ->
            LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = modifier) {
                item(key = "thread_op") {
                    ThreadOriginalPostCard(thread = detail.thread, callbacks = callbacks)
                }
                items(detail.posts, key = { it.id }) { post ->
                    ForumPostCard(
                        post = post,
                        isHighlighted = post.id == detail.highlightedPostId,
                        callbacks = callbacks,
                    )
                }
                if (detail.hasMorePosts) {
                    item(key = "load_more_posts") {
                        OutlinedButton(
                            onClick = callbacks.onLoadMorePosts,
                            enabled = !detail.isLoadingMorePosts,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text(if (detail.isLoadingMorePosts) "Loading..." else "Load more replies")
                        }
                    }
                }
            }
    }
}

@Composable
private fun ThreadOriginalPostCard(
    thread: ForumThreadSummary,
    callbacks: ForumCallbacks,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (thread.isPinned) StatusPill(label = "Pinned", tone = StatusTone.HEALTHY)
                if (thread.isLocked) StatusPill(label = "Locked", tone = StatusTone.WARNING)
                if (thread.isHidden) StatusPill(label = "Hidden", tone = StatusTone.CRITICAL)
            }
            Text(thread.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                text = "${thread.author.displayLabel} · ${thread.createdAt}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            SafeMarkdownBody(markdown = thread.body)
            ThreadModerationActionsRow(thread = thread, callbacks = callbacks)
        }
    }
}

@Composable
private fun ThreadModerationActionsRow(
    thread: ForumThreadSummary,
    callbacks: ForumCallbacks,
) {
    val safety = callbacks.accountSafety
    var pendingPatch by remember { mutableStateOf<Pair<String, ForumThreadModerationPatch>?>(null) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        if (safety.canSubmitAbuseReport && !thread.isHidden) {
            TextButton(
                onClick = { callbacks.onReportTarget(AbuseReportTargetType.THREAD, thread.id, !thread.isHidden) },
            ) { Text("Report") }
        }
        if (safety.canModerateForum) {
            TextButton(
                onClick = {
                    callbacks.onModerateThread(thread.id, ForumThreadModerationPatch(isPinned = !thread.isPinned))
                },
            ) { Text(if (thread.isPinned) "Unpin" else "Pin") }
            TextButton(
                onClick = {
                    val label = if (thread.isLocked) "Unlock this thread?" else "Lock this thread?"
                    pendingPatch = label to ForumThreadModerationPatch(isLocked = !thread.isLocked)
                },
            ) { Text(if (thread.isLocked) "Unlock" else "Lock") }
            TextButton(
                onClick = {
                    val label = if (thread.isHidden) "Unhide this thread?" else "Hide this thread?"
                    pendingPatch = label to ForumThreadModerationPatch(isHidden = !thread.isHidden)
                },
            ) { Text(if (thread.isHidden) "Unhide" else "Hide") }
        }
    }
    pendingPatch?.let { (prompt, patch) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingPatch = null },
            title = { Text(prompt) },
            text = { Text("Server moderation permissions are re-verified before this change takes effect.") },
            confirmButton = {
                Button(
                    onClick = {
                        callbacks.onModerateThread(thread.id, patch)
                        pendingPatch = null
                    },
                ) { Text("Confirm") }
            },
            dismissButton = { TextButton(onClick = { pendingPatch = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ForumPostCard(
    post: ForumPostItem,
    isHighlighted: Boolean,
    callbacks: ForumCallbacks,
) {
    val border = if (isHighlighted) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
    val colors =
        if (isHighlighted) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f))
        } else {
            CardDefaults.cardColors()
        }
    Card(border = border, colors = colors, modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(12.dp)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = post.author.displayLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = post.createdAt,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (isHighlighted) StatusPill(label = "Linked reply", tone = StatusTone.HEALTHY)
            if (post.isHidden) StatusPill(label = "Hidden by moderator", tone = StatusTone.CRITICAL)
            SafeMarkdownBody(markdown = post.body)
            PostModerationActionsRow(post = post, callbacks = callbacks)
        }
    }
}

@Composable
private fun PostModerationActionsRow(
    post: ForumPostItem,
    callbacks: ForumCallbacks,
) {
    val safety = callbacks.accountSafety
    var confirmHideToggle by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (safety.canSubmitAbuseReport && !post.isHidden) {
            TextButton(
                onClick = { callbacks.onReportTarget(AbuseReportTargetType.POST, post.id, !post.isHidden) },
            ) { Text("Report") }
        }
        if (safety.canModerateForum) {
            TextButton(onClick = { confirmHideToggle = true }) {
                Text(if (post.isHidden) "Unhide Reply" else "Hide Reply")
            }
        }
    }
    if (confirmHideToggle) {
        val title = if (post.isHidden) "Restore hidden reply?" else "Hide this reply?"
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmHideToggle = false },
            title = { Text(title) },
            text = { Text("Server moderation permissions are re-verified before updating reply visibility.") },
            confirmButton = {
                Button(
                    onClick = {
                        callbacks.onModeratePost(post.id, !post.isHidden)
                        confirmHideToggle = false
                    },
                ) { Text("Confirm") }
            },
            dismissButton = { TextButton(onClick = { confirmHideToggle = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ReplyComposerBar(
    isLocked: Boolean,
    draft: ForumReplyDraft,
    writeState: ForumWriteState<ForumPostItem>,
    onUpdateDraft: ((ForumReplyDraft) -> ForumReplyDraft) -> Unit,
    onSubmit: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        if (writeState is ForumWriteState.Failed) {
            StatusPill(label = writeState.error.message, tone = StatusTone.CRITICAL)
        } else if (writeState is ForumWriteState.Succeeded) {
            val msg = if (writeState.idempotentDuplicate) "Reply already received" else "Reply posted"
            StatusPill(label = msg, tone = StatusTone.HEALTHY)
        }
        if (isLocked) {
            StatusPill(label = "Thread is locked for new replies", tone = StatusTone.WARNING)
            return
        }
        OutlinedTextField(
            value = draft.body,
            onValueChange = { text -> onUpdateDraft { it.copy(body = text) } },
            label = { Text("Write a reply (Markdown supported)") },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = onSubmit,
            enabled = writeState !is ForumWriteState.Submitting && draft.body.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(if (writeState is ForumWriteState.Submitting) "Posting..." else "Post Reply")
        }
    }
}
