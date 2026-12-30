package screentime.app

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability

/**
 * What the app needs granted, in the order to ask. [permission] is a runtime permission asked for
 * in-app; the others are granted on a system settings screen.
 */
enum class Need(val title: String, val why: String, val required: Boolean, val permission: String? = null) {
    USAGE("Usage access", "To see which app is open.", required = true),
    OVERLAY("Display over other apps", "To show the gate over a locked app.", required = true),
    NOTIFICATIONS("Notifications", "To show what's locked and until when.", required = false, Manifest.permission.POST_NOTIFICATIONS),
    BATTERY("Unrestricted battery", "So Android doesn't stop the watcher in the background.", required = false),
    LOCATION("Location", "For places, and locks that last until you leave.", required = false, Manifest.permission.ACCESS_FINE_LOCATION),
    BACKGROUND_LOCATION(
        "Location all the time",
        "So places work while the app is closed. Choose \"Allow all the time\".",
        required = false,
        Manifest.permission.ACCESS_BACKGROUND_LOCATION,
    ),
}

object Permissions {
    fun missing(context: Context): List<Need> = Need.entries.filter { !granted(context, it) }

    /** The watcher can run (it may still lack the optional ones). */
    fun canWatch(context: Context): Boolean = missing(context).none { it.required }

    /** Places work: Play services (for geofences) and location all the time. */
    fun canUsePlaces(context: Context): Boolean =
        hasPlayServices(context) && granted(context, Need.LOCATION) && granted(context, Need.BACKGROUND_LOCATION)

    fun hasPlayServices(context: Context): Boolean =
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS

    fun granted(context: Context, need: Need): Boolean = when (need) {
        Need.USAGE -> context.getSystemService(AppOpsManager::class.java)
            .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) ==
            AppOpsManager.MODE_ALLOWED
        Need.OVERLAY -> Settings.canDrawOverlays(context)
        Need.BATTERY -> context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
        else -> context.checkSelfPermission(need.permission!!) == PackageManager.PERMISSION_GRANTED
    }

    /** The system screen where the user grants [need]. */
    fun settingsIntent(context: Context, need: Need): Intent {
        val pkg = Uri.parse("package:${context.packageName}")
        return when (need) {
            Need.USAGE -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            Need.OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)
            Need.BATTERY -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
            // Runtime permissions the user declined for good are changed on the app's info screen.
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
        }
    }
}
