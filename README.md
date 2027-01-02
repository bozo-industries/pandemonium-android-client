# Pandemonium Android Client

A small Android WebView client for `https://claras.page`, maintained separately from the Pandemonium server. Android 8.0 or later is supported. ZXing Core renders the native loyalty QR widget; there is no JavaScript/native bridge.

The first launch opens Pandemonium's shared sign-in at `/ui`. Sign in there with the normal password and optional TOTP, then use Work and Finance navigation. The Android shell hides the Daemon tab; desktop navigation and direct Daemon routes remain available. Subsequent launches restore the last page when a shared session is available. Work's separate legacy password form does not create a shared Android grant.

The shell handles Android back navigation, keyboard/system-bar insets, file picking, page-load progress, and connection retry. Links outside the exact HTTPS origin open in the appropriate external app. TLS errors and cleartext requests are not bypassed.

Camera access is requested on demand for live scanning on the exact `https://claras.page` origin. Android asks for camera permission the first time; microphone and unrelated WebView permissions are never granted. Navigating away cancels pending web camera requests. Image uploads offer **Take photo** or **Choose file**; capture-enabled fields launch the camera directly. Photos use temporary, individually granted content URIs in the app cache. Cancelled captures are deleted and older captures are cleaned up when starting a new photo.

## Sessions

- Web access cookies last seven days. They remain HttpOnly and are flushed to WebView's private persistent cookie store on navigation and backgrounding.
- After shared sign-in, native code enrolls a refresh grant. Its token and binding client id are AES-GCM encrypted with an Android Keystore key; backup and device transfer are excluded.
- The foreground app checks session state on navigation, resume, and every 30 seconds. It renews access during its final day, or before loading a page after expiry. Fresh sessions do not cause network refreshes.
- A grant expires after 90 days without a successful renewal. Password/TOTP changes, server-side revocation, or logout require sign-in again.
- Each refresh uses a fresh random successor. The app saves it before sending the request so a lost response can retry the same pair without losing access. Network failures retain the pending state. The server rejects other reuse and revokes the grant.
- Refresh credentials are never sent to page JavaScript, browser storage, URLs, external apps, or logs. Clearing Android app data removes this device's stored credentials.

The server must provide `POST /api/android/enroll` and `POST /api/android/refresh`, documented in Pandemonium's `docs/operations/control.md`. The client sends `X-Pandemonium-Client: android`, the WebView user agent, and the binding cookie. Enrollment additionally sends the valid access cookie. Success returns expiry metadata; refresh installs the returned HttpOnly cookies.

## Personal Life

Open **Personal Life** from the app navigation after signing in. **Today** shows the next task and lets you complete it or supply a photo when proof is required. **Scale history** supports manual entry and lets you review suggested readings before saving. **Rewards** shows the points and euro amount before confirmation and keeps pending transfers visible.

Personal Life uses the existing Android session and requires the server's owner-only Personal Life API. The app creates no offline history of images or scale readings.

## Mail and calendar widgets

Mail and Calendar are native, resizable, scrolling home-screen widgets with a
translucent background shared with the loyalty widget. Mail shows dated read and
unread messages in the last seven elapsed days across Email's enabled connections.
It follows every page of `email.widget.mail` and deduplicates only identical
source-qualified message references; provider deduplication remains Email-owned.
A small, single-line Last synced note below each widget header shows its
last known sync time. Mail uses the oldest known source sync; an unknown time
shows a dash. The header opens Aqua Mail normally. Message taps currently report
opening unavailable because Email supplies no verified Aqua Mail locator;
Pandemonium does not add a message reader or guess message links.

Mail snapshots use separate Android-Keystore-encrypted pages and an atomic
snapshot index. A failed page or expired cursor retains the previous snapshot
with its failure state. Source availability and update failures remain recorded in the encrypted
snapshot metadata. Aged messages leave the displayed seven-day window. There
is no 100-message display limit or combined Work-cache size limit on Mail;
individual response/cache pages are bounded at 1 MiB. The server's 15-minute
snapshot lifetime and 50,000-message safety refusal produce explicit failed
updates, without claiming a truncated result complete.

Calendar shows every
planned Work shift in the current Monday–Sunday week in Europe/Berlin, including
completed shifts earlier in the week. Rows show Work's Early Shift / Late Shift
label and the complete start-end time range in Europe/Berlin. The header labels the cached week, and taps
open the existing Work page inside Pandemonium. Approved shift plans and confirmed nonworking days
follow Work's existing schedule rules.

Calendar refresh uses the existing native Android session and the read-only
`work.schedule.currentWeek` API. The source timestamp reflects Work's projection
cache; refreshing a widget does not force a new Calendar-provider read within
that cache's local day. A missing or failed Work API is shown as unavailable,
with the last successful current-week snapshot retained and dated. Older personal
agenda caches are not displayed as Work shifts. There is no shift-count cap;
responses over 1 MiB or its encrypted cache over 512,000 characters fail
explicitly rather than silently truncating.

