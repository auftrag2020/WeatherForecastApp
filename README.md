# Weather (5-day forecast)

## 📲 [Download the app (APK)](https://github.com/auftrag2020/WeatherForecastApp/releases/download/latest/WeatherForecast.apk)

On your Android phone, tap the link above. When the download finishes, open the file and tap **Install**
(if Android asks, allow installs from your browser). The link always gets the newest version.

**Also in this repository:** [StundenBlick](stundenblick/), an unofficial WebUntis timetable app with widgets
and notifications ([download APK](https://github.com/auftrag2020/WeatherForecastApp/releases/download/stundenblick/StundenBlick.apk)),
[OrbRec](orbrec/), a screen recorder with a floating ball
([download APK](https://github.com/auftrag2020/WeatherForecastApp/releases/download/orbrec/OrbRec.apk)), and
[TrueCut](truecut/), a video editor that keeps the original quality
([download APK](https://github.com/auftrag2020/WeatherForecastApp/releases/download/truecut/TrueCut.apk)).

A small Android app that shows today's weather and the next four days for where you are.

**Data source:** [Deutscher Wetterdienst (DWD)](https://www.dwd.de), Germany's national weather service,
via [Bright Sky](https://brightsky.dev), a free JSON API for DWD open data (no API key needed).
Forecasts are DWD MOSMIX station forecasts, so the app works best for places in Germany.

## What it shows

For each of the 5 days: a weather symbol and label, high and low temperature, total rain (mm),
highest chance of rain, and highest wind speed. The app uses your phone's location
(asked on first start). If location is off or not allowed, you can pick a German city instead.

## Build and run

Requirements: Android Studio (or JDK 17+ and the Android SDK with platform 36).

1. Open this folder in Android Studio and press Run, or
2. From a terminal: `./gradlew assembleDebug` and install `app/build/outputs/apk/debug/app-debug.apk`.

Unit tests: `./gradlew testDebugUnitTest`

Minimum Android version: 8.0 (API 26).

## Code layout

- `data/BrightSkyClient.kt`: calls `https://api.brightsky.dev/weather` for the next 5 days.
- `data/BrightSkyParser.kt`: turns hourly records into one summary per day.
- `data/LocationProvider.kt`: gets the phone's location (no Google Play Services needed).
- `ui/WeatherViewModel.kt`, `ui/WeatherScreen.kt`: Jetpack Compose screen.
