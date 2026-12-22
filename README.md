# HomePulse

HomePulse turns a tablet or phone into a full-screen clock, photo frame, memo board and optional weather display. No account, API key or photo library grant is needed. The default background is an original landscape drawn in Compose.

## Build

Open the repository root in Android Studio with Android Gradle Plugin 9.2 support. Install Android SDK Platform 37 and Build Tools 36.0.0. The app runs on Android 8.0 (API 26) and newer.

For command-line builds, point `JAVA_HOME` at a compatible JDK (17 or the Android Studio bundled JDK) and `ANDROID_HOME` at your SDK. From the project root in PowerShell:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

On macOS or Linux, use `./gradlew` instead. The debug APK is `app\build\outputs\apk\debug\app-debug.apk`. JVM tests include Compose interactions and a Robolectric-hosted screen saver with simulated calendar, lock and charging changes. No device is required. The first run downloads the Android test runtime.

## Use the board

- Tap the **sliders icon** at the top right to customize the scene, time format, date, memo and upcoming events. Changes save automatically.
- Tap the **clock**, then swipe the hours, minutes or seconds, or tap the arrows. Choose one second to 24 hours and tap **Start**. HomePulse asks the default Clock app to start a timer. If several apps are available without a default, choose one or go back without starting a countdown. Check Clock to confirm the alarm. If no app can be opened, HomePulse shows a **Silent** countdown with no alarm.
- Tap the countdown to manage the timer in **Clock**. Tap the main clock to **Hide countdown** or **Start another**. Neither stops the original timer in Clock. **Time’s up** dismisses only the board display.
- Tap **Add memo** or the full-width note at the bottom of the board to edit up to 160 characters. If saving fails, the draft stays open for retry. Save an empty note to clear it. Hiding a note preserves its text.
- With **Show upcoming events** enabled, choose **Clock and events layout** in Customize. In landscape, put the clock on either side with events opposite, or center both with events below the clock. In portrait, events stay below the clock and weather.
- Allow Android’s calendar permission to see ongoing and upcoming events for today and the next six days. **Customize → Calendars** lets you choose one or more visible device calendars. All are included by default. HomePulse saves only the selected calendar IDs, not their contents. The board shows titles, dates and times. Tap an event to see its full details in larger text, including the calendar name, location and notes when available.
- Timed events follow the device time zone and board clock format; all-day events retain their calendar dates. Turn off **Customize → Show upcoming events** to hide the agenda and stop reads. If you declined access, enable Calendar in **Android Settings → Apps → HomePulse → Permissions**. HomePulse never writes, saves or sends calendar entries.
- Under **Customize → Photos**, tap **Add photos** to start a slideshow, then **Add** to append more photos (up to 30 total). Tap **×** on a thumbnail to remove just that photo, or **Clear** to return to the illustrated scene. Neither deletes originals. One image stays still.
- With multiple photos, choose **Ordered** (thumbnail order) or **Random** and an interval of 10 seconds, 30 seconds, 1 minute or 5 minutes. Random shows every photo once before reshuffling, without back-to-back repeats. Rotating the board preserves the current photo and its remaining time.
- Swipe from the edge to reveal Android's system bars.

## Brightness, charging and sleep mode

**Customize → Display brightness** defaults to **Follow system**. Choose **HomePulse Adaptive** to adjust the board and screen saver to room light. Drag the two slider handles to set the dark-room minimum (5% by default) and bright-room maximum (40%). HomePulse ignores brief shadows and fades between levels. It uses the ambient light sensor, not a camera, and changes only the current window’s brightness. Leaving the board restores Android brightness.

**Customize → Keep board on** defaults to **Charging only**. On battery the board uses Android’s normal screen timeout and the screen saver stops. Choose **System timeout** to let the board time out even while charging. Opening a dialog or leaving HomePulse also restores the normal timeout.

**Customize → Sleep mode** defaults to **11:00 PM to 6:00 AM** in local time. Tap **Start time** or **End time** to change it. Matching times apply the selected behavior all day. Turning off sleep mode preserves your times.

- **Allow screen timeout** (default): The board stops keeping the screen awake and the screen saver exits, even while charging. This also applies with **Follow system** or if the light sensor is unavailable.
- **Dim only** (with **HomePulse Adaptive**): Hold the dark-room minimum during sleep hours, then resume adapting to the room. Use **Charging only** to keep the board visible overnight while plugged in. **System timeout** still lets the board time out. The screen saver can keep running while charging.

HomePulse never forces the screen off, wakes a sleeping device or bypasses the lock screen. If the display is off, wake it normally.

## Music controls

Turn on **Customize → Show music controls**. If needed, tap **Set up notification access** and allow **HomePulse music and timers** in Android Settings. This is the same broad access used for Clock sync. Turning off music controls stops media monitoring without revoking Clock access.

Start playback in another app. The main board shows the song title, artist and album art supplied by the player, with **Previous**, **Play/Pause** and **Next**. Tap the artwork, title or artist to open that player. Unsupported actions are disabled. Playing sessions take priority over paused ones. The panel stays available while paused and disappears when the session ends. It never appears in the screen saver.

