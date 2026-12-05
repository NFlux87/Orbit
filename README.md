# Orbit — Native Offline Android Productivity

Orbit is a complete native Android productivity application built with Kotlin, Jetpack Compose, and Room. It is completely offline-first with no remote servers, telemetry, cloud dependencies, or accounts.

## Deliverables
- **Installable APK**: `dist/app-debug.apk` (and `app/build/outputs/apk/debug/app-debug.apk`)
- **Package name**: `com.orbit.productivity`
- **Minimum SDK**: API 26 (Android 8.0 Oreo)
- **Target / Compile SDK**: API 36
- **Architecture**: Single `:app` module with Gradle Kotlin DSL, Version Catalog (`libs.versions.toml`), Android Gradle Plugin 8.11.1, Kotlin 2.2.21, Jetpack Compose (BOM 2025.12.01), Room 2.8.4 via KSP2, and Coil 3.3.0 for local private image rendering.

## Architecture & Structure
```
app/src/main/java/com/orbit/productivity/
├── OrbitApplication.kt           # Lifecycle, container initialization, cold-start reconciliation
├── MainActivity.kt               # Single-activity host, intent/deep-link handling, edge-to-edge
├── AppContainer.kt               # Application-scoped dependency container with explicit injection
├── data/
│   ├── database/OrbitDatabase.kt # Platform Room SQLite database (`orbit.db`, v1)
│   ├── entity/Entities.kt        # 10 Room entity tables with explicit foreign keys and indices
│   ├── dao/Daos.kt               # Indexed DAOs with Flow queries and batch operations
│   └── repository/               # Transactional repositories (Notes, Tasks, Habits, Preferences)
├── domain/
│   ├── model/Models.kt           # Sealed recurrence rules, document block models, statistics
│   └── usecase/
│       ├── OccurrenceGenerator.kt         # Arithmetic recurrence generator (Days, Weeks, Months)
│       ├── NoteDocumentEditor.kt          # Rich-text block editor engine (spans, splits, joins)
│       └── HabitStatisticsCalculator.kt   # History-preserving streak, quota, and lifetime statistics
├── notifications/
│   ├── ReminderCoordinator.kt   # Persistent alarm coordinator, dirty flag, batch processing
│   ├── NotificationFactory.kt   # Channels, actionable notifications (DONE, SNOOZE, REMIND LATER)
│   ├── AlarmTriggerReceiver.kt  # AlarmManager tick receiver with async application scope
│   ├── ReminderActionReceiver.kt# Idempotent action receiver for notification buttons
│   ├── SystemEventReceiver.kt   # Boot, time change, and exact alarm permission state receiver
│   └── ReminderReconcileWorker.kt# WorkManager recovery worker for ledger overflow
├── ui/
│   ├── navigation/OrbitNavHost.kt# 4-tab bottom navigation with multi-backstack state retention
│   ├── theme/OrbitTheme.kt      # Dark High Contrast (#050505) and optional OLED Black (#000000)
│   ├── components/              # Shared ProductivityCard, MonthGrid, Date/Time/Reminder controls
│   ├── notes/                   # Notes list, native RichBlockEditText, toolbar, private storage
│   ├── tasks/                   # Tasks list, TaskRow, TaskFormScreen, TaskDetailScreen
│   ├── calendar/                # Monthly calendar grid, indicators, selected-date inline creation
│   ├── habits/                  # Habits list, HabitRow, HabitFormScreen, HabitDetailScreen
│   └── settings/                # Theme selector, notification permission status, disclosures
└── utils/
    └── NoteImageStore.kt        # Private storage manager (`filesDir/note_images/<uuid>.png`)
```

## Key Engineering Decisions
- **Document Model**: Block-based document schema (`schemaVersion = 1`) persisted as structured JSON in Room. Supported block kinds: `PARAGRAPH`, `HEADING1`, `HEADING2`, `BULLET`, `NUMBERED`, `CHECKLIST`, `IMAGE`. Inline formatting (`bold`, `italic`, `underline`, `sizeSp`) is applied natively via `StyleSpan`, `UnderlineSpan`, and `AbsoluteSizeSpan` within `RichBlockEditText` (`AndroidView`).
- **Private Image Durability**: Images imported via PhotoPicker or Camera are copied into the app's internal sandbox (`filesDir/note_images/<uuid>.png`). Neither temporary content URIs nor external storage paths are persisted, guaranteeing permanent offline access.
- **Independent Task Occurrences**: Recurring tasks materialize discrete `TaskOccurrenceEntity` rows with unique keys (`yyyy-MM-dd`) across a 60-day horizon plus next sparse interval. Completing one occurrence never impacts others. Editing a recurring series updates future occurrences from today forward while preserving completed historical snapshots.
- **Schedule-Aware Habits**: Habit frequency revisions take effect the strictly following Monday to prevent mid-week quota ambiguity. Historical completions are evaluated against their effective schedule revisions, maintaining accurate streaks and denominators.
- **Alarm Architecture**: A single `AlarmManager.setExactAndAllowWhileIdle` alarm is scheduled for the earliest pending event in the `reminder_events` ledger. When triggered, due events are dispatched and the next alarm is scheduled. Actionable notifications feature `DONE` and `SNOOZE` (10m delay) buttons that execute transactionally.
- **System Limitations**: System Force-Stop cancels all pending alarms until the user reopens the app. When exact alarm access is denied on modern Android (API 31+), the app automatically falls back to inexact while-idle scheduling with clear user indicators.

## Building and Verification
```sh
export JAVA_HOME="$HOME/.cache/orbit-android/jdk-17"
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"

# Build debug APK and run behavior unit tests
./gradlew :app:assembleDebug :app:testDebugUnitTest

# Install canonical APK
adb install -r dist/app-debug.apk
```
