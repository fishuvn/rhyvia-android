package app.rhyvia.android.core.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * WCAG 2.2 AA non-color-only difficulty badge:
 * Always combines distinct tier icon + explicit difficulty/chartType text + level + semantic color.
 */
@Composable
fun DifficultyBadge(
    difficulty: String,
    levelDisplay: String,
    chartType: String? = null,
    modifier: Modifier = Modifier,
) {
    val tier = classifyDifficultyTier(difficulty)
    val (container, content, icon) =
        when (tier) {
            DifficultyTier.ENTRY ->
                Triple(
                    MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f),
                    MaterialTheme.colorScheme.tertiary,
                    Icons.Outlined.Circle,
                )
            DifficultyTier.INTERMEDIATE ->
                Triple(
                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f),
                    MaterialTheme.colorScheme.secondary,
                    Icons.Outlined.Star,
                )
            DifficultyTier.ADVANCED ->
                Triple(
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    MaterialTheme.colorScheme.primary,
                    Icons.Outlined.Bolt,
                )
            DifficultyTier.EXTREME ->
                Triple(
                    MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
                    MaterialTheme.colorScheme.error,
                    Icons.Outlined.Whatshot,
                )
        }

    val badgeText = formatDifficultyBadgeLabel(difficulty, levelDisplay, chartType)
    val a11yDescription = formatDifficultyAccessibilityLabel(difficulty, levelDisplay, chartType)

    Surface(
        color = container,
        shape = RoundedCornerShape(8.dp),
        modifier =
            modifier.semantics(mergeDescendants = true) {
                contentDescription = a11yDescription
            },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = badgeText,
                style = MaterialTheme.typography.labelMedium,
                color = content,
                maxLines = 1,
            )
        }
    }
}

enum class DifficultyTier {
    ENTRY,
    INTERMEDIATE,
    ADVANCED,
    EXTREME,
}

fun classifyDifficultyTier(difficulty: String): DifficultyTier {
    val upper = difficulty.trim().uppercase()
    return when {
        upper in setOf("BASIC", "BEGINNER", "EASY", "NOV", "SIMPLE", "KANTAN") -> DifficultyTier.ENTRY
        upper in setOf("ADVANCED", "NORMAL", "ADV", "FUTSUU", "DIFFICULT", "HYPER", "HARD") ->
            DifficultyTier.INTERMEDIATE
        upper in setOf("EXPERT", "EXH", "MUZUKASHII", "ONI", "EXTREME", "ANOTHER", "MXM") ->
            DifficultyTier.ADVANCED
        else -> DifficultyTier.EXTREME
    }
}

fun formatDifficultyBadgeLabel(
    difficulty: String,
    levelDisplay: String,
    chartType: String? = null,
): String {
    val cleanType = chartType?.trim()?.takeIf { it.isNotEmpty() && !it.equals("STD", ignoreCase = true) }
    val prefix = if (cleanType != null) "$cleanType $difficulty" else difficulty
    return "$prefix $levelDisplay"
}

fun formatDifficultyAccessibilityLabel(
    difficulty: String,
    levelDisplay: String,
    chartType: String? = null,
): String {
    val cleanType = chartType?.trim()?.takeIf { it.isNotEmpty() }
    return if (cleanType != null) {
        "$difficulty $cleanType chart, level $levelDisplay"
    } else {
        "$difficulty chart, level $levelDisplay"
    }
}
