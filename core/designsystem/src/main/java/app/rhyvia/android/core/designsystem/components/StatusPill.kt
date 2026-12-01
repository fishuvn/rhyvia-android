package app.rhyvia.android.core.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.WarningAmber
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

enum class StatusTone {
    HEALTHY,
    WARNING,
    CRITICAL,
}

/**
 * WCAG 2.2 AA non-color-only status pill: always pairs semantic color with icon + explicit text.
 */
@Composable
fun StatusPill(
    label: String,
    tone: StatusTone,
    modifier: Modifier = Modifier,
) {
    val (container, content, icon) =
        when (tone) {
            StatusTone.HEALTHY ->
                Triple(
                    MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f),
                    MaterialTheme.colorScheme.tertiary,
                    Icons.Outlined.CheckCircle,
                )
            StatusTone.WARNING ->
                Triple(
                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f),
                    MaterialTheme.colorScheme.secondary,
                    Icons.Outlined.WarningAmber,
                )
            StatusTone.CRITICAL ->
                Triple(
                    MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
                    MaterialTheme.colorScheme.error,
                    Icons.Outlined.ErrorOutline,
                )
        }

    Surface(
        color = container,
        shape = RoundedCornerShape(999.dp),
        modifier =
            modifier.semantics(mergeDescendants = true) {
                contentDescription = "${tone.name.lowercase()} status: $label"
            },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = content,
            )
        }
    }
}
