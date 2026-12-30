# screentime: a screen time manager for Android

An Android app, built for a Pixel, that locks every app outside an allowlist when your rules say so. Everything is stored on the phone; there is no server. It's sideloaded, not on the Play Store.

```
screentime
├── README.md              --- this file
├── app                    --- the Android app (Compose, Material 3, Room, Navigation)
│   ├── src/main/kotlin/screentime/app
│   │   ├── MainActivity.kt    --- the app: Now, Rules, Lists and Settings tabs and the editors
│   │   ├── MainViewModel.kt   --- what the screens show and do, over the repository
│   │   ├── GateActivity.kt    --- full-screen gate over a locked app
│   │   ├── Permissions.kt     --- the permissions the app needs and where they're granted
│   │   ├── data               --- Room database (Db.kt) and the Repository every write goes through
│   │   ├── places             --- geofences (Play services) and the receiver recording entering and leaving
│   │   ├── ui                 --- the screens, stateless, with the Material 3 theme
│   │   └── watch              --- WatchService (the always-on watcher) and BootReceiver
│   └── src/test               --- Paparazzi screenshot tests; snapshots/ holds the recorded PNGs
├── core                   --- plain Kotlin, no Android: the model, the policy engine (Evaluate.kt), pending
│                              edits (Changes.kt), extra time, sessions, the foreground app, status text
├── build.gradle.kts, settings.gradle.kts, gradle.properties, gradlew, gradle/
└── .gitignore
```

## What it does
- **Allowlists.** Named sets of apps that stay usable while a lock using them applies, e.g. Work: mail, calendar, docs. The launcher, Settings, the phone app and this app are never locked.
- **Lock now.** Lock to one list, starting now, for 1 hour, 8 hours, until you leave where you are, or until the end of the day. Ending it early takes half an hour.
- **Breaks.** Open every app for 5, 15, 30 or 60 minutes. A break starts half an hour after you ask, and overrides everything.
- **Schedules.** Lock to a list, or open everything, on chosen days between two times. A schedule can run past midnight (22:00–7:00); the same start and end means all day.
- **Places.** Lock to a list, or open everything, while you're somewhere: a circle with a radius. The rule starts once you've been there for its grace period, and ends 2 minutes after you leave, so GPS jitter doesn't flap it.
- **Extra time.** An allowance of minutes (10 by default) that gets you past any lock, started from the gate. It counts down only while a locked app is in front, stops after a minute away from locked apps, and refills to full a set number of hours (4 by default) after you first use it.
- **Default.** What applies when no rule does: everything open, or locked to a list. With a locked default, open schedules and places mean something.
- **Edit lock.** Changes that loosen the rules take effect half an hour after you save them; stricter ones apply at once. Waiting changes show on the Now screen, where you can cancel them.

## Which rule wins
First match wins (`gateAt` in `core/Evaluate.kt`):
1. A running break: everything open. Extra time also opens a locked app while it lasts.
2. A lock you started: locked to its list. You chose it just now, so it beats scheduled or place opens.
3. An open schedule or place that applies now: everything open.
4. Lock schedules and places that apply now: locked to the apps that all their lists share.
5. Otherwise, the default.

A list that's been deleted allows nothing, so a broken rule fails closed.

## Loosening and tightening
`loosens` in `core/Changes.kt` decides, per edit, whether it waits:
- Lists: adding apps loosens; removing them, renaming, or a new list doesn't.
- Lock rules: a new or enabled lock tightens; editing, disabling or deleting an active one loosens.
- Open rules: a new, enabled or edited open rule loosens; disabling or deleting one doesn't.
- Settings: an open default, a different default list, more extra minutes or a faster refill loosen.
- When unsure, an edit counts as loosening.

A waiting edit is stored as a `Pending` with the time it takes effect. The engine reads the rules with the due ones applied, so nothing needs an alarm; the watcher writes them into the rules once a minute. A new edit to the same thing replaces a waiting one.

## How it locks apps
`WatchService` is a foreground service. While the screen is on it reads the usage events every second (Usage access), works out the app in front, judges the rules, and starts `GateActivity` over an app they lock (Display over other apps). Since Android 15 an app may start an activity from the background only while it shows an overlay window, so the watcher shows a 1-pixel one just before opening the gate and drops it 3 seconds later.

Never locked: the launcher, Settings, the phone, the package installer, this app, and screens other apps open (Google sign-in and account pickers, the share sheet, the photo picker). The permission dialog is let through only over this app, so a locked app can't keep raising its own to stay in front.

Places use Play services geofences, registered again at boot and whenever the places change; each registration reports whether you're inside or out, in case you came or went meanwhile. A lock until you leave gets its own circle (a copy of the place you're at, or 150 m around where you are), which goes once the lock ends. They need location "Allow all the time" and Google Location Accuracy (Settings > Location > Location services); without it registering fails, the Rules screen says so, the watcher retries each minute, and "until I leave" is hidden. On a device without Play services, places and "until I leave" are hidden and the rest works.

### Tested
On emulators (Android 13 and Android 16, Pixel-sized): locking and the gate (it covers a locked app within about a second, also from the background on Android 16), allowed apps, extra time (metered while a locked app is in front, stops after a minute away), breaks (from the Now screen and the gate, which closes itself when the break starts), ending a lock early, a lock until the end of the day across midnight, schedules and their editor, the 30-minute wait on loosening edits and cancelling one, the default lock, arriving at a place and its grace period, leaving it (reported when the geofences are registered again), a lock until you leave ending when you do and its marker being cleaned up, the in-app permission requests, dark mode, and the watcher coming back after a reboot, an update and its process being killed. Not tested: Play services reporting a leave as it happens, which the emulator's GPS doesn't drive; check that on the phone.

### Limits
- Force-stopping the app (App info > Force stop) stops the watcher until the app is opened again. Uninstalling removes it.
- Only the app in front is checked: a locked app in split screen beside an allowed one, or in picture-in-picture, isn't covered.
- Changing the phone's clock moves every time-based rule with it.

## Storage, and syncing later
Room (`data/Db.kt`) holds the lists, schedules, places, settings, sessions, presence at places, extra time and pending edits. Every write goes through `Repository`, which is where a sync with a remote would hook in. The rows a sync would exchange (lists, schedules, places, settings, sessions) have UUID ids, an `updatedAt` and a `deletedAt` tombstone instead of being deleted. Presence, extra time and pending edits are the device's own.

## Build and install
Builds need JDK 17 and the Android SDK (`sdk.dir` in `local.properties`, which git ignores).

```bash
./gradlew :core:test :app:verifyPaparazziDebug :app:assembleRelease
```

The release APK is signed with the local debug key: `app/build/outputs/apk/release/app-release.apk`. Record new screenshots with `:app:recordPaparazziDebug`.

To install on the Pixel without a cable, turn on Developer options, then Wireless debugging. Pair once with `adb pair <ip>:<pairing port>` and the code it shows, then:

```bash
adb connect <ip>:<port>
adb install -r app/build/outputs/apk/release/app-release.apk
```

## Setup on the phone
Open the app and allow, from Settings:
- Usage access and Display over other apps (required).
- Notifications, unrestricted battery (so Android doesn't stop the watcher).
- Location, then location all the time, for places and "until I leave".

Then make a list, and a schedule or a place that uses it. For places, also make sure Google Location Accuracy is on (Settings > Location > Location services).
