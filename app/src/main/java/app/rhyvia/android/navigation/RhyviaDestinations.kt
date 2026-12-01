package app.rhyvia.android.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Top-level RHYVIA destinations matching DESIGN_AND_NAVIGATION.md.
 * M1 renders adaptive shell placeholders; full feature flows land in M2-M6.
 */
enum class TopLevelDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val milestoneTarget: String,
) {
    MAP("map", "Map", Icons.Outlined.Map, "M3"),
    GAMES("games", "Games", Icons.Outlined.SportsEsports, "M2"),
    SONGS("songs", "Songs", Icons.Outlined.LibraryMusic, "M2"),
    COMMUNITY("community", "Community", Icons.Outlined.Forum, "M5"),
    PROFILE("profile", "Profile", Icons.Outlined.Person, "M5"),
}
