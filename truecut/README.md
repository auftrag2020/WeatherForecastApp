# TrueCut, a video editor that keeps the original quality

## [Download the app (APK)](https://github.com/auftrag2020/WeatherForecastApp/releases/download/truecut/TrueCut.apk)

Edits videos on an Android phone (Android 10 or newer) without lowering their resolution, frame rate or quality.

## How the quality is kept

- **Exact copy:** cutting, joining, reordering, turning by 90 degrees and slowing down don't touch the picture data. It is
  copied bit for bit into the new file, so nothing is lost. This works for clips that were recorded with the same settings.
- **Re-encoding only when it can't be avoided:** text, colours, cropping, mirroring, faster speed, or joining clips of
  different formats. Then the video keeps its resolution, frame rate, HDR and codec, and gets 1.5 times the original bitrate
  (adjustable). A badge in the editor always shows which of the two applies, and the export screen says why.
- **Sound is decided separately:** music or a new volume only re-encode the sound, and the picture is still copied.
- After each export the finished file is read again and compared with the original.

## Good to know

- **Copy points:** compressed videos can only be cut without re-encoding where a complete picture is stored, usually about
  once per second. The editor marks these points and moves cuts to them. "Cut exactly" cuts anywhere, but re-encodes.
- Videos with B-frames (rare for phone recordings) can lose the last two or three pictures of a clip in an exact copy.
- If the phone's encoder can't manage the original size, the app tries the other codec before anything smaller, and says so.
- The app has no internet access. Original videos are never changed. Exports are saved in `Movies/TrueCut`.

## Build

`./gradlew testDebugUnitTest assembleDebug` with JDK 17+ and Android platform 36.
`./gradlew connectedDebugAndroidTest` tests the encoding on a connected phone.

## Code layout

- `edit/Project.kt`: clips, texts and music, and how they are changed and saved. `edit/Plan.kt`: decides what is copied and what is encoded.
- `media/Probe.kt`: reads formats and copy points. `media/Copier.kt`: writes an MP4 from data that is already compressed.
- `media/Renderer.kt`: encodes with [Media3 Transformer](https://developer.android.com/media/media3/transformer). `media/Exporter.kt` puts it all together.
- `Player.kt`: preview. `ExportService.kt`: exports in the background. `EditorModel.kt`: the open project, undo and saving.
- `ui/`: Jetpack Compose screens.
