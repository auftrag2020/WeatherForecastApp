# OrbRec, a screen recorder

## [Download the app (APK)](https://github.com/auftrag2020/WeatherForecastApp/releases/download/orbrec/OrbRec.apk)

Records the screen of an Android phone (Android 10 or newer) in up to 2K (1440p) at 60 fps, with the sound
the phone plays. A floating ball starts the recording and is invisible while it runs.

## Good to know

- **Sound:** OrbRec uses Android's playback capture and never opens the microphone. Android still asks for the
  "record audio" permission, because it covers both. Apps can forbid being recorded (many music and film apps do),
  and phone calls can't be recorded.
- **Stopping while the ball is invisible:** notification, quick settings tile, shaking (off by default), or the app itself.
  The ball can also stay as an invisible spot that stops the recording when tapped twice, or stay faint or visible.
- **2K at 60 fps** needs a video encoder that manages it. If the phone's encoder doesn't, OrbRec tries H.265,
  then a smaller picture, then 30 fps, and shows under the record button what it will use.
- Android asks for permission before every recording. No app can skip that.
- Videos are saved in `Movies/OrbRec`.

## Build

`./gradlew testDebugUnitTest assembleDebug` with JDK 17+ and Android platform 36.

## Code layout

- `rec/Plan.kt`: picture sizes, bitrates, fallbacks, pauses and sound timing, without Android.
- `rec/Engine.kt`, `rec/Encoders.kt`, `rec/Mp4File.kt`: capture, encoding and writing the MP4.
- `RecorderService.kt`: ball, countdown, recording and notifications. `Ball.kt`: the ball itself.
- `StartActivity.kt`: asks for the permissions. `RecordTile.kt`: quick settings tile and start after a reboot.
- `ui/`: Jetpack Compose screens.