Mail requires the existing native Android session and the owner-only
`email.widget.mail` RPC. Its summaries do not read bodies or change read state,
mailbox flags, accounts or credentials. Aqua Mail (`org.kman.AquaMail`) is needed
only to open that app from the header. No provider passwords or tokens are
configured in the widgets. Android schedules
background refresh around every 30 minutes and may defer it while offline or in
battery-saving modes. Opening the app also refreshes installed widgets. Last good
snapshots are encrypted with Android Keystore, remain readable offline, show their
age when stale, and are cleared when the session is revoked or signed out.

The server must provide the owner-only `work.schedule.currentWeek` RPC. Mail and calendar are
read-only; widget taps do not send mail or edit shifts.

## Loyalty QR widget

The home-screen widget shows static Action, REWE, and Lidl Plus passes. It reads the existing authenticated Finance wallet endpoint, stores only non-expiring QR payloads encrypted with Android Keystore, and keeps them available offline. Tap a tile to open its QR code full-screen. Opening Pandemonium refreshes the widget from the current Finance wallet.

## Clock & weather widget

The home-screen widget shows one 24-hour Central European clock and date with current Celsius readings for Regensburg and Fucecchio. Android updates the clock locally, including daylight-saving changes. The weather refresh is scheduled around every 30 minutes and may be deferred by Android. Last available readings are marked **Saved** after 90 minutes and expire after six hours.

Weather data is provided by [Open-Meteo](https://open-meteo.com/) under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Temperatures are rounded to whole degrees. The widget requests both fixed city locations without device location access or a Pandemonium sign-in.

## Personal Life scale sync

In RENPHO Health, enable sharing with Health Connect for your own profile. In Pandemonium, open **Personal Life → Scale → Connect Health Connect** and grant weight access. New RENPHO Health readings are saved in your signed-in Personal Life history. Body fat is optional and is included when RENPHO shares an unambiguous reading at the same measurement time. Muscle mass, body water, and earlier weigh-ins can still be entered manually.

If the phone supports background access and you allow it, Android schedules a sync about every 30 minutes and may defer it. Otherwise, opening **Scale** syncs readings automatically. **Stop scale sync** stops future transfers. Previously saved readings remain in Personal Life, and Android permissions can be removed in Health Connect settings.

## Build and validate

Install JDK 17 or 21 and Android SDK platform 36. Set `ANDROID_HOME` to the SDK directory (or use an untracked `local.properties`). The checked-in Gradle wrapper pins the build toolchain.

```powershell
.\gradlew.bat --no-daemon assembleDebug assembleDebugAndroidTest lintDebug
adb -s <device> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <device> install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s <device> shell am instrument -w page.claras.pandemonium.test/androidx.test.runner.AndroidJUnitRunner
```

Build the application and instrumentation APK together after source changes. The instrumentation suite uses synthetic credentials and a fake transport to check real Keystore encryption, cookie persistence, enrollment, lost-response recovery, revoked grants, logout, and origin restrictions. Backend tests separately exercise the actual HTTP protocol and durable server store.

To verify that the encrypted grant and HttpOnly cookie survive actual process death on a disposable test device, run the two-phase fixture (it clears test app session state afterward):

```powershell
adb -s <device> shell am instrument -w -e class page.claras.pandemonium.ProcessPersistenceTest -e persistencePhase seed page.claras.pandemonium.test/androidx.test.runner.AndroidJUnitRunner
adb -s <device> shell am force-stop page.claras.pandemonium
adb -s <device> shell am instrument -w -e class page.claras.pandemonium.ProcessPersistenceTest -e persistencePhase verify page.claras.pandemonium.test/androidx.test.runner.AndroidJUnitRunner
```

A real-device acceptance pass should cover sign-in, app force-stop/relaunch, keyboard and file picker, navigation among sites, airplane-mode recovery, and logout. Emulator tests and successful packaging do not establish real-device smoothness.

Debug APKs use Android's development signing key. Release signing requires a separately retained private key; do not commit signing material, passwords, captures, or local SDK paths.

For a signed release, provide `PANDEMONIUM_SIGNING_STORE` and `PANDEMONIUM_SIGNING_PASSWORD` through the local process environment, using key alias `pandemonium`, then run `gradlew.bat assembleRelease`. Without those values the release build is unsigned. Retain the same signing key for future updates; changing it prevents an in-place upgrade.

## Ownership

This repository owns only the Android shell and native credential lifecycle. Pandemonium owns authentication policy, refresh rotation/revocation, module pages, and responsive web styling. Website changes deploy from the server repository and are picked up without rebuilding this client.
