<div align="center">
  <img src="docs/icon.svg" width="96" height="96" alt="Orbit app icon" />
  <h1>Orbit</h1>
  <p><strong>A private, offline-first productivity app for Android.</strong></p>
  <p>Notes · Tasks · Calendar · Habits</p>

  ![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)
  ![Kotlin](https://img.shields.io/badge/Kotlin-2.2.21-7F52FF?logo=kotlin&logoColor=white)
  ![Jetpack Compose](https://img.shields.io/badge/Compose-BOM%202025.12.01-4285F4?logo=jetpackcompose&logoColor=white)
  ![Room](https://img.shields.io/badge/Room-2.8.4-4285F4)
  ![License](https://img.shields.io/badge/License-MIT-yellow.svg)
  [![Android CI](https://github.com/NFlux87/Note_Application/actions/workflows/android.yml/badge.svg)](https://github.com/NFlux87/Note_Application/actions/workflows/android.yml)
</div>

## Overview

Orbit is a complete native Android productivity application built with Kotlin, Jetpack Compose, and Room. It is designed to work entirely offline: there are no accounts, servers, analytics, telemetry, or cloud dependencies. The app does not declare the `INTERNET` permission at all.

Everything lives in a local SQLite database, including rich notes, recurring tasks, habit schedules, and the reminder ledger. Notes and settings survive process death normally, and expired or missed reminders are reconciled on app start and resume.

## Features

| Surface | Capabilities |
| --- | --- |
| **Notes** | Block-based rich-text editor with paragraphs, H1/H2 headings, bulleted and numbered lists, and checklists. Inline bold, italic, underline, and font sizes from 10–40 sp. Insert images from the photo picker or camera. Full-text search, pinning, archiving, sorting, autosave, and permanent delete with confirmation. |
| **Tasks** | Title, description, priority, all-day or timed due dates, and recurring schedules (every N days, selected weekdays, monthly by day, or custom intervals). Recurring tasks materialize independent occurrences. Complete, undo, reschedule, edit, and delete tasks, with completed history preserved. |
| **Reminders** | Multiple offsets per task (at task time, 5/10/30 minutes before, 1 hour, or 1 day before) and optional daily habit reminders. Notifications include **DONE** and **SNOOZE** actions; snooze re-arms after 10 minutes. A single `AlarmManager` alarm points at the next event in a persistent ledger. |
| **Calendar** | Monthly grid with per-day pending and completed counts. Tap any date to create a task already anchored to that day, then open the task directly. |
| **Habits** | Scheduled habits (daily, selected weekdays, monthly, or custom intervals) and weekly-target habits. Track completion history, current and best streaks, weekly quota progress, monthly completions, and lifetime completion percentage. Schedule changes take effect the following Monday without rewriting past history. |
| **Settings** | Dark High Contrast and OLED Black themes, notification toggles and channel status, default task-reminder offset, exact-alarm access shortcut, and an in-app explanation of Android delivery limitations. |

## Tech stack

| Component | Choice |
| --- | --- |
| Language | Kotlin 2.2.21 |
| UI | Jetpack Compose with Material 3 (Compose BOM 2025.12.01) |
| Architecture | Single `:app` module, unidirectional screen state, application-scoped dependency container |
| Persistence | Room 2.8.4 over SQLite via KSP2; schema exported to `app/schemas` |
| Background work | `AlarmManager` for exact reminders, `WorkManager` for reconciliation recovery |
| Serialization | Kotlinx Serialization JSON for recurring rules, habit schedules, and note documents |
| Images | Coil 3.3.0 rendering files from app-private internal storage |
| Build | Gradle 8.13 (wrapper), Android Gradle Plugin 8.11.1, JDK 17 |
| Min / target / compile SDK | 26 / 36 / 36 |

## Architecture

```mermaid
flowchart TB
    UI["Compose UI<br/>Notes · Tasks · Calendar · Habits · Settings"] --> VM["ViewModels<br/>screen state and actions"]
    VM --> UC["Domain use cases<br/>OccurrenceGenerator · NoteDocumentEditor · HabitStatisticsCalculator"]
    VM --> REPO["Repositories<br/>transactional data access"]
    UC --> REPO
    REPO --> DB[("Room / SQLite<br/>orbit.db v1")]
    REPO --> IMG["Private image storage<br/>filesDir/note_images"]
    REM["ReminderCoordinator<br/>ledger · alarms"] --> DB
    REM --> ALARM["AlarmManager"]
    ALARM --> RX["Broadcast receivers<br/>alarm · boot · time change"]
    RX --> NOTIF["Notifications<br/>Done · Snooze"]
    NOTIF --> ACTION["ReminderActionReceiver"]
    ACTION --> REM
```

The app uses a small, explicit dependency container (`AppContainer`) instead of a DI framework. `OrbitApplication` creates it once; screens and receivers obtain repositories from it. There is no global service locator and no hidden network layer.

### Data model

Room schema version 1 contains ten entities:

| Table | Purpose |
| --- | --- |
| `notes` | Note metadata, search text, serialized document JSON, pin/archive state |
| `note_images` | Image metadata with a foreign key to `notes` and cascading delete |
| `tasks` | Task definitions, priority, due date/time, recurring rule JSON |
| `task_occurrences` | Materialized occurrences with title/description/priority snapshots and completion timestamps |
| `task_reminders` | Reminder offsets attached to a task definition |
| `habits` | Habit identity, start date, and optional daily reminder time |
| `habit_schedules` | Versioned frequency rules keyed by effective date |
| `habit_entries` | One completion row per habit and day |
| `app_preferences` | Single-row preferences: theme, notification toggle, default reminder, last tab, note sort |
| `reminder_events` | Persistent delivery ledger keyed by owner and trigger time |

## Project layout

```
.
├── app/
│   ├── schemas/                         # Exported Room schema (checked in)
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/com/orbit/productivity/
│       │   │   ├── OrbitApplication.kt  # Container creation and cold-start reconciliation
│       │   │   ├── MainActivity.kt      # Single activity, edge-to-edge, reminder intents
│       │   │   ├── AppContainer.kt      # Dependency container
│       │   │   ├── data/                # Entities, DAOs, database, repositories
│       │   │   ├── domain/              # Recurrence, document editing, habit statistics
│       │   │   ├── notifications/       # Alarm scheduling, receivers, notification factory
│       │   │   ├── ui/                  # Compose screens, theme, navigation, components
│       │   │   └── utils/               # Private image storage
│       │   └── res/
│       ├── test/                        # JVM unit tests
│       └── androidTest/                 # Instrumented Room and editor tests
├── dist/app-debug.apk                   # Prebuilt debug APK
├── docs/icon.svg                        # README icon
├── gradle/libs.versions.toml            # Version catalog
├── .github/workflows/android.yml        # CI: unit tests and debug APK
└── app/build.gradle.kts
```

## Build from source

### Requirements

- JDK 17
- Android SDK Platform 36
- Android SDK Build-Tools 35.0.0
- An `ANDROID_HOME` environment variable or a `local.properties` file containing `sdk.dir=...`

The Gradle wrapper downloads Gradle 8.13 automatically; no system Gradle installation is required.

```bash
git clone https://github.com/NFlux87/Note_Application.git
cd Note_Application

export JAVA_HOME="$HOME/.cache/orbit-android/jdk-17"   # or any JDK 17
export ANDROID_HOME="$HOME/Android/Sdk"

./gradlew :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. A prebuilt copy is committed at `dist/app-debug.apk`:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows, use `gradlew.bat` instead of `./gradlew`.

## Testing

```bash
# JVM unit tests: recurrence arithmetic, document editing, habit statistics, reminder planning
./gradlew :app:testDebugUnitTest

# Instrumented tests: Room repositories and the native rich-text editor (device or emulator required)
./gradlew :app:connectedDebugAndroidTest
```

The suite currently contains **38 JVM tests** and **25 instrumented tests**. CI runs the JVM suite and assembles a debug APK on every push and pull request to `main`; instrumented tests are not run in CI because they require an Android runtime.

## Continuous integration

`.github/workflows/android.yml` runs on pushes, pull requests, and manual dispatch:

1. Check out the repository and install JDK 17.
2. Install Android SDK Platform 36 and Build-Tools 35.0.0.
3. Run `:app:testDebugUnitTest`.
4. Run `:app:assembleDebug` and upload the APK as the `orbit-debug-apk` artifact.

## Design notes

- **Block documents, not HTML.** Notes persist as versioned JSON (`schemaVersion = 1`) with typed blocks. Formatting is stored as ranges and applied to native `EditText` spans, so rendering and editing remain consistent offline.
- **Private image durability.** Imported images are copied into `filesDir/note_images/<uuid>.png`; the app never persists a temporary content URI or external path.
- **Occurrences are real rows.** Recurring tasks generate rows across a 60-day horizon plus the next sparse interval. Completing one occurrence does not affect another. Editing a series updates incomplete occurrences from today forward while leaving completed snapshots untouched.
- **Habit history is immutable.** Frequency revisions take effect the following Monday. Past completions are evaluated against the schedule that was active on their date, so streaks and quotas remain stable.
- **One alarm, one ledger.** `reminder_events` stores every pending, delivered, skipped, cancelled, or snoozed reminder. A single exact `setExactAndAllowWhileIdle` alarm targets the earliest pending event; on fire, due events dispatch and the next alarm is scheduled.
- **Graceful degradation.** If exact-alarm access is denied on Android 12+, the app falls back to inexact while-idle scheduling and reports the reduced precision in Settings.

## Privacy

- No network permission, no analytics SDK, no account system, and no cloud backup (`android:allowBackup="false"`).
- Notes, images, tasks, habits, and settings remain in the app sandbox.
- Uninstalling Orbit removes its local database and private images. The current version has no export or cloud restore path.
- Reminder text appears on notifications; lock-screen visibility is set to private.

## Android limitations

- Force-stopping the app cancels pending alarms until Orbit is reopened.
- Doze, battery optimizations, and manufacturer restrictions can delay inexact or even exact alarms.
- Revoking notification or exact-alarm permission pauses or reduces reminder delivery; Settings shows the live permission state.
- Reboot recovery starts after the device is unlocked.
- Notes autosave after a short idle pause, and Back waits for the pending save. An abrupt power loss during that pause is not guaranteed lossless.

## License

MIT — see [LICENSE](LICENSE). Copyright (c) 2026 NFlux87.
