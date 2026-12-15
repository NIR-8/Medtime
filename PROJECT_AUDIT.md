# MedTime complete change register

Audit baseline: `main` at commit `83ec09349e8da80eea7b69024aa66589fa2430a6` (2026-12-15).
Latest published baseline: MedTime v1.8.3. The signed Android build and release workflow for v1.8.3 completed successfully.

Status meanings:
- **Merged/source present**: implementation is visible in the current source or a merged PR; this is not proof of real-device behaviour.
- **Build verified**: GitHub Actions compiled and published the APK.
- **Device verification required**: requires installation and testing on Android hardware.
- **Outstanding**: the requested behaviour is absent, incomplete, or not yet proven.

## A. Login, branding and app identity

- [x] Full-screen OneVault sign-in / guest entry UI exists (PR #30).
- [x] First-launch ordering was corrected so the welcome screen precedes dashboard rendering (PR #34).
- [x] **Mandatory first screen on every app-icon launch, including returning guests and connected accounts.** Dedicated `LoginGateActivity` is now the launcher; guest continuation and connected-account continuation are preserved (PR #40; Android CI build passed; physical-device verification pending).
- [x] Approved capsule-and-clock launcher artwork merged (PR #36).
- [ ] Verify launcher icon, login screen, splash/entry screen and other app surfaces use the same approved artwork on an installed device.
- [ ] Compare the full-screen login layout against the One Call Pilot login-screen reference and refine the visual hierarchy while retaining approved MedTime branding.
- [ ] Review UI consistency across all MedTime screens.

## B. Medicine types, entry form and library

- [x] Ayurvedic and Pharmacy medicine categories exist in the data model and medicine form.
- [x] Dashboard pending list separates Ayurvedic sequential reminders from Pharmacy meal-timing groups.
- [x] Pharmacy meal timing controls appear only when Pharmacy is selected.
- [x] Before food and After food values are persisted (database migration v9 / PR #16).
- [x] Per-medicine administration-method choices were removed from the form; method is stored as a compatibility value.
- [x] Medicine form uses a scroll container so Morning/Afternoon/Evening controls remain reachable.
- [x] My Medicine Library and searchable tablet-library entry points exist.
- [x] One shared Ayurvedic interval control exists in the medicine library; Pharmacy medicines do not use the Ayurvedic sequential gap.
- [ ] Verify library search, category filters, alphabetical order, edit/remove and pause/resume on device.
- [ ] Confirm all old Pharmacy records with blank meal timing are handled clearly. The current code retains a separate legacy “Meal timing not set” group; there is no blank-timing selector in the form.
- [ ] Verify the shared interval is displayed only in the Ayurvedic context and that no redundant per-medicine gap selector remains.

## C. Dose timing, Taken, Missed and Undo

- [x] Sequential Ayurvedic reminders use one shared configured interval.
- [x] Taken records a timestamp and recalculates the next sequence from the latest recorded Ayurvedic dose.
- [x] Undo removes the selected dose record and requeues the medicine using the configured gap instead of restarting immediately.
- [x] Stale/duplicate PendingIntent guards exist (PR #23 / PR #29).
- [ ] Test Taken, Undo, Missed, repeated taps, multiple sessions, app resume and Vault sync with 10-minute and 30-minute saved intervals.
- [ ] Verify a Pharmacy completion never changes the Ayurvedic queue unexpectedly.
- [ ] Verify edits, deletes and restoring backups do not leave stale due timestamps or alarms.

## D. Notifications, alarms and Android permissions

- [x] Exact-while-idle alarms are used when Android grants the special access; inexact fallback and degraded-state tracking exist (PR #31).
- [x] Alarm schedule recovery on boot, app replacement, clock/time-zone changes and exact-alarm permission changes exists (PR #31).
- [x] Separate Pharmacy notifications exist for Before food, After food and legacy blank meal timing; each has a group-specific action (PR #33).
- [x] Pharmacy tablets are alphabetically sorted within each meal group.
- [x] Full-screen alarm activity, Taken, Pause and Remind Me Later actions exist.
- [x] Full-screen alarm cancels its corresponding shade notification after the activity opens.
- [ ] Verify notification delivery, sound, full-screen display, lock-screen behaviour and group actions on the user's device.
- [ ] Verify notification actions affect only the intended medicine/group and preserve the schedule.
- [x] Pharmacy Pause / Remind Me Later entries are now excluded from grouped Pharmacy notifications in PR #40 (Android CI build passed; physical-device verification pending).
- [ ] The request to eliminate every status-bar/shade notification cannot be guaranteed on Android: full-screen alarm delivery relies on a notification, and Android may show the notification fallback if full-screen-intent access is denied. Current code cancels the entry after the full-screen activity opens.
- [ ] Test Android 13+ notification permission, Android 14+ full-screen-intent permission, exact-alarm access and vendor battery restrictions.

## E. Camera and medicine photographs

- [x] In-app Camera2 preview and visible CAPTURE PHOTO control exist.
- [x] Captured image is rotated upright and physically cropped to a horizontal 2:1 frame.
- [x] Camera torch is explicitly switched off on pause/destruction/disconnect/error (PR #32).
- [ ] Verify preview controls remain visible and capture works on the user's phone.
- [ ] Verify capture result is copied into the medicine form and persists after app restart.
- [ ] Verify camera Back, Cancel, app backgrounding and torch shutdown on device.
- [ ] Perspective correction/manual image straightening is not implemented; only sensor/display rotation and centre crop exist.

## F. Backup, restore and cloud sync

- [x] Manual JSON backup exports medicine details, meal timing, session times, Ayurvedic gap settings, current-day Taken/Missed markers and embedded image bytes as Base64.
- [x] Restore recreates medicine entries and image files from the JSON backup.
- [ ] Test a real backup/restore round trip with several medicines and photographs.
- [ ] Current manual backup stores only current-day Taken/Missed booleans, not the complete six-day searchable history. Decide whether full history is required in backup.
- [ ] Current OneVault medicine export omits image URI/image bytes; medicine photographs are not included in cloud medicine sync. Manual JSON backup is the only evidenced photo-backup path.
- [x] Backup restore now clears old medicine/session alarms, notification IDs, due timestamps and pause/defer flags before replacing the medicine database (PR #40; CI/device verification pending).
- [ ] Test restore failure handling, malformed files, large photos, duplicate files, and alarm state after restore.

## G. Pause, Resume and widget

- [x] Pause and Resume functions exist and reschedule the active session.
- [x] Compact horizontal three-session progress widget exists with taken/total, pending count, missed count and session navigation.
- [ ] Verify Pause, Resume and Remind Me Later behaviour on device, including notification cancellation and next-dose timing.
- [ ] Verify widget refresh after Taken, Undo, Pause, Resume, medicine edits, backup restore and day rollover.

## H. History and tablet catalogue

- [x] Full-screen searchable dose history with Taken/Missed filters and date grouping exists.
- [x] Six-day history retention exists.
- [x] Searchable starter tablet catalogue includes common uses, plain-language mechanism summaries, cautions and information links.
- [ ] Verify history timestamps, grouping, filters, six-day cleanup and Vault sync on device.
- [ ] Review whether the requested compact tables/graphs are adequately represented; current history is a grouped list with summary metrics, not a graph.
- [ ] Verify the catalogue is clearly educational and does not prescribe doses.

## I. Anatomy Explorer and visual design

- [x] In-app full-screen 3D Anatomy Explorer WebView integration exists (PR #35).
- [x] WebView URL points to the live Cloudflare Pages anatomy page (PR #38).
- [x] Embedded explorer header received a vibrant violet/cyan/pink treatment (PR #39).
- [ ] Verify the same colourful 3D anatomical models and theme render inside MedTime on device.
- [x] External anatomy page and NIR8 `index.html` background received the shared vibrant clinical stylesheet (NIR8 PR #24; deployment reported successful).
- [x] Shared colourful anatomy treatment is implemented in the embedded website and the MedTime explorer header (NIR8 PR #24 and MedTime PR #39); physical-device visual verification remains pending.
- [x] Pregabalin entry is present in NIR8 `anatomy.html` (source confirmed); verify its rendered anatomy/target-organ content on device.

## J. Repository quality, testing and release

- [x] v1.8.3 signed APK build completed successfully in GitHub Actions (workflow run #49487020037).
- [x] v1.8.3 GitHub release is published with an APK asset.
- [ ] Install v1.8.3 on the user's Android device and complete the physical-device regression checklist.
- [ ] Add automated tests for scheduling, Taken/Undo, Pharmacy group actions, pause/resume, backup/restore and data migrations. No automated test suite was found in the inspected repository tree.
- [ ] Run a complete source review for resource leaks, stale alarms, race conditions, data migration issues and notification PendingIntent collisions.
- [ ] Run full Android build and available checks after every code change.
- [ ] Install and test the final APK on a physical Android device.
- [ ] Publish a new release only after the full audit and required tests pass.

## Release baseline

- Repository: https://github.com/NIR-8/Medtime
- Default branch: `main`
- Original source audit commit: `83ec09349e8da80eea7b69024aa66589fa2430a6`
- Current release commit: `0c486a6a8fc5ba42ba0057336f78b2aa5e807aee`
- Latest release: https://github.com/NIR-8/Medtime/releases/tag/v1.8.3
- Latest APK: https://github.com/NIR-8/Medtime/releases/download/v1.8.3/app-debug.apk
- Latest build/release workflow: https://github.com/NIR-8/Medtime/actions/runs/49487020037

This register must be updated with evidence, not assumptions. A merged PR or successful compile must never be marked as device-verified.
