# HomePulse

HomePulse turns a tablet or phone into a full-screen clock, photo frame and memo board. It works without an account, network permission or a photo library grant. The default background is an original landscape drawn in Compose.

## Build

Open the repository root in Android Studio with Android Gradle Plugin 9.2 support. Install Android SDK Platform 37 and Build Tools 36.0.0. The app runs on Android 8.0 (API 26) and newer.

For command-line builds, point `JAVA_HOME` at a compatible JDK (17 or the Android Studio bundled JDK) and `ANDROID_HOME` at your SDK. From the project root in PowerShell:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

On macOS or Linux, use `./gradlew` instead. The debug APK is `app\build\outputs\apk\debug\app-debug.apk`. The JVM tests cover clock and slideshow timing, restoring board preferences, and retaining or releasing photo access.

## Use the board

- Tap **Customize** (the sliders on phones) to choose Twilight, Lagoon or Ember, move the clock, select system, 12-hour or 24-hour time, and toggle the date or memo. Changes save automatically.
- Tap **Add memo** or an existing note to edit up to 160 characters. Save an empty note to clear it. Hiding a note preserves its text.
- Tap **Add photos** to choose up to 30 images using Android's picker. One image stays still. For multiple images, choose 10 seconds, 30 seconds, 1 minute or 5 minutes under **Customize**. **Replace** changes the selection; **Clear** returns to the illustrated scene without deleting originals.

Only the foreground board keeps the display awake while charging. Opening an editor, leaving the app or disconnecting power restores normal timeout behavior. Swipe from the edge to reveal Android's system bars.

## Optional screen saver

On supported devices, search Android Settings for **Screen saver**, select **HomePulse** and choose when Android should start it. Leave the app and allow the screen to time out. The screen saver shows the same photos and visible memo without editing controls, so choose content suitable for anyone nearby. HomePulse never launches itself on power connection or dismisses the lock screen.

## Scope and limitations

The single Kotlin/Compose module uses a ViewModel, lifecycle-aware Flow collection and Preferences DataStore. Settings, memo and photo references stay on the device. Photos are not copied: if an original is removed or its provider revokes access, the board falls back to the scene for that slide. Pick the photos again to restore access. Screen saver availability and activation rules depend on the device. This first version has no cloud sync, weather or calendar integration.