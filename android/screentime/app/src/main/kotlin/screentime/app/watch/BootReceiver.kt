package screentime.app.watch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts the watcher after a reboot or an update; it registers the geofences again, which Android drops at boot. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = WatchService.start(context)
}
