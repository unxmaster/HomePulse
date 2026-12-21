# HomePulse

HomePulse turns a tablet or phone into a full-screen clock, photo frame, memo board and optional weather display. The board needs no account or photo library grant. Weather requires a Google Weather API key. The default background is an original landscape drawn in Compose.

## Build

Open the repository root in Android Studio with Android Gradle Plugin 9.2 support. Install Android SDK Platform 37 and Build Tools 36.0.0. The app runs on Android 8.0 (API 26) and newer.

For command-line builds, point `JAVA_HOME` at a compatible JDK (17 or the Android Studio bundled JDK) and `ANDROID_HOME` at your SDK. From the project root in PowerShell:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

On macOS or Linux, use `./gradlew` instead. The debug APK is `app\build\outputs\apk\debug\app-debug.apk`. The JVM tests cover clock and slideshow timing, saved preferences, photo grants, weather updates, forecasts and error recovery. No key is needed to build or run tests.

## Use the board

- Tap the **sliders icon** at the top right to customize the scene, clock position, time format, date and memo visibility. Changes save automatically.
- Tap **Add memo** or an existing note to edit up to 160 characters. Save an empty note to clear it. Hiding a note preserves its text.
- Under **Customize → Photos**, tap **Add photos** to choose up to 30 images using Android's picker. One image stays still. For multiple images, choose 10 seconds, 30 seconds, 1 minute or 5 minutes. **Replace** changes the selection; **Clear** returns to the illustrated scene without deleting originals.

Only the foreground board keeps the display awake while charging. Opening an editor, leaving the app or disconnecting power restores normal timeout behavior. Swipe from the edge to reveal Android's system bars.

## Google Weather

1. For testing, eligible personal Google accounts can get a [Maps Demo Key](https://developers.google.com/maps/documentation/weather/demo-key) at no cost (100 requests per API per day). For regular use, [enable the Weather API and billing](https://developers.google.com/maps/documentation/weather/get-api-key) in Google Cloud. Restrict the key to the Weather API and set quotas.
2. Tap **Set up Google Weather** below the clock or **Customize → Google Weather API key**. Enter your key on the device and save. Use the same dialog to replace or remove it. HomePulse encrypts the key using Android Keystore; never put a key in source control or the APK.
3. Allow approximate location for local weather, or **Choose city** to search by city or postal code without location access. A saved city overrides the device location until you select **Use current location**. In **Customize**, switch units or turn off **Show weather** to stop updates without losing settings.

Tap the weather readout to open Android's registered weather app on Android 13 or newer. That app uses its own locations. When no compatible app is available, HomePulse opens **Daily** with seven days of highs and lows. Switch to **Hourly** for the next 24 hours in the board location's local time. Each tab loads on demand and reuses its results while the window stays open.

This starter uses a personal key, not a shared production secret. Requests include the app package (`com.unxmaster.homepulse`) and signing certificate fingerprint. Before distribution, [verify Android key restrictions](https://developers.google.com/maps/api-security-best-practices) with the actual signing certificate and endpoints. For a shared key, use an authenticated server proxy instead of distributing it to clients.

## Optional screen saver

On supported devices, search Android Settings for **Screen saver**, select **HomePulse** and choose when Android should start it. Leave the app and allow the screen to time out. The screen saver shows the same photos and visible memo without editing controls, so choose content suitable for anyone nearby. It uses the saved city or, when permitted, an Android location fix no more than 30 minutes old. It never prompts or requests a new fix and hides unavailable weather. HomePulse never launches itself on power connection or dismisses the lock screen.

## Scope and limitations

The single Kotlin/Compose module uses a ViewModel, lifecycle-aware Flow collection and Preferences DataStore. Settings, memo and photo references are saved locally. Photos are not copied: if an original is removed or its provider revokes access, the board falls back to the scene for that slide. Pick the photos again to restore access. Screen saver availability and activation rules depend on the device.

Android's Geocoder handles city searches and may not be available on every device. Google Weather receives the selected city's coordinates or, with permission, approximate device coordinates. HomePulse saves the chosen city locally, not device fixes or forecasts. It requests neither precise nor background location. While visible, the board refreshes conditions every 15 minutes, retries transient failures after one minute and backs off for an hour on rate limits. The rest of the board works offline.