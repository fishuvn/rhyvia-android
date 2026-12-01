package app.rhyvia.android.venue

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.roundToInt

data class UserLocationFix(
    val lat: Double,
    val lng: Double,
    val accuracyMeters: Int? = null,
)

sealed interface LocationFixResult {
    data class Success(
        val fix: UserLocationFix,
    ) : LocationFixResult

    data object PermissionDenied : LocationFixResult

    data object ProviderDisabled : LocationFixResult

    data class Unavailable(
        val message: String,
    ) : LocationFixResult
}

interface OneShotLocationProvider {
    fun hasLocationPermission(): Boolean

    suspend fun requestCurrentLocation(): LocationFixResult
}

/**
 * Foreground-only one-shot location provider built purely on Android framework `LocationManager`.
 * Never registers continuous location updates or requests background location.
 */
@Singleton
class AndroidOneShotLocationProvider
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : OneShotLocationProvider {
        override fun hasLocationPermission(): Boolean {
            val fine =
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED
            val coarse =
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED
            return fine || coarse
        }

        @SuppressLint("MissingPermission")
        override suspend fun requestCurrentLocation(): LocationFixResult {
            if (!hasLocationPermission()) {
                return LocationFixResult.PermissionDenied
            }

            val manager =
                context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                    ?: return LocationFixResult.Unavailable("Location service is unavailable on this device.")

            val provider = selectBestEnabledProvider(manager)
            if (provider == null) {
                return LocationFixResult.ProviderDisabled
            }

            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                requestOneShotApi30(manager, provider)
            } else {
                val lastKnown = manager.getLastKnownLocation(provider)
                locationToResult(lastKnown)
            }
        }

        private fun selectBestEnabledProvider(manager: LocationManager): String? {
            val candidates =
                buildList {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        add(LocationManager.FUSED_PROVIDER)
                    }
                    add(LocationManager.GPS_PROVIDER)
                    add(LocationManager.NETWORK_PROVIDER)
                }
            return candidates.firstOrNull { candidate ->
                runCatching { manager.isProviderEnabled(candidate) }.getOrDefault(false)
            }
        }

        @SuppressLint("MissingPermission")
        private suspend fun requestOneShotApi30(
            manager: LocationManager,
            provider: String,
        ): LocationFixResult =
            suspendCancellableCoroutine { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    try {
                        manager.getCurrentLocation(
                            provider,
                            signal,
                            context.mainExecutor,
                        ) { location ->
                            if (cont.isActive) {
                                val resolved =
                                    location ?: runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
                                cont.resume(locationToResult(resolved))
                            }
                        }
                    } catch (e: SecurityException) {
                        if (cont.isActive) cont.resume(LocationFixResult.PermissionDenied)
                    } catch (e: IllegalArgumentException) {
                        if (cont.isActive) {
                            cont.resume(LocationFixResult.Unavailable(e.message ?: "Unable to read location."))
                        }
                    }
                }
            }

        private fun locationToResult(location: Location?): LocationFixResult {
            if (location == null || !location.latitude.isFinite() || !location.longitude.isFinite()) {
                return LocationFixResult.Unavailable(
                    "Current position could not be determined. Pan the map manually or try again.",
                )
            }
            val accuracy =
                if (location.hasAccuracy() && location.accuracy.isFinite()) {
                    location.accuracy.roundToInt()
                } else {
                    null
                }
            return LocationFixResult.Success(
                UserLocationFix(
                    lat = location.latitude,
                    lng = location.longitude,
                    accuracyMeters = accuracy,
                ),
            )
        }
    }
