# MedTime automation report — 2026-12-15

## Completed
- PR #34: first-launch OneVault login now appears before the dashboard; dashboard services and permission prompts are deferred until sign-in or guest entry.
- PR #34: separated Ayurvedic reminders from Pharmacy medicines on the main screen and made meal-timing controls Pharmacy-only.
- PR #34: refreshed the home-screen widget into a horizontal three-session progress layout.
- PR #35 and #38: integrated the shared NIR8 3D Anatomy Explorer in an in-app full-screen WebView and corrected its URL to https://nir8.pages.dev/anatomy.html.
- PR #36: applied the approved capsule-and-clock launcher artwork.
- Signed Android build passed. Release: [MedTime v1.8.2](https://github.com/NIR-8/Medtime/releases/tag/v1.8.2).

## Reviewed and preserved
- Existing Taken/Undo sequencing continues to use the shared Ayurvedic gap setting. The default is 10 minutes, but a device can retain a previously saved value such as 30 minutes; this app cannot inspect local SharedPreferences remotely.
- Direct camera capture and the 2:1 medicine-image crop are already present in the current code.
- The full-screen alarm activity cancels its reminder notification when it opens. Android may still show the notification fallback when full-screen-intent access is denied.
- Existing Vault authentication, encryption, Firebase keys, and database rules were not changed.

## Not included
- No perspective-straightening dependency or manual image-rotation editor was added; the existing capture/crop flow was preserved.
- No remote or device-level notification test was possible from the repository build.

## Manual device checks
- Install v1.8.2 and verify the first screen, Vault sign-in, and guest entry.
- Confirm exact-alarm and full-screen-intent permissions.
- Test Ayurvedic Taken/Undo timing with the intended saved gap, Pharmacy before/after-food grouping, and Pause/Resume.
- Verify widget refresh, camera capture/crop, and the 3D Anatomy Explorer on an internet connection.
