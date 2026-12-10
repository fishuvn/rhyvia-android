package app.rhyvia.android.catalog

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.rhyvia.android.core.designsystem.components.DifficultyBadge
import app.rhyvia.android.core.designsystem.components.StatusPill
import app.rhyvia.android.core.designsystem.components.StatusTone
import app.rhyvia.android.core.model.CanonicalGamesCatalog
import app.rhyvia.android.core.model.Game
import app.rhyvia.android.core.model.Song
import app.rhyvia.android.core.model.SongChart
import app.rhyvia.android.core.model.SongFacets
import app.rhyvia.android.core.model.SongSearchQuery
import app.rhyvia.android.core.model.SongSortOption
import app.rhyvia.android.core.model.YoutubeQueryBuilder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongsBrowserScreen(
    state: CatalogUiState,
    callbacks: SongsBrowserCallbacks,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var showFiltersSheet by rememberSaveable { mutableStateOf(false) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        if (maxWidth >= 840.dp) {
            ExpandedSongsLayout(
                state = state,
                callbacks = callbacks,
                onOpenFilters = { showFiltersSheet = true },
                onOpenUrl = { openSafeExternalHttpsUrl(context, it) },
            )
        } else {
            CompactSongsLayout(
                state = state,
                callbacks = callbacks,
                onOpenFilters = { showFiltersSheet = true },
                onOpenUrl = { openSafeExternalHttpsUrl(context, it) },
            )
        }
    }

    if (showFiltersSheet) {
        ModalBottomSheet(onDismissRequest = { showFiltersSheet = false }) {
            SongFiltersSheetContent(
                games = state.allGames,
                facets = state.facets,
                currentQuery = state.songQuery,
                onApply = { update ->
                    callbacks.onUpdateFilters(update)
                    showFiltersSheet = false
                },
                onClear = {
                    callbacks.onClearFilters()
                    showFiltersSheet = false
                },
            )
        }
    }

    val activeChart = state.selectedChart
    val activeSong = state.selectedSong
    if (activeChart != null && activeSong != null) {
        ModalBottomSheet(onDismissRequest = { callbacks.onSelectChart(null) }) {
            ChartDetailSheetContent(
                song = activeSong,
                chart = activeChart,
                onOpenExternalUrl = { openSafeExternalHttpsUrl(context, it) },
            )
        }
    }
}

