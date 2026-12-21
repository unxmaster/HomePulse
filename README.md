# HomePulse

HomePulse turns a tablet or phone into a full-screen clock, photo frame, memo board and optional weather display. It needs no account or photo library grant. The default background is an original landscape drawn in Compose.

## Build

Open the repository root in Android Studio with Android Gradle Plugin 9.2 support. Install Android SDK Platform 37 and Build Tools 36.0.0. The app runs on Android 8.0 (API 26) and newer.

For command-line builds, point `JAVA_HOME` at a compatible JDK (17 or the Android Studio bundled JDK) and `ANDROID_HOME` at your SDK. From the project root in PowerShell:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

On macOS or Linux, use `./gradlew` instead. The debug APK is `app\build\outputs\apk\debug\app-debug.apk`. The JVM tests cover clock and slideshow timing, saved preferences, photo grants, city search, weather updates and error recovery.

## Use the board

- Tap the **sliders icon** at the top right to customize the scene, clock position, time format, date and memo visibility. Changes save automatically.
- Tap **Add memo** or an existing note to edit up to 160 characters. Save an empty note to clear it. Hiding a note preserves its text.
- Under **Customize → Photos**, tap **Add photos** to choose up to 30 images using Android's picker. One image stays still. For multiple images, choose 10 seconds, 30 seconds, 1 minute or 5 minutes. **Replace** changes the selection; **Clear** returns to the illustrated scene without deleting originals.
- Weather appears directly below the time. On first use, choose **Use current location** and allow approximate location, or **Choose city** to search by city or postal code without location access. **Not now** leaves the board usable without weather.
- Under **Customize → Show weather**, a saved city overrides the device location until you select **Use current location**. Change between Celsius and Fahrenheit or turn off weather to stop updates without losing the selected city.
- Tap the weather icon or temperature beneath the clock to open Android's registered weather app on Android 13 or newer. It uses its own locations; Android's shortcut does not pass the board's coordinates. On older devices or if no app handles the shortcut, HomePulse shows feels-like temperature, humidity, wind and a seven-day forecast for the board location. The small information icon links to the weather source.

Only the foreground board keeps the display awake while charging. Opening an editor, leaving the app or disconnecting power restores normal timeout behavior. Swipe from the edge to reveal Android's system bars.

## Optional screen saver

On supported devices, search Android Settings for **Screen saver**, select **HomePulse** and choose when Android should start it. Leave the app and allow the screen to time out. The screen saver shows the same photos and visible memo without editing controls, so choose content suitable for anyone nearby. It uses the saved city or, when permitted, an Android location fix no more than 30 minutes old. It never prompts or requests a new fix and hides unavailable weather. HomePulse never launches itself on power connection or dismisses the lock screen.

## Scope and limitations

The single Kotlin/Compose module uses a ViewModel, lifecycle-aware Flow collection and Preferences DataStore. Settings, memo and photo references are saved locally. Photos are not copied: if an original is removed or its provider revokes access, the board falls back to the scene for that slide. Pick the photos again to restore access. Screen saver availability and activation rules depend on the device.

For weather, [Open-Meteo](https://open-meteo.com/) receives search terms and either the selected city's coordinates or, with permission, approximate device coordinates. HomePulse saves the chosen city locally, not device coordinates. It requests neither precise nor background location. While visible the board refreshes conditions every 15 minutes, retrying after a minute if unavailable. If Android cannot provide a fix, choose a city instead. The rest of the board works offline.

Weather data by Open-Meteo and location data by [GeoNames](https://www.geonames.org/) are licensed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Temperatures are converted and rounded, and weather codes are summarized. The free API is for [non-commercial use](https://open-meteo.com/en/terms).