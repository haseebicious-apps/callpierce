# CallPierce — Emergency Call Bypass & Break-Glass Siren

**CallPierce** (`io.github.haseebicious.callpierce`) is a 100% FOSS, zero-server, zero-account, zero-root, zero-Shizuku-required Android utility that guarantees incoming **cellular and VoIP calls** (Google Meet, WhatsApp, WhatsApp Business, Telegram, Signal, and custom apps) from allowlisted family contacts **audibly ring through Silent Mode, Vibrate Mode, and Do Not Disturb** using Android's isolated **Alarm audio stream (`AudioAttributes.USAGE_ALARM` / `STREAM_ALARM`)**.

Built to be safe, minimal-privilege, and simple enough to install on extended family phones (parents, spouse, siblings) and **Wi-Fi-only kids' tablets without SIM cards**.

---

## Core Features

- **Dual-Path Incoming Call Detection:**
  - **VoIP & Dialer Notification Listener:** Detects Google Meet (`tachyon` / `meetings`), WhatsApp, WhatsApp Business, Telegram / Telegram X, Signal, system dialers (strict `CATEGORY_CALL`), and any custom user-selected app.
  - **Strict Incoming vs. Ongoing Classification:** Distinguishes incoming `CallStyle` (`android.callType == 1`) and ringing heuristics from answered/ongoing (`usesChronometer`, `callType == 2`, hang-up actions) and missed calls, plus watches `AudioManager.mode` (`MODE_IN_CALL` / `MODE_IN_COMMUNICATION`) so the siren stops immediately when a call is answered.
  - **Optional Cellular Detector:** `PhoneStateReceiver` + API 31+ `TelephonyCallback` for SIM incoming caller ID (gracefully skipped on Wi-Fi-only tablets).
- **Smart Family Allowlist Matching:**
  - Matches international & local phone formats (`+971 50...`, `0097150...`, `050...`, `+1 (415)...`) while rejecting short numbers (< 7 digits) and avoiding area-code collisions.
  - Matches Unicode NFKD-normalized display names and aliases, stripping diacritics and invisible RTL/bidi marks (`\u200E`, `\u200F`, `\u202A`–`\u202E`) commonly injected by WhatsApp and Arabic/RTL locales.
- **Crash-Safe Break-Glass Alarm Siren:**
  - Plays bundled `emergency_siren.ogg`, any system Alarm ringtone, or any local audio file via `USAGE_ALARM`.
  - Saves original `STREAM_ALARM` volume synchronously before boosting and always restores it on stop, destroy, or next boot.
  - Hard failsafe auto-stop (default 45s), lock-screen **STOP SIREN** overlay, hardware **Volume Down** silence, and optional 3-second soft ramp-up.
- **Serverless Family Provisioning (Offline QR & JSON):**
  - Export selected contacts as a compressed `CP1:` QR code (Deflate + Base64URL + compact JSON v1) with automatic screen brightness boost, or save/share a `.json` file.
  - Import via offline CameraX + ZXing QR scanner (with torch toggle) or `.json` picker, with a Merge vs. Replace preview dialog.
- **Live Call Debugger ("Teach Me" Inspector):**
  - 2-minute in-memory notification inspector with one-tap **Whitelist This Caller** and an anonymized diagnostic report exporter.
- **5-Second Delayed Self-Test & OEM Health-Check Dashboard:**
  - Verifies Notification Access, DND Alarm Bypass (warns clearly if Total Silence or Alarms-blocked is active), Battery Optimization, Full-Screen Alert, and shows tailored OEM setup steps for Xiaomi HyperOS/MIUI, Samsung One UI, and OnePlus/OPPO/Realme.
- **Optional Scheduled Morning Un-Mute (Disabled by Default):**
  - Doze-immune `AlarmManager.setAlarmClock()` wake un-mute for Ringer & Notification volumes.
  - Optional power-user toggle to clear manually enabled DND on Android 15+ via a tiny Shizuku `UserService` (`cmd notification set_dnd off`). CallPierce runs 100% cleanly without Shizuku installed.

---

## Permissions Transparency (Zero `INTERNET` Permission)

CallPierce is **mathematically incapable of network exfiltration**:

