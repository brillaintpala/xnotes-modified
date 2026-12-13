# Zenith Study — standalone Android app

This folder turns the Zenith study-planning feature into an independent Android app. It has its own Gradle build, app ID (`com.zenith.study`), launcher activity, theme, Room database, notification worker, and unit tests. It does not depend on the Notepad app, its account system, database, server, or feature navigation.

## What is included

- Dashboard with study streak, daily class and question counts, seven-day trend charts, subject progress, and due-review summary.
- Topic library with Physics, Chemistry, Maths, and custom subjects; search, emergency priorities, notes, and editable progress fields.
- Revision queue using configurable spaced-review intervals and scheduled local notifications.
- Chapter planner with ordered topics, per-chapter durations, and chained deadlines.
- Hourly Calendar sub-tab with 24 editable hour rows, persistent notes/tags, locked base tags, custom tags/subtags, day navigation, and 7/14/30-day trend charts.
- App-wide Nocturne/Light appearance preference; Hourly Calendar uses the same live theme as the rest of Zenith.
- Local-first persistence in a dedicated Room database (`zenith-study.db`); the hourly calendar is stored in its own Room table and existing v1 databases migrate automatically. No account, network permission, analytics, or cloud sync.
- Validated JSON backup export/import through Android's document picker. Import previews the backup and asks before replacing local progress; parsing is bounded to 4 MB.
- Copy of the Zenith domain model/policy/planner/UI/reminder implementation plus its JVM unit tests, extended with backup round-trip and size-limit coverage.

## Build and run

Requirements: Android Studio with Android SDK 36 and JDK 17, or a machine with the same toolchain.

1. Open this `zenith-standalone` folder as a project in Android Studio.
2. Allow Gradle sync to download the declared AndroidX/Compose dependencies.
3. Run the `app` configuration on an Android device/emulator (minimum Android 7.0 / API 24).

From a shell with JDK 17 and Android SDK configured:

```sh
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Project layout

- `app/src/main/java/com/zenith/study/ZenithModels.kt` — Room entity/DAO, topic/progress/plan models, starter curriculum, JSON persistence codec.
- `ZenithPolicy.kt` — progress scoring, topic status/search, revision scheduling, streaks, date rules.
- `ZenithPlanner.kt` — chapter deadline calculations and plan rules.
- `ZenithScreen.kt` — standalone Compose UI, dashboard, topics, emergency list, revision, planner, settings.
- `ZenithReminders.kt` — WorkManager schedules and local notifications.
- `ZenithDatabase.kt`, `MainActivity.kt`, `ZenithTheme.kt` — independent application shell and storage.
- `app/src/test/.../ZenithPolicyTest.kt` — policy, planner, streak, and JSON round-trip tests.

## Data and privacy

Study data is stored only in the app's private Room database. Uninstalling the app removes local data. The initial build intentionally has no login or network feature; add opt-in export/import or encrypted backup before relying on it across devices. Notification access is requested only when scheduling reminders.

## Next improvement targets

- Add optional encrypted backup/sync without making accounts or networking mandatory.
- Add accessibility/UI instrumentation tests for navigation, topic editing, revision actions, and planner flows.
- Add configurable subjects and starter curricula rather than assuming a fixed exam syllabus.
