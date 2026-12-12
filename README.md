# AI-SLOT

Android Native Kotlin foundation for AI-SLOT Floating.

## Current implementation

- Android application ID: `com.sugionoofficial.aislot`.
- Initial version: `1.0.0`.
- GitHub Actions builds a debug APK on pushes and pull requests.
- Automatic GitHub Release checks on app launch and every 12 hours when network is available.
- Update notification with one-tap APK download, followed by a separate Android installation confirmation.
- Download-complete notification that opens the Android package installer.
- User-controlled floating overlay, started only after Android's overlay permission is granted.
- Local WIN/LOSS session counter stored on the device.
- Android MediaProjection screen capture, started only after the user accepts Android's screen-sharing consent dialog.
- On-device text recognition with Google ML Kit Latin text recognizer.
- Latest recognized text is shown in the floating panel and kept in app-private preferences. Screen frames are processed in memory and are not saved as image files.
- OCR processing is throttled to avoid running recognition on every display frame.

## Build

Requires JDK 17 and Gradle 8.11.1 or compatible Gradle 8.x.

```bash
gradle assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

## Test floating panel and OCR

1. Install the debug APK.
2. Open AI-SLOT and select **Aktifkan Izin Floating**.
3. Enable **Display over other apps** for AI-SLOT in Android settings.
4. Return to AI-SLOT and select **Jalankan Floating Panel**.
5. Select **Mulai OCR (Izin Berbagi Layar)** and accept Android's screen capture prompt.
6. Switch to the public game page or another permitted screen. Recognized visible text should appear in the floating panel.
7. Stop OCR using **Hentikan OCR** or the persistent notification action.
8. Test **WIN +1**, **LOSS +1**, **RESET**, and **TUTUP**.

Screen capture is user-initiated and can include anything visible on the shared screen. Do not display passwords, payment details, private messages, or other sensitive information while capture is active. OCR reads visible pixels only; it does not access game APIs, server internals, hidden data, or other users' information. OCR accuracy depends on screen quality, language, layout, and text size.

The WIN/LOSS counter is still manual. OCR text is observational data and is not automatically classified as a win or loss in this stage.

## Release signing

All installable updates must keep the same application ID and signing key. Never commit the keystore or passwords. Before publishing signed releases, configure GitHub Actions secrets: `ANDROID_KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`. Keep a secure offline backup of the keystore; losing it prevents in-place updates.

The update worker checks the latest non-draft, non-prerelease GitHub Release. It notifies only when the release version is newer than the installed app and the release contains an APK asset. Tapping the update notification downloads that APK; when complete, a second notification opens Android's package installer. Android still requires the user to approve installation.

To publish a release, create a version tag such as `v1.0.1`. The `.github/workflows/publish-release.yml` workflow builds and attaches a signed APK. Configure the four signing secrets listed above first. Do not publish an APK with a different signing key from the installed production APK.

## Statistical limitations

AI-SLOT reports only manually entered observations and OCR text at this stage. A displayed ratio describes the recorded session; it is not a forecast. Independently generated slot-game outcomes cannot be reliably predicted from previous outcomes, and the app does not promise wins.