@Composable
private fun ExpandedSongsLayout(
    state: CatalogUiState,
    callbacks: SongsBrowserCallbacks,
    onOpenFilters: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
    ) {
        SongsListPane(
            state = state,
            callbacks = callbacks,
            onOpenFilters = onOpenFilters,
            modifier = Modifier.weight(1f),
        )
        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
            val selected = state.selectedSong
            if (selected != null) {
                SongDetailPane(
                    song = selected,
                    showBackButton = false,
                    onBack = callbacks.onClearSelectedSong,
                    onSelectChart = callbacks.onSelectChart,
                    onOpenExternalUrl = onOpenUrl,
                )
            } else {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    Text(
                        text = "Select a song to inspect charts and gameplay links.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactSongsLayout(
    state: CatalogUiState,
    callbacks: SongsBrowserCallbacks,
    onOpenFilters: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val selected = state.selectedSong
    if (selected != null) {
        SongDetailPane(
            song = selected,
            showBackButton = true,
            onBack = callbacks.onClearSelectedSong,
            onSelectChart = callbacks.onSelectChart,
            onOpenExternalUrl = onOpenUrl,
        )
    } else {
        SongsListPane(
            state = state,
            callbacks = callbacks,
            onOpenFilters = onOpenFilters,
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun SongsListPane(
    state: CatalogUiState,
    callbacks: SongsBrowserCallbacks,
    onOpenFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var draftSearch by rememberSaveable(state.songQuery.query) {
        mutableStateOf(state.songQuery.query.orEmpty())
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.padding(vertical = 12.dp),
    ) {
        SongsHeaderRow(
            onBrowseGames = callbacks.onBrowseGames,
            onOpenFilters = onOpenFilters,
        )
        SongsSearchRow(
            draftSearch = draftSearch,
            onDraftChange = { draftSearch = it },
            onSubmit = { callbacks.onQueryTextChange(draftSearch) },
            onClear = {
                draftSearch = ""
                callbacks.onQueryTextChange("")
            },
        )
        SongsSortRow(
            activeSort = state.songQuery.sort,
            onSortSelect = callbacks.onSortSelect,
        )
        ActiveFilterSummaryRow(query = state.songQuery, onClear = callbacks.onClearFilters)
        SongsStateListBody(
            songsState = state.songsState,
            callbacks = callbacks,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
    }
}

@Composable
private fun SongsHeaderRow(
    onBrowseGames: () -> Unit,
    onOpenFilters: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = "Songs",
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.weight(1f),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedButton(onClick = onBrowseGames) {
                Icon(imageVector = Icons.Outlined.SportsEsports, contentDescription = null)
                Text(text = "Browse Games", modifier = Modifier.padding(start = 6.dp))
            }
            IconButton(
                onClick = onOpenFilters,
                modifier = Modifier.semantics { contentDescription = "Open song filters" },
            ) {
                Icon(imageVector = Icons.Outlined.Tune, contentDescription = null)
            }
        }
    }
}

@Composable
private fun SongsSearchRow(
    draftSearch: String,
    onDraftChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = draftSearch,
            onValueChange = onDraftChange,
            singleLine = true,
            label = { Text("Search songs, artists, or genres") },
            leadingIcon = { Icon(imageVector = Icons.Outlined.Search, contentDescription = null) },
            trailingIcon = {
                if (draftSearch.isNotEmpty()) {
                    IconButton(
                        onClick = onClear,
                        modifier = Modifier.semantics { contentDescription = "Clear song search" },
                    ) {
                        Icon(imageVector = Icons.Outlined.Clear, contentDescription = null)
                    }
                }
            },
            modifier = Modifier.weight(1f),
        )
        Button(onClick = onSubmit) {
            Text("Search")
        }
    }
}

@Composable
private fun SongsSortRow(
    activeSort: SongSortOption,
    onSortSelect: (SongSortOption) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        for (sortOption in SongSortOption.entries) {
            FilterChip(
                selected = activeSort == sortOption,
                onClick = { onSortSelect(sortOption) },
                label = { Text(sortOption.displayLabel) },
            )
        }
    }
}

@Composable
private fun SongsStateListBody(
    songsState: SongsLoadState,
    callbacks: SongsBrowserCallbacks,
    modifier: Modifier = Modifier,
) {
    when (songsState) {
        SongsLoadState.Loading ->
            Box(
                contentAlignment = Alignment.Center,
                modifier = modifier.semantics { contentDescription = "Loading songs" },
            ) {
                CircularProgressIndicator()
            }
        is SongsLoadState.Error ->
            CatalogErrorState(message = songsState.error.message, onRetry = callbacks.onRetry)
        is SongsLoadState.Empty ->
            CatalogEmptyState(
                title = "No songs found",
                detail =
                    if (songsState.hasActiveFilters) {
                        "Try clearing or broadening your search filters."
                    } else {
                        "No songs are currently available in this catalog."
                    },
                actionLabel = if (songsState.hasActiveFilters) "Clear filters" else "Retry",
                onAction = if (songsState.hasActiveFilters) callbacks.onClearFilters else callbacks.onRetry,
            )
        is SongsLoadState.Content ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = modifier) {
                if (songsState.isOfflineFallback || songsState.isStale) {
                    StatusPill(
                        label = songsState.statusNotice ?: "Offline — showing cached songs",
                        tone = StatusTone.WARNING,
                    )
                }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    items(items = songsState.songs, key = { it.id }) { song ->
                        SongRowCard(song = song, onClick = { callbacks.onSelectSong(song) })
                    }
                    if (songsState.totalPages > 1) {
                        item(key = "pagination-bar") {
                            PaginationFooter(
                                page = songsState.page,
                                totalPages = songsState.totalPages,
                                totalCount = songsState.totalCount,
                                onPrevious = { callbacks.onGoToPage(songsState.page - 1) },
                                onNext = { callbacks.onGoToPage(songsState.page + 1) },
                            )
                        }
                    }
                }
            }
    }
}

