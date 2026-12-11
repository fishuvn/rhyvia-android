package app.rhyvia.android.core.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

fun Modifier.arcadeBackdrop(scene: ArcadeScene): Modifier =
    background(
        Brush.horizontalGradient(0f to scene.ink, 0.48f to scene.ink, 1f to scene.flare),
    ).drawBehind {
        repeat(7) { index ->
            val x = size.width * 0.63f + index * 24.dp.toPx()
            drawLine(
                color = if (index == 2) scene.highlight else Color.White.copy(alpha = 0.24f),
                start = Offset(x, 0f),
                end = Offset(x - size.height.coerceAtMost(116.dp.toPx()) * 0.62f, size.height),
                strokeWidth = if (index == 2) 4.dp.toPx() else 1.5.dp.toPx(),
            )
        }
    }

private val catalogHighlights =
    listOf(
        Color(0xFFA6FF69),
        ArcadeScene.SONGS.highlight,
        ArcadeScene.MAP.highlight,
        Color(0xFFFF8FD6),
        Color(0xFF85CFFF),
        Color(0xFFFFA866),
    )

@Composable
fun ArcadeRecord(
    scene: ArcadeScene,
    diameter: Dp,
    modifier: Modifier = Modifier,
    catalogIndex: Int? = null,
) {
    val highlight = catalogIndex?.let { catalogHighlights[abs(it % catalogHighlights.size)] } ?: scene.highlight
    Box(modifier = modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val unit = size.minDimension / 100f
            drawCircle(scene.ink, 41 * unit)
            drawCircle(Color.White, 41 * unit, style = Stroke(2 * unit))
            for (radius in listOf(30f, 34f, 38f)) {
                drawCircle(Color.White.copy(alpha = 0.24f), radius * unit, style = Stroke(unit))
            }
            for (angle in listOf(120f, 300f)) {
                drawArc(
                    color = highlight,
                    startAngle = angle,
                    sweepAngle = 36f,
                    useCenter = false,
                    topLeft = Offset(15 * unit, 15 * unit),
                    size = Size(70 * unit, 70 * unit),
                    style = Stroke(5 * unit),
                )
            }
            drawCircle(highlight, 25 * unit)
            drawStar(15 * unit, 22 * unit, 11 * unit)
            drawStar(85 * unit, 78 * unit, 8 * unit)
            drawStar(88 * unit, 16 * unit, 5 * unit)
        }
        Icon(
            imageVector = scene.icon,
            contentDescription = null,
            tint = scene.ink,
            modifier = Modifier.size(diameter * 0.34f).rotate(-12f),
        )
    }
}

private fun DrawScope.drawStar(
    x: Float,
    y: Float,
    radius: Float,
) {
    val inset = radius * 0.22f
    val path =
        Path().apply {
            moveTo(x, y - radius)
            lineTo(x + inset, y - inset)
            lineTo(x + radius, y)
            lineTo(x + inset, y + inset)
            lineTo(x, y + radius)
            lineTo(x - inset, y + inset)
            lineTo(x - radius, y)
            lineTo(x - inset, y - inset)
            close()
        }
    drawPath(path, Color.White)
}

@Composable
fun ArcadeBanner(
    scene: ArcadeScene,
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val interaction = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 112.dp)
                .clip(RoundedCornerShape(24.dp))
                .arcadeBackdrop(scene)
                .then(interaction)
                .padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Black,
                    fontStyle = FontStyle.Italic,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (onClick != null) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = scene.highlight,
                    )
                }
            }
            Text(text = detail, style = MaterialTheme.typography.bodyMedium, color = Color.White)
        }
        if (LocalDensity.current.fontScale < 1.5f) ArcadeRecord(scene, 96.dp)
    }
}