- `android.permission.INTERNET` is **explicitly removed** (`tools:node="remove"`) from both `AndroidManifest.xml` and the merged APK manifest, enforced automatically in CI.
- Zero Google Play Services, zero Firebase, zero ML Kit, zero analytics, zero cloud servers.
- `dependenciesInfo { includeInApk = false; includeInBundle = false }` enabled for reproducible FOSS builds (F-Droid / ObtainX compliant).

| Permission | Required? | Purpose |
|---|---|---|
| Notification Access (`BIND_NOTIFICATION_LISTENER_SERVICE`) | **Core** | Detect incoming VoIP & dialer calls when muted/DND |
| `POST_NOTIFICATIONS` / `USE_FULL_SCREEN_INTENT` | **Core** | Show the lock-screen **STOP SIREN** alert & notification button |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_MEDIA_PLAYBACK` + `WAKE_LOCK` + `VIBRATE` | **Core** | Reliable background `USAGE_ALARM` playback & vibration |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Recommended | Prevent OEM battery killers from stopping call detection overnight |
| `READ_PHONE_STATE` + `READ_CALL_LOG` | **Optional** | Direct cellular SIM caller ID (skip on Wi-Fi-only tablets) |
| `CAMERA` | **Optional** | Offline QR scanner for family allowlist import (JSON fallback available) |
| `ACCESS_NOTIFICATION_POLICY` + `SCHEDULE_EXACT_ALARM` + `RECEIVE_BOOT_COMPLETED` | **Optional** | Only needed if you enable Scheduled Morning Un-Mute or DND policy inspection |

---

## Setup Guide

### 1. Google Meet, WhatsApp, Telegram & Signal
1. Grant **Notification Access** on the Home dashboard.
2. Add your family contacts in **Allowlist**. If a relative's Google Meet profile shows their full legal name while WhatsApp shows a nickname (e.g., `"Mom"`), add both as **Display Name** + **Aliases**.
3. Unsure what caller string an app posts? Open **Debugger** → tap **Start 2-Minute Capture** → have them ring you once → tap **Whitelist This Caller**.
4. Tap **Test Emergency Siren (5s delay)** on Home, enable Silent + DND, and lock the screen to verify audio bypass.

### 2. Xiaomi HyperOS / MIUI & OEM Devices
CallPierce automatically detects Xiaomi/Redmi/POCO, Samsung, and OnePlus/OPPO/Realme devices and displays tailored steps on Home:
- **Xiaomi / HyperOS:** App Info → Battery → **No restrictions**; enable **Background Autostart**; Other permissions → enable **Show on Lock screen** and **Display pop-up windows while running in background**; lock CallPierce in Recents.
- **DND Mode:** Ensure Do Not Disturb is set to allow **Alarms** (not "Total Silence", which blocks all alarm audio at the OS level).

### 3. Family Provisioning via QR Code
1. Set up your allowlist once on one device.
2. Open **Allowlist → Export QR** (screen brightness automatically boosts).
3. On a parent's phone or child's Wi-Fi tablet, open **Allowlist → Import QR / JSON**, scan the QR code, preview contacts, and choose **Merge** or **Replace**.

---

## Installing via Obtainium

Add this repository URL directly in **Obtainium**:

```text
https://github.com/haseebicious-apps/callpierce
```

Each GitHub Release publishes a **single signed universal APK** (`CallPierce-<tag>-universal.apk`) plus `SHA256SUMS.txt`, so Obtainium updates automatically without prompting you to pick between variants.

---

## Building & Releasing

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```

### GitHub Actions Signed Releases (Obtainium Compatible)
The release workflow automatically uses organization/repository secrets (`SIGNING_KEY_BASE64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`, or `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`).

Push a tag (e.g., `git tag v1.0.0 && git push origin v1.0.0`) or run the **Signed Release APK** workflow manually. It runs unit tests & lint first, verifies zero `INTERNET` permission, signs the single `CallPierce-<tag>-universal.apk`, generates `SHA256SUMS.txt`, and publishes a GitHub Release automatically.

---

## License

Copyright (C) 2026 CallPierce Contributors.
Licensed under the **GNU General Public License v3.0 (GPLv3)** — see [LICENSE](LICENSE).