@Composable
private fun ActiveFilterSummaryRow(
    query: SongSearchQuery,
    onClear: () -> Unit,
) {
    val activeLabels =
        buildList {
            query.gameSlug?.let { add("Game: $it") }
            query.difficulty?.let { add("Difficulty: $it") }
            query.genre?.let { add("Genre: $it") }
            query.version?.let { add("Version: $it") }
            if (query.minLevel != null || query.maxLevel != null) {
                add("Level: ${query.minLevel ?: 0.0}–${query.maxLevel ?: 50.0}")
            }
        }
    if (activeLabels.isEmpty()) return

    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        for (label in activeLabels) {
            StatusPill(label = label, tone = StatusTone.HEALTHY)
        }
        OutlinedButton(onClick = onClear) {
            Text("Reset")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SongRowCard(
    song: Song,
    onClick: () -> Unit,
) {
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    contentDescription =
                        "${song.title} by ${song.artist}, ${song.gameName}, ${song.charts.size} charts. Open details."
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
                    text = song.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = song.gameName,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text =
                    listOfNotNull(
                        song.artist.takeIf { it.isNotBlank() },
                        song.genre.takeIf { it.isNotBlank() },
                        song.bpmText?.takeIf { it.isNotBlank() }?.let { "BPM $it" },
                    ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (song.charts.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (chart in song.charts) {
                        DifficultyBadge(
                            difficulty = chart.difficulty,
                            levelDisplay = chart.levelDisplay,
                            chartType = chart.chartType,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PaginationFooter(
    page: Int,
    totalPages: Int,
    totalCount: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    ) {
        OutlinedButton(onClick = onPrevious, enabled = page > 1) {
            Text("Previous")
        }
        Text(
            text = "Page $page / $totalPages ($totalCount)",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = onNext, enabled = page < totalPages) {
            Text("Next")
        }
    }
}

@Composable
private fun SongDetailPane(
    song: Song,
    showBackButton: Boolean,
    onBack: () -> Unit,
    onSelectChart: (SongChart) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
) {
    val curatedSongYoutube = YoutubeQueryBuilder.sanitizeCuratedYoutubeUrl(song.youtubeUrl)
    val searchSongYoutube =
        YoutubeQueryBuilder.buildGameplaySearchUrl(
            gameName = song.gameName,
            title = song.title,
        )

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    ) {
        if (showBackButton) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.semantics { contentDescription = "Back to song list" },
                ) {
                    Icon(imageVector = Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = null)
                }
                Text(text = "Song Details", style = MaterialTheme.typography.titleMedium)
            }
        }
        Text(text = song.title, style = MaterialTheme.typography.headlineMedium)
        Text(
            text = song.artist,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SongMetadataCard(song = song)
        SongVideoActionsRow(
            curatedUrl = curatedSongYoutube,
            gameplaySearchUrl = searchSongYoutube,
            onOpenExternalUrl = onOpenExternalUrl,
        )
        HorizontalDivider()
        SongChartsSection(charts = song.charts, onSelectChart = onSelectChart)
    }
}

@Composable
private fun SongMetadataCard(song: Song) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(16.dp),
        ) {
            Text(text = "Game: ${song.gameName}", style = MaterialTheme.typography.bodyMedium)
            if (song.genre.isNotBlank()) {
                Text(text = "Genre: ${song.genre}", style = MaterialTheme.typography.bodyMedium)
            }
            song.bpmText?.takeIf { it.isNotBlank() }?.let { bpm ->
                Text(text = "BPM: $bpm", style = MaterialTheme.typography.bodyMedium)
            }
            song.versionAdded?.takeIf { it.isNotBlank() }?.let { version ->
                Text(text = "Version: $version", style = MaterialTheme.typography.bodyMedium)
            }
            song.releaseDate?.takeIf { it.isNotBlank() }?.let { date ->
                Text(text = "Release Date: $date", style = MaterialTheme.typography.bodyMedium)
            }
            if (song.isLocked) {
                StatusPill(label = "Catalog entry locked", tone = StatusTone.WARNING)
            }
        }
    }
}

