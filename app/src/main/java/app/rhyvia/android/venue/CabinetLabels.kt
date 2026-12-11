package app.rhyvia.android.venue

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import app.rhyvia.android.core.model.ClusterMarker
import app.rhyvia.android.core.model.VenueMarkersGeoJsonBuilder
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap

private data class BadgePlacement(
    val position: LatLng,
    val label: Bitmap,
)

private fun buildPlacements(
    markers: List<ClusterMarker>,
    selectedId: String?,
    isDark: Boolean,
): List<BadgePlacement> {
    val cache = mutableMapOf<String, Bitmap?>()
    return markers.mapNotNull { marker ->
        if (!marker.lat.isFinite() || !marker.lng.isFinite()) return@mapNotNull null
        val ink = VenueMarkersGeoJsonBuilder.badgeTextColor(marker, marker.id == selectedId, isDark)
        val key = CabinetBadgeImage.key(ink, marker.badgeLabel)
        val label = cache.getOrPut(key) { CabinetBadgeImage.draw(key) } ?: return@mapNotNull null
        BadgePlacement(LatLng(marker.lat, marker.lng), label)
    }
}

/** One non-interactive canvas. MapLibre keeps ownership of marker circles, hit testing and gestures. */
@Composable
internal fun CabinetLabels(
    map: MapLibreMap,
    markers: List<ClusterMarker>,
    selectedId: String?,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    val labels = remember(markers, selectedId, isDark) { buildPlacements(markers, selectedId, isDark) }
    var projection by remember(map) { mutableStateOf(map.projection, neverEqualPolicy()) }
    DisposableEffect(map) {
        val listener = MapLibreMap.OnCameraMoveListener { projection = map.projection }
        map.addOnCameraMoveListener(listener)
        onDispose { map.removeOnCameraMoveListener(listener) }
    }

    Canvas(modifier = modifier) {
        val current = projection
        val target = RectF()
        val halfWidth = 16.dp.toPx()
        val halfHeight = 10.dp.toPx()
        for (badge in labels) {
            val point = current.toScreenLocation(badge.position)
            val x = point.x
            val y = point.y
            if (x !in 0f..size.width || y !in 0f..size.height) continue
            target.set(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight)
            drawContext.canvas.nativeCanvas.drawBitmap(badge.label, null, target, null)
        }
    }
}
