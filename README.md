# AI-SLOT

Android Native Kotlin foundation for AI-SLOT Floating.

## Initial implementation
- Android project scaffold; application ID `com.sugionoofficial.aislot`.
- Initial version `1.0.0`.
- GitHub Actions builds a debug APK on pushes and pull requests.
- The app checks the latest public GitHub Release and displays its release page when a newer version exists.

## Build
Requires JDK 17 and Gradle 8.11.1 or compatible Gradle 8.x.

```bash
gradle assembleDebug
```
APK: `app/build/outputs/apk/debug/app-debug.apk`.

## Release signing
All installable updates must keep the same application ID and signing key. Never commit the keystore or passwords. Before publishing signed releases, configure GitHub Actions secrets: `ANDROID_KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`. Keep a secure offline backup of the keystore; losing it prevents in-place updates.

The current update check detects a newer GitHub Release and displays its release page. Automatic download/installation and floating screen observation are later stages. Android requires user confirmation to install an APK.

## Limitations
AI-SLOT presents observed data and statistical summaries. It cannot guarantee or reliably predict an independently generated slot-game result.
