/*
 * This file is part of Breezy Weather.
 *
 * Breezy Weather is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as published by the
 * Free Software Foundation, version 3 of the License.
 *
 * Breezy Weather is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Breezy Weather. If not, see <https://www.gnu.org/licenses/>.
 */

package org.breezyweather.sources.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import io.reactivex.rxjava3.core.Observable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.rx3.rxObservable
import kotlinx.coroutines.withTimeoutOrNull
import org.breezyweather.common.exceptions.LocationAccessOffException
import org.breezyweather.common.exceptions.LocationException
import org.breezyweather.common.extensions.hasPermission
import org.breezyweather.common.source.LocationPositionWrapper
import org.breezyweather.common.source.LocationSource
import org.breezyweather.common.utils.helpers.LogHelper
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

@SuppressLint("MissingPermission")
class AndroidLocationService @Inject constructor() : LocationSource {

    override val id = "native"
    override val name = "Android"

    override fun requestLocation(context: Context): Observable<LocationPositionWrapper> {
        if (!hasPermissions(context)) {
            LogHelper.log(msg = "Location permissions missing")
            throw LocationException()
        }

        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        if (!LocationManagerCompat.isLocationEnabled(manager)) {
            LogHelper.log(msg = "Location service not enabled")
            throw LocationAccessOffException()
        }

        val precise = context.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val providers = manager.getProviders(true).filter { provider ->
            provider == LocationManager.NETWORK_PROVIDER ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && provider == LocationManager.FUSED_PROVIDER) ||
                (precise && provider == LocationManager.GPS_PROVIDER)
        }
        return rxObservable {
            val liveFix = if (providers.isNotEmpty()) {
                withTimeoutOrNull(TIMEOUT_MILLIS) {
                    locationUpdates(manager, providers).first()
                }
            } else {
                null
            }
            val fix = liveFix ?: (providers + LocationManager.PASSIVE_PROVIDER)
                .mapNotNull { manager.getLastKnownLocation(it) }
                .filter { it.isRecentFix() }
                .maxByOrNull { it.elapsedRealtimeNanos }
                ?: throw LocationException()
            send(LocationPositionWrapper(latitude = fix.latitude, longitude = fix.longitude))
        }
    }

    private fun locationUpdates(manager: LocationManager, providers: List<String>) = callbackFlow<Location> {
        val listener = LocationListenerCompat { fix ->
            if (fix.isRecentFix()) trySend(fix)
        }
        try {
            for (provider in providers) {
                val request = LocationRequestCompat.Builder(1000)
                    .setQuality(
                        if (provider == LocationManager.GPS_PROVIDER) {
                            LocationRequestCompat.QUALITY_HIGH_ACCURACY
                        } else {
                            LocationRequestCompat.QUALITY_BALANCED_POWER_ACCURACY
                        }
                    )
                    .build()
                LocationManagerCompat.requestLocationUpdates(manager, provider, request, listener, Looper.getMainLooper())
            }
            awaitClose()
        } finally {
            manager.removeUpdates(listener)
        }
    }

    private fun Location.isRecentFix(): Boolean {
        val age = SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos
        return age in 0..MAX_FIX_AGE_NANOS
    }

    override val permissions: Array<String>
        get() = arrayOf(
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION
        )

    companion object {
        private val TIMEOUT_MILLIS = 15.seconds.inWholeMilliseconds
        private val MAX_FIX_AGE_NANOS = 30.seconds.inWholeNanoseconds
    }
}
