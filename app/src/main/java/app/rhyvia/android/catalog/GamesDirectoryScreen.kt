package app.rhyvia.android.catalog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.rhyvia.android.core.designsystem.components.StatusPill
import app.rhyvia.android.core.designsystem.components.StatusTone
import app.rhyvia.android.core.model.CanonicalGamesCatalog
import app.rhyvia.android.core.model.Game

@Composable
fun GamesDirectoryScreen(
    searchQuery: String,
    state: GamesLoadState,
    callbacks: GamesDirectoryCallbacks,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        GamesDirectoryHeader(onRefresh = callbacks.onRefresh, onBack = onBack)
        GamesSearchField(
            searchQuery = searchQuery,
            onSearchQueryChange = callbacks.onSearchQueryChange,
        )
        GamesStateBody(
            state = state,
            callbacks = callbacks,
        )
    }
}

@Composable
private fun GamesDirectoryHeader(
    onRefresh: () -> Unit,
    onBack: (() -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.weight(1f),
        ) {
            if (onBack != null) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.semantics { contentDescription = "Back to songs" },
                ) {
                    Icon(imageVector = Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = null)
                }
            }
            Text(
                text = "Browse Games",
                style = MaterialTheme.typography.headlineMedium,
            )
        }
        IconButton(
            onClick = onRefresh,
            modifier = Modifier.semantics { contentDescription = "Refresh games directory" },
        ) {
            Icon(imageVector = Icons.Outlined.Refresh, contentDescription = null)
        }
    }
}

@Composable
private fun GamesSearchField(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = searchQuery,
        onValueChange = onSearchQueryChange,
        singleLine = true,
        label = { Text("Search rhythm games or publishers") },
        leadingIcon = { Icon(imageVector = Icons.Outlined.Search, contentDescription = null) },
        trailingIcon = {
            if (searchQuery.isNotEmpty()) {
                IconButton(
                    onClick = { onSearchQueryChange("") },
                    modifier = Modifier.semantics { contentDescription = "Clear game search" },
                ) {
                    Icon(imageVector = Icons.Outlined.Clear, contentDescription = null)
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun GamesStateBody(
    state: GamesLoadState,
    callbacks: GamesDirectoryCallbacks,
) {
    when (state) {
        GamesLoadState.Loading ->
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .semantics { contentDescription = "Loading games directory" },
            ) {
                CircularProgressIndicator()
            }
        is GamesLoadState.Error ->
            CatalogErrorState(
                message = state.error.message,
                onRetry = callbacks.onRefresh,
            )
        is GamesLoadState.Empty ->
            CatalogEmptyState(
                title = "No matching rhythm games",
                detail =
                    if (state.query.isNotBlank()) {
                        "No games matched \"${state.query}\"."
                    } else {
                        "The games directory is currently empty."
                    },
                actionLabel = if (state.query.isNotBlank()) "Clear search" else "Retry",
                onAction = {
                    if (state.query.isNotBlank()) {
                        callbacks.onSearchQueryChange("")
                    } else {
                        callbacks.onRefresh()
                    }
                },
            )
        is GamesLoadState.Content -> GamesGridContent(state = state, onGameClick = callbacks.onGameClick)
    }
}

@Composable
private fun GamesGridContent(
    state: GamesLoadState.Content,
    onGameClick: (Game) -> Unit,
) {
    if (state.isOfflineFallback || state.isStale) {
        StatusPill(
            label = state.statusNotice ?: "Offline — showing cached games",
            tone = StatusTone.WARNING,
        )
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 280.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(items = state.games, key = { it.id }) { game ->
            GameDirectoryCard(
                game = game,
                onClick = { onGameClick(game) },
            )
        }
    }
}

@Composable
private fun GameDirectoryCard(
    game: Game,
    onClick: () -> Unit,
) {
    val preset = CanonicalGamesCatalog.presetFor(game.slug)
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    contentDescription =
                        "${game.name} by ${game.publisher}, level scale ${preset.levelScale}. Open songs."
                }.clickable(role = Role.Button, onClick = onClick),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(16.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = game.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = game.shortName,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = "Publisher: ${game.publisher}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "Scale ${preset.levelScale} · Charts: ${preset.chartTypes.joinToString(", ")}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun CatalogEmptyState(
    title: String,
    detail: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxWidth().padding(24.dp),
    ) {
        StatusPill(label = title, tone = StatusTone.WARNING)
        Text(
            text = detail,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = onAction) {
            Text(actionLabel)
        }
    }
}

@Composable
fun CatalogErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxWidth().padding(24.dp),
    ) {
        StatusPill(label = "Unable to load catalog", tone = StatusTone.CRITICAL)
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onRetry) {
            Text("Retry")
        }
    }
}
