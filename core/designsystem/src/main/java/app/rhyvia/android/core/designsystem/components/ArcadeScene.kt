package app.rhyvia.android.core.designsystem.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

enum class ArcadeScene(
    val ink: Color,
    val flare: Color,
    val highlight: Color,
    val icon: ImageVector,
) {
    MAP(Color(0xFF1E1752), Color(0xFF6636FA), Color(0xFF3DFFDB), Icons.Filled.LocationOn),
    SONGS(Color(0xFF3D0D61), Color(0xFFF71985), Color(0xFFFFE33B), Icons.Filled.MusicNote),
    COMMUNITY(Color(0xFF0A2959), Color(0xFF1461FC), Color(0xFF3DFFDB), Icons.Filled.Forum),
    PROFILE(Color(0xFF450F36), Color(0xFFFF4542), Color(0xFFFFE33B), Icons.Filled.SportsEsports),
}
