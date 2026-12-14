# MedTime

**Right Medicine. Right Time. Every Time.**

Stay on schedule. Take control of your routine.


A lightweight, offline-first Android medicine reminder.

## Features
- Add and manage medicines with independent Morning, Afternoon and Evening schedules, including evening-only.
- Configure separate start times for the three day-parts.
- Set a 10–15 minute gap between medicines in each day-part.
- Intake guidance: directly on the tongue, mix with water, or custom notes.
- Per-medicine meal timing: **Before food** or **After food**, shown in medicine cards, reminders, the alarm screen and widget.
- Session-start notifications with **Start now** and **Later** actions.
- Sequential medicine reminders after a session starts, using the configured gap between doses.
- Postponed sessions remain available from the persistent notification, app and home-screen widget.
- Restores session state and active medicine reminders after reboot and clock/time-zone changes.

## Privacy and battery
- No Internet permission, account, analytics, ads, cloud sync, or polling service.
- SQLite storage stays on the device.
- Uses Android alarms for scheduled session notifications and active medicine reminders, not a continuously running service.
- Requests notification permission on Android 13+.
- Uses exact alarms when permitted, otherwise an inexact idle-compatible alarm.

## Build
Open in Android Studio with JDK 17 and Android SDK 35, then run `gradle :app:assembleDebug`.
APK output: `app/build/outputs/apk/debug/app-debug.apk`.

## Important
The app records the schedule and instructions entered by the caregiver. It does not determine doses, decide which medicines may be combined, or verify Ayurvedic medicine safety. Confirm dosage and administration instructions with a qualified clinician or pharmacist.
