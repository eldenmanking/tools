package screentime.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** An edit to the rules. Edits that loosen them wait [EDIT_DELAY_MS] as a [Pending]. */
@Serializable
sealed interface Change {
    /** What it edits; a newer change to the same thing replaces a pending one. */
    val key: String

    @Serializable @SerialName("allowlist")
    data class PutAllowlist(val list: Allowlist) : Change { override val key get() = "allowlist:${list.id}" }

    @Serializable @SerialName("schedule")
    data class PutSchedule(val schedule: Schedule) : Change { override val key get() = "schedule:${schedule.id}" }

    @Serializable @SerialName("place")
    data class PutPlace(val place: Place) : Change { override val key get() = "place:${place.id}" }

    @Serializable @SerialName("settings")
    data class PutSettings(val settings: Settings) : Change { override val key get() = "settings" }

    @Serializable @SerialName("delete")
    data class Delete(val kind: Kind, val id: String) : Change {
        override val key get() = "${kind.name.lowercase()}:$id"
    }

    @Serializable
    enum class Kind { ALLOWLIST, SCHEDULE, PLACE }
}

/** A loosening [change], asked for at [requestedAt], that takes effect at [effectiveAt]. */
@Serializable
data class Pending(val id: String, val change: Change, val requestedAt: Long, val effectiveAt: Long)

fun Config.apply(change: Change): Config = when (change) {
    is Change.PutAllowlist -> copy(allowlists = allowlists.filter { it.id != change.list.id } + change.list)
    is Change.PutSchedule -> copy(schedules = schedules.filter { it.id != change.schedule.id } + change.schedule)
    is Change.PutPlace -> copy(places = places.filter { it.id != change.place.id } + change.place)
    is Change.PutSettings -> copy(settings = change.settings)
    is Change.Delete -> when (change.kind) {
        Change.Kind.ALLOWLIST -> copy(allowlists = allowlists.filter { it.id != change.id })
        Change.Kind.SCHEDULE -> copy(schedules = schedules.filter { it.id != change.id })
        Change.Kind.PLACE -> copy(places = places.filter { it.id != change.id })
    }
}

/** The rules at [now]: [this] with the pending changes that are due applied, oldest first. */
fun Config.applying(pending: List<Pending>, now: Long): Config =
    pending.filter { it.effectiveAt <= now }.sortedBy { it.effectiveAt }.fold(this) { c, p -> c.apply(p.change) }

/**
 * Whether [change] could make the rules looser than [config]: let more apps through, or at more
 * times. When it's unclear, it does.
 */
fun loosens(config: Config, change: Change): Boolean = when (change) {
    is Change.PutAllowlist -> {
        val old = config.allowlist(change.list.id)
        old != null && !old.apps.containsAll(change.list.apps)
    }
    is Change.PutSchedule -> {
        val old = config.schedules.firstOrNull { it.id == change.schedule.id }
        ruleLoosens(old?.copy(name = ""), change.schedule.copy(name = ""), { it.enabled }, { it.action })
    }
    is Change.PutPlace -> {
        val old = config.place(change.place.id)
        ruleLoosens(old?.copy(name = ""), change.place.copy(name = ""), { it.enabled }, { it.action })
    }
    is Change.PutSettings -> {
        val old = config.settings
        val new = change.settings
        (old.defaultAction == Action.LOCK && (new.defaultAction == Action.OPEN || new.defaultAllowlistId != old.defaultAllowlistId)) ||
            new.extraMinutes > old.extraMinutes || new.rechargeHours < old.rechargeHours
    }
    is Change.Delete -> when (change.kind) {
        // A missing list allows nothing, so deleting one only ever tightens.
        Change.Kind.ALLOWLIST -> false
        Change.Kind.SCHEDULE -> config.schedules.firstOrNull { it.id == change.id }?.let { it.enabled && it.action == Action.LOCK } ?: false
        Change.Kind.PLACE -> config.place(change.id)?.let { it.enabled && it.action == Action.LOCK } ?: false
    }
}

/** Editing an active LOCK rule, or saving an active OPEN one, loosens; a rename alone doesn't. */
private fun <T> ruleLoosens(old: T?, new: T, enabled: (T) -> Boolean, action: (T) -> Action?): Boolean {
    if (old == new) return false
    val oldLocks = old != null && enabled(old) && action(old) == Action.LOCK
    val newOpens = enabled(new) && action(new) == Action.OPEN
    return oldLocks || newOpens
}

/** JSON for storing a [Change]. */
val ChangeJson = Json { ignoreUnknownKeys = true }

fun Change.toJson(): String = ChangeJson.encodeToString(Change.serializer(), this)

fun changeFromJson(s: String): Change = ChangeJson.decodeFromString(Change.serializer(), s)
