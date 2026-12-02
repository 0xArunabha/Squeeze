# Squeeze Android

On-device batch image & PDF compressor, converter, and document scanner built with Kotlin + Jetpack Compose (`v0.6.5`).

## Features

- **Live Multi-Page CameraX Scanner:** Real-time corner quad tracking overlay, Auto-Snap countdown, torch/grid toggles, live scan filters, filmstrip page inspection/retake, and continuous batch page tray.
- **Offline Searchable PDFs (OCR) & Text Copy:** Embedded bundled ML Kit text recognition writes invisible selectable text layers (`3 Tr`) onto scanned photos and non-flattened image-only PDF pages, extracts text for clipboard copy in Preview, and auto-suggests document filenames.
- **PDF Byte-Budget Fitting, Cap Splitting & Security:** Binary-search resolution + quality fitting under target caps (`200 KB`–`5 MB`), `Under cap` splitting on both single and merged PDFs, permanent burn-in pixel redaction boxes, batch filter/rotation apply-all, diagonal watermarks, and `128-bit` PDF encryption/unlock.
- **Workflow Profiles, Persistent LAN Drop & Lean Packaging:** 1-tap built-in and custom workflows, drag-handle queue reordering, left-swipe removal, lifetime savings history, persistent LAN Wi-Fi QR server across squeezes, predictive back transitions, and per-ABI split APKs + AAB bundle support.

## Building

Open `android/` in Android Studio, or build from PowerShell using Android Studio's bundled JDK:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest assembleRelease
```

The signed release APK is generated at `app/build/outputs/apk/release/app-release.apk`.
