# MedTime

**Right Medicine. Right Time. Every Time.**

Stay on schedule. Take control of your routine.

A lightweight Android medicine reminder with local-first storage and optional OneVault synchronization.

## Features

- Add and organize medicines as **Ayurvedic** or **Pharmacy** entries.
- Search a starter tablet catalogue for common uses, plain-language mechanism summaries, possible side effects, important cautions and official medicine information links.
- Schedule medicines independently for Morning, Afternoon and Evening.
- Configure separate start times for the three daily sessions.
- Set one shared interval between Ayurvedic medicines. Pharmacy reminders remain grouped at the session start.
- Record doses as Taken or Missed, undo a completion, and review searchable, date-grouped dose history.
- Set meal timing per medicine: **Before food** or **After food**.
- Capture medicine-strip photos in the camera screen. Captured photos are physically cropped to a consistent horizontal 2:1 frame and displayed in the same shape in medicine cards and full-screen reminders.
- Pause or resume individual scheduled medicines.
- Start a session immediately or postpone it, then follow sequential Ayurvedic reminders.
- View daily completion counts and progress bars in the home-screen widget.
- Back up and restore medicine schedules, photos and session Taken/Missed markers.
- Optionally connect OneVault to synchronize supported medicine and history data across supported NIR8 apps.

## Reminders and Android permissions

- Uses Android alarms for scheduled session notifications and active medicine reminders.
- Exact alarms are used when Android grants permission; otherwise Android may defer inexact alarms.
- Full-screen reminders depend on Android's full-screen-intent permission and device notification settings.
- Requests notification permission on Android 13+ and camera permission when taking a medicine photo.
- Session and reminder state is restored after reboot and clock/time-zone changes.

## Privacy

- Medicine schedules are stored locally in SQLite.
- OneVault synchronization and release-update checks require internet access and are optional.
- The app does not include advertising or analytics.
- Do not use the app to decide doses, combine medicines, or replace professional medical advice. Confirm dosage and administration instructions with a qualified healthcare professional or pharmacist.

## Build

Open in Android Studio with JDK 17 and Android SDK 35, then run:

```sh
gradle :app:assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.
