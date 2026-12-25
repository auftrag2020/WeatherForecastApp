# OrbRec, a screen recorder

## [Download the app (APK)](https://github.com/auftrag2020/WeatherForecastApp/releases/download/orbrec/OrbRec.apk)

Records the screen of an Android phone (Android 10 or newer) in up to 2K (1440p) and 120 fps, with the sound
the phone plays. A floating ball starts the recording and is invisible while it runs.

## Good to know

- **Sound:** OrbRec uses Android's playback capture and never opens the microphone. Android still asks for the
  "record audio" permission, because it covers both. Apps can forbid being recorded (many music and film apps do),
  and phone calls can't be recorded.
- **Stopping while the ball is invisible:** notification, quick settings tile, shaking (off by default), or the app itself.
  The ball can also stay as an invisible spot that stops the recording when tapped twice, or stay faint or visible.
- **2K and 90 or 120 fps** need a video encoder that manages them, and the video never has more frames than the
  screen shows. If the phone's encoder can't do it, OrbRec tries H.265, then a smaller picture, then fewer frames, and shows under the record button what it will use.
- **Max for this phone** records the full screen resolution at the top refresh rate of the screen, with the best picture
  and sound quality.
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
