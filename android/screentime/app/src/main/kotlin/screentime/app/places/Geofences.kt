package screentime.app.places

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import screentime.app.Permissions
import screentime.app.data.Repository
import screentime.core.Place

/** Registers a geofence per place with Play services; [GeofenceReceiver] records entering and leaving. */
object Geofences {
    private const val TAG = "Geofences"

    /** Why registering the geofences last failed, for the Rules screen; null when it worked. */
    val error = MutableStateFlow<String?>(null)

    private fun intent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, GeofenceReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    /** Replace the registered geofences with [places]' (enabled ones, and markers). Does nothing without permission. */
    // One registration at a time, or an older one finishing last could put back geofences since removed.
    private val syncing = Mutex()

    @SuppressLint("MissingPermission")
    suspend fun sync(context: Context, places: List<Place>) = syncing.withLock {
        if (!Permissions.canUsePlaces(context)) return@withLock
        val client = LocationServices.getGeofencingClient(context)
        runCatching {
            client.removeGeofences(intent(context)).await()
            val fences = places.filter { it.enabled }.map {
                Geofence.Builder()
                    .setRequestId(it.id)
                    .setCircularRegion(it.lat, it.lng, it.radiusM.toFloat())
                    .setExpirationDuration(Geofence.NEVER_EXPIRE)
                    .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                    .build()
            }
            if (fences.isNotEmpty()) {
                val request = GeofencingRequest.Builder()
                    // Where you are now, inside or out: you may have come or gone while they weren't registered.
                    .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER or GeofencingRequest.INITIAL_TRIGGER_EXIT)
                    .addGeofences(fences)
                    .build()
                client.addGeofences(request, intent(context)).await()
            }
        }.onSuccess { error.value = null }.onFailure {
            Log.w(TAG, "couldn't register geofences", it)
            error.value = if ((it as? ApiException)?.statusCode == GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE) {
                "Places aren't working: turn on Google Location Accuracy (Settings > Location > Location services)."
            } else {
                "Places aren't working right now; trying again."
            }
        }
    }

    /** Where you are now (lat, lng), or null without location. */
    @SuppressLint("MissingPermission")
    suspend fun here(context: Context): Pair<Double, Double>? {
        if (!Permissions.hasPlayServices(context) || !Permissions.granted(context, screentime.app.Need.LOCATION)) return null
        return runCatching {
            LocationServices.getFusedLocationProviderClient(context)
                .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, CancellationTokenSource().token).await()
                ?.let { it.latitude to it.longitude }
        }.getOrNull()
    }
}

/** Records entering and leaving places. */
class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) return
        val repo = Repository.get(context)
        val ids = event.triggeringGeofences.orEmpty().map { it.requestId }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (event.geofenceTransition) {
                    Geofence.GEOFENCE_TRANSITION_ENTER -> ids.forEach { repo.entered(it) }
                    Geofence.GEOFENCE_TRANSITION_EXIT -> ids.forEach { repo.exited(it) }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
