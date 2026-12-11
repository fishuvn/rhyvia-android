package app.rhyvia.android.catalog

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.rhyvia.android.core.designsystem.components.ArcadeRecord
import app.rhyvia.android.core.designsystem.components.ArcadeScene
import app.rhyvia.android.core.designsystem.components.DiscoverySearch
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
    if (onBack != null) BackHandler(onBack = onBack)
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
    DiscoverySearch(
        value = searchQuery,
        prompt = "Games or publishers",
        onChange = onSearchQueryChange,
        onSubmit = {},
        onClear = { onSearchQueryChange("") },
    )
}

@Composable
private fun GamesStateBody@Composable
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        ) {
            ArcadeRecord(ArcadeScene.SONGS, diameter = 52.dp)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                Text(game.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    game.publisher,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Level ${preset.levelScale} · ${preset.chartTypes.joinToString(", ")}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
        }
    }
}

@Composable
fun CatalogEmptyState(@Composable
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
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.LibraryMusic,
            contentDescription = null,
            modifier = Modifier.size(44.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(
            text = detail,
            textAlign = TextAlign.Center,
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
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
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