@Composable
private fun SongVideoActionsRow(
    curatedUrl: String?,
    gameplaySearchUrl: String,
    onOpenExternalUrl: (String) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (curatedUrl != null) {
            Button(onClick = { onOpenExternalUrl(curatedUrl) }) {
                Icon(imageVector = Icons.Outlined.PlayArrow, contentDescription = null)
                Text(text = "Curated Video", modifier = Modifier.padding(start = 6.dp))
            }
        }
        OutlinedButton(onClick = { onOpenExternalUrl(gameplaySearchUrl) }) {
            Icon(imageVector = Icons.Outlined.Search, contentDescription = null)
            Text(text = "YouTube Gameplay", modifier = Modifier.padding(start = 6.dp))
        }
    }
}

@Composable
private fun SongChartsSection(
    charts: List<SongChart>,
    onSelectChart: (SongChart) -> Unit,
) {
    Text(text = "Charts (${charts.size})", style = MaterialTheme.typography.titleMedium)
    if (charts.isEmpty()) {
        Text(
            text = "No chart metadata published for this song yet.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    for (chart in charts) {
        Card(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) {
                        contentDescription =
                            "${chart.difficulty} ${chart.chartType} level ${chart.levelDisplay}. " +
                            "Inspect chart details."
                    }.clickable(role = Role.Button) { onSelectChart(chart) },
        ) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(14.dp),
            ) {
                DifficultyBadge(
                    difficulty = chart.difficulty,
                    levelDisplay = chart.levelDisplay,
                    chartType = chart.chartType,
                )
                Text(
                    text =
                        listOfNotNull(
                            chart.totalNotes?.let { "$it notes" },
                            chart.noteDesigner?.takeIf { it.isNotBlank() },
                        ).joinToString(" · ").ifEmpty { "View chart" },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ChartDetailSheetContent(
    song: Song,
    chart: SongChart,
    onOpenExternalUrl: (String) -> Unit,
) {
    val curatedChartYoutube = YoutubeQueryBuilder.sanitizeCuratedYoutubeUrl(chart.youtubeUrl)
    val gameplaySearchUrl =
        YoutubeQueryBuilder.buildGameplaySearchUrl(
            gameName = song.gameName,
            title = song.title,
            difficulty = chart.difficulty,
            chartType = chart.chartType,
        )

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Text(text = song.title, style = MaterialTheme.typography.titleMedium)
        DifficultyBadge(
            difficulty = chart.difficulty,
            levelDisplay = chart.levelDisplay,
            chartType = chart.chartType,
        )
        Text(text = "Chart Type: ${chart.chartType}", style = MaterialTheme.typography.bodyMedium)
        chart.levelValue?.let { value ->
            Text(text = "Chart Constant / Numeric Level: $value", style = MaterialTheme.typography.bodyMedium)
        }
        chart.totalNotes?.let { notes ->
            Text(text = "Total Notes: $notes", style = MaterialTheme.typography.bodyMedium)
        }
        chart.noteDesigner?.takeIf { it.isNotBlank() }?.let { designer ->
            Text(text = "Note Designer: $designer", style = MaterialTheme.typography.bodyMedium)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
        ) {
            if (curatedChartYoutube != null) {
                Button(onClick = { onOpenExternalUrl(curatedChartYoutube) }) {
                    Text("Watch Curated")
                }
            }
            OutlinedButton(onClick = { onOpenExternalUrl(gameplaySearchUrl) }) {
                Text("Search YouTube Gameplay")
            }
        }
    }
}

@Composable
private fun SongFiltersSheetContent(
    games: List<Game>,
    facets: SongFacets,
    currentQuery: SongSearchQuery,
    onApply: (SongFilterUpdate) -> Unit,
    onClear: () -> Unit,
) {
    var selectedGame by rememberSaveable { mutableStateOf(currentQuery.gameSlug) }
    var selectedGenre by rememberSaveable { mutableStateOf(currentQuery.genre) }
    var selectedDifficulty by rememberSaveable { mutableStateOf(currentQuery.difficulty) }
    var selectedVersion by rememberSaveable { mutableStateOf(currentQuery.version) }
    var minLevelText by rememberSaveable { mutableStateOf(currentQuery.minLevel?.toString().orEmpty()) }
    var maxLevelText by rememberSaveable { mutableStateOf(currentQuery.maxLevel?.toString().orEmpty()) }
    val preset = CanonicalGamesCatalog.presetFor(selectedGame)

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
    ) {
        Text(text = "Filter Songs", style = MaterialTheme.typography.titleMedium)
        FilterChipGroup(
            title = "Game",
            options = games.map { it.slug to it.shortName },
            selectedValue = selectedGame,
            allLabel = "All Games",
            onSelect = { selectedGame = it },
        )
        FilterChipGroup(
            title = "Difficulty",
            options = preset.difficulties.map { it to it },
            selectedValue = selectedDifficulty,
            allLabel = "Any",
            onSelect = { selectedDifficulty = it },
        )
        OptionalFacetChipGroups(
            facets = facets,
            selectedGenre = selectedGenre,
            selectedVersion = selectedVersion,
            onGenreSelect = { selectedGenre = it },
            onVersionSelect = { selectedVersion = it },
        )
        LevelRangeFields(
            minLevelText = minLevelText,
            maxLevelText = maxLevelText,
            onMinChange = { minLevelText = it },
            onMaxChange = { maxLevelText = it },
        )
        FilterSheetActionButtons(
            onClear = onClear,
            onApply = {
                onApply(
                    SongFilterUpdate(
                        gameSlug = selectedGame,
                        genre = selectedGenre,
                        difficulty = selectedDifficulty,
                        minLevel = minLevelText.trim().toDoubleOrNull(),
                        maxLevel = maxLevelText.trim().toDoubleOrNull(),
                        version = selectedVersion,
                        sort = currentQuery.sort,
                    ),
                )
            },
        )
    }
}

@Composable
private fun OptionalFacetChipGroups(
    facets: SongFacets,
    selectedGenre: String?,
    selectedVersion: String?,
    onGenreSelect: (String?) -> Unit,
    onVersionSelect: (String?) -> Unit,
) {
    if (facets.genres.isNotEmpty()) {
        FilterChipGroup(
            title = "Genre",
            options = facets.genres.take(12).map { it to it },
            selectedValue = selectedGenre,
            allLabel = "Any",
            onSelect = onGenreSelect,
        )
    }
    if (facets.versions.isNotEmpty()) {
        FilterChipGroup(
            title = "Version",
            options = facets.versions.take(12).map { it to it },
            selectedValue = selectedVersion,
            allLabel = "Any",
            onSelect = onVersionSelect,
        )
    }
}

@Composable
private fun FilterSheetActionButtons(
    onClear: () -> Unit,
    onApply: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
    ) {
        OutlinedButton(onClick = onClear, modifier = Modifier.weight(1f)) {
            Text("Clear All")
        }
        Button(onClick = onApply, modifier = Modifier.weight(1f)) {
            Text("Apply")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterChipGroup(
    title: String,
    options: List<Pair<String, String>>,
    selectedValue: String?,
    allLabel: String,
    onSelect: (String?) -> Unit,
) {
    Text(text = title, style = MaterialTheme.typography.labelMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(
            selected = selectedValue == null,
            onClick = { onSelect(null) },
            label = { Text(allLabel) },
        )
        for ((value, label) in options) {
            FilterChip(
                selected = selectedValue == value,
                onClick = { onSelect(value) },
                label = { Text(label) },
            )
        }
    }
}

@Composable
private fun LevelRangeFields(
    minLevelText: String,
    maxLevelText: String,
    onMinChange: (String) -> Unit,
    onMaxChange: (String) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = minLevelText,
            onValueChange = onMinChange,
            singleLine = true,
            label = { Text("Min Level") },
            modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            value = maxLevelText,
            onValueChange = onMaxChange,
            singleLine = true,
            label = { Text("Max Level") },
            modifier = Modifier.weight(1f),
        )
    }
}

private fun openSafeExternalHttpsUrl(
    context: Context,
    rawUrl: String,
) {
    if (!rawUrl.startsWith("https://")) return
    val uri = Uri.parse(rawUrl)
    runCatching {
        CustomTabsIntent.Builder().build().launchUrl(context, uri)
    }.onFailure {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        }
    }
}
