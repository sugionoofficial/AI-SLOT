# AI-SLOT

Android Native Kotlin foundation for AI-SLOT Floating.

## Current implementation

- Android application ID: `com.sugionoofficial.aislot`.
- Initial version: `1.0.0`.
- GitHub Actions builds a debug APK on pushes and pull requests.
- Manual check for the latest public GitHub Release.
- User-controlled floating overlay, started only after Android's overlay permission is granted.
- Local WIN/LOSS session counter stored on the device.
- Floating panel displays total manually recorded outcomes and the observed WIN ratio.

## Build

Requires JDK 17 and Gradle 8.11.1 or compatible Gradle 8.x.

```bash
gradle assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

## Floating panel test

1. Install the debug APK.
2. Open AI-SLOT and select **Aktifkan Izin Floating**.
3. Enable **Display over other apps** for AI-SLOT in Android settings.
4. Return to AI-SLOT and select **Jalankan Floating Panel**.
5. Open another app. The panel should remain visible above it.
6. Test **WIN +1**, **LOSS +1**, **RESET**, and **TUTUP**.

The current counter is manual input. It does not read or intercept the game website, inspect server data, or automatically identify game symbols. Screen capture and OCR will be developed separately and will require explicit Android user consent.

## Release signing

All installable updates must keep the same application ID and signing key. Never commit the keystore or passwords. Before publishing signed releases, configure GitHub Actions secrets: `ANDROID_KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`. Keep a secure offline backup of the keystore; losing it prevents in-place updates.

The current update check detects a newer GitHub Release and displays its release page. Automatic download/installation is not implemented. Android requires user confirmation to install an APK.

## Statistical limitations

AI-SLOT reports only manually entered observations at this stage. A displayed ratio describes the recorded session; it is not a forecast. Independently generated slot-game outcomes cannot be reliably predicted from previous outcomes, and the app does not promise wins.
