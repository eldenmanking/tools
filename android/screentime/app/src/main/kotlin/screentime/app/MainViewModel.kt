package screentime.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import screentime.app.data.AppEntry
import screentime.app.data.Repository
import screentime.app.data.launchableApps
import screentime.app.places.Geofences
import screentime.app.watch.WatchService
import screentime.core.Allowlist
import screentime.core.Change
import screentime.core.LockLength
import screentime.core.Pending
import screentime.core.Session
import screentime.core.Snapshot
import screentime.core.whenText
import java.time.ZoneId

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = Repository.get(app)

    val snapshot: StateFlow<Snapshot?> = repo.snapshots.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The time, every second, for countdowns. */
    val now: StateFlow<Long> = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(1_000)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), System.currentTimeMillis())

    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    val apps: StateFlow<List<AppEntry>> = _apps.asStateFlow()

    private val _missing = MutableStateFlow(Permissions.missing(app))
    val missing: StateFlow<List<Need>> = _missing.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages = _messages.asSharedFlow()

    val zone: ZoneId get() = ZoneId.systemDefault()

    init {
        viewModelScope.launch { _apps.value = launchableApps(app) }
    }

    /** Re-check permissions (back from a settings screen) and start the watcher if it can run now. */
    fun refresh() {
        _missing.value = Permissions.missing(getApplication())
        WatchService.start(getApplication())
    }

    /** Why the geofences couldn't be registered, if they couldn't. */
    val placesError: StateFlow<String?> = Geofences.error

    val canUsePlaces: Boolean get() = Permissions.canUsePlaces(getApplication())

    /** Why places can't be used, or null when they can. */
    val placesNote: String?
        get() = when {
            !Permissions.hasPlayServices(getApplication()) -> "Places need Google Play services, which this device doesn't have."
            !canUsePlaces -> "To use places, allow location all the time in Settings."
            else -> null
        }

    fun save(change: Change, then: () -> Unit = {}) = viewModelScope.launch {
        val p = repo.save(change)
        _messages.emit(if (p == null) "Saved" else "Loosens the rules: takes effect at ${whenText(p.effectiveAt, System.currentTimeMillis(), zone)}")
        then()
    }

    fun cancel(p: Pending) = viewModelScope.launch { repo.cancel(p) }

    fun lockNow(list: Allowlist, length: LockLength) = viewModelScope.launch {
        var here: Repository.Circle? = null
        if (length == LockLength.UNTIL_I_LEAVE) {
            val now = System.currentTimeMillis()
            val s = repo.snapshot()
            // At a place: until you leave it (a copy of its circle); anywhere else, until you leave where you are now.
            here = s.rules(now).places.firstOrNull { p -> p.enabled && s.presence[p.id]?.let { it.exitedAt == null && it.there(now) } == true }
                ?.let { Repository.Circle(it.lat, it.lng, it.radiusM) }
                ?: Geofences.here(getApplication())?.let { Repository.Circle(it.first, it.second) }
            if (here == null) {
                _messages.emit("Couldn't get your location")
                return@launch
            }
        }
        repo.lockNow(list.id, length, zone, here)
    }

    fun takeBreak(minutes: Int) = viewModelScope.launch { repo.takeBreak(minutes) }

    fun endEarly(s: Session) = viewModelScope.launch { repo.endEarly(s) }

    fun cancelBreak(s: Session) = viewModelScope.launch { repo.cancelBreak(s) }

    fun stopExtra() = viewModelScope.launch { repo.stopExtra() }

    suspend fun here(): Pair<Double, Double>? = Geofences.here(getApplication())

    fun newId() = Repository.newId()
}