HomePulse uses Android media sessions, not notification text, for playback. It doesn't save listening history or download artwork from the internet. Players that don't publish a media session won't appear.

## Optional Clock sync

Tap the **clock → Sync with Clock**, then allow **HomePulse music and timers** in Android's notification access settings. Leave Clock's timer notifications enabled. Start a timer in HomePulse or directly in a compatible Clock app. The board follows one timer at a time. Tap the main clock to check for **Synced with Clock**. Pause, resume, extend or cancel the timer in Clock; HomePulse rechecks notifications when you return. Canceling a synced timer or dismissing its alert in Clock clears the board countdown. This can take a moment because some Clock apps briefly hide active timers. **Manage access** opens the same settings to revoke access for both Clock sync and music controls.

Android grants broad notification access. While the main board is active, HomePulse checks only the current user's apps that handle Android's timer command. For timers started from the board, it checks the selected Clock app for the **HomePulse #…** label or a closely matching deadline if the label is missing. HomePulse uses the notification key to follow the timer. It doesn't store or share notification text.

Android has no general timer query API. Sync needs an identifiable countdown notification; grouped timers, hidden labels, unrecognized pause text or some Clock apps may not work. Without a match, the board uses its last known timing. Only Clock can confirm whether its timer is running.

## Weather

Allow approximate location for local weather, or **Choose city** to search by city or postal code without location access. HomePulse asks Android for the city or area name using the same approximate location. If Android can’t resolve a name, the board shows **Current location**. A saved city overrides the device location until you select **Use current location**. In **Customize**, switch units or turn off **Show weather** to stop updates without losing settings.

Weather refreshes every 15 minutes. The last reading and open forecast stay visible with a small **Updating…** label while fresh data loads. If a refresh fails or hits a rate limit, the board marks the reading **Last known** until it can update. HomePulse keeps the reading in memory only and reuses it on reopening for up to 30 minutes if the location still matches.

Tap the weather readout to open Android's registered weather app on Android 13 or newer. That app uses its own locations. When no compatible app is available, HomePulse opens **Hourly** with the next 24 hours in the board location's local time. Switch to **Daily** for seven days of highs and lows. Tabs load on demand. The open forecast refreshes every quarter hour, and **Today** follows the forecast location’s date.

Both tabs show the time or day, condition (for example **Overcast - 10% snow**), and temperature in three columns. The percentage is Open-Meteo’s overall precipitation chance (the highest hourly chance on **Daily**), not a separate probability for each type. HomePulse uses the forecast type when available and otherwise estimates rain or snow from the hourly temperature or the midpoint of the daily high and low.

Current, daily and hourly requests use [Open-Meteo](https://open-meteo.com/) with `models=best_match` and `timezone=auto`. Weather data and [GeoNames](https://www.geonames.org/) city data are provided under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). HomePulse formats conditions, rounds readings and converts units for display. The free API is for [non-commercial use](https://open-meteo.com/en/terms) and has rate limits.

## Optional screen saver

Tap **Customize → Set up screen saver**. In Android Settings, enable the screen saver, select **HomePulse** and choose when to start it. While charging outside sleep hours (or with **Dim only**), go to the Home screen or choose **System timeout** in HomePulse, then let the display time out naturally. Pressing the power button locks the device instead.

Taps stay in the screen saver. Tap the **weather** to see the forecast. Close a panel with **Done**, **Cancel**, a tap outside it or **Back**. Use **×** at the top right or **Back** on the board to exit.

- **Events** are off in the saver by default. Enable **Customize → Show upcoming events → Show events in screen saver** and grant Calendar access in the app. While the device is unlocked, anyone nearby can scroll the selected calendars and tap an event to read its location and notes. HomePulse hides the agenda and closes details when it detects a lock.
- Tap the **clock** to start a screen-saver timer. The countdown stays visible on the board and plays the device alarm sound when it finishes, subject to sound settings. Tap the countdown and choose **Clear timer** to cancel. **Leaving the saver, unplugging or entering sleep hours with Allow screen timeout ends this timer.** For an alert that continues afterward, start a Clock timer from the regular app instead.

The screen saver shows the same photos and visible memo without editing controls, so choose content suitable for anyone nearby. It uses the saved city or, when permitted, an Android location fix no more than 30 minutes old. It never prompts or requests a new fix and hides unavailable weather. HomePulse never launches itself on power connection or dismisses the lock screen.

## Scope and limitations

The single Kotlin/Compose module uses a ViewModel, lifecycle-aware Flow collection and Preferences DataStore. Settings, memo and photo references are saved locally. Thumbnails load as they scroll into view. The board caches full-screen slides only when the estimated slideshow fits the image cache; larger slideshows load one photo at a time from the originals.

Photos are not copied: if an original is removed or its provider revokes access, the board falls back to the scene for that slide. Remove the unavailable thumbnail and add the photo again to restore access. Screen saver availability and activation rules depend on the device.

Open-Meteo receives submitted city searches and either the selected city's coordinates or, with permission, approximate device coordinates. HomePulse saves the chosen city locally, not device fixes or forecasts. It requests neither precise nor background location. While visible, the board refreshes conditions every 15 minutes, retries transient failures after one minute and backs off for an hour on rate limits. The rest of the board works offline.