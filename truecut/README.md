# TrueCut, a video editor that keeps the original quality

## [Download the app (APK)](https://github.com/auftrag2020/WeatherForecastApp/releases/download/truecut/TrueCut.apk)

Edits videos on an Android phone (Android 10 or newer) without lowering their resolution, frame rate or quality.

## What it can do

- **Clips:** cut, trim, join, reorder, copy, crop, turn, mirror, slow down and speed up videos. Pictures can be clips too, shown for any length.
- **Black clips:** plain black for any length, without a file, also as the start of a new video.
- **Freeze frame:** holds the picture at the playhead for as long as you like.
- **Overlays:** pictures and videos on top of the video, which can be moved, resized, turned, cropped, cut into a circle or rounded, made transparent and animated.
- **Text and stickers:** 38 fonts, any colour, outline, background, animations such as a typewriter, and emoji as stickers.
- **Looks:** filters, brightness, contrast, saturation, warmth, dark corners, slow zooms and pans, and nine transitions.
- **Shape:** common aspect ratios, with black, coloured or blurred bars, or filled.
- **Preview:** exactly what will be exported, also over the whole screen.
- **Sound:** any number of songs, sounds from other videos and voice recordings, each with its own time, volume and fading.

## How the quality is kept

- **Exact copy:** cutting, joining, reordering, turning by 90 degrees and slowing down don't touch the picture data. It is
  copied bit for bit into the new file, so nothing is lost. This works for clips that were recorded with the same settings.
- **Re-encoding only when it can't be avoided:** pictures, freeze frames, overlays, text, colours, transitions, cropping, mirroring, faster speed,
  another aspect ratio, or joining clips of different formats. Then the video keeps its resolution, frame rate, HDR and codec, and gets 1.5 times the original bitrate
  (adjustable). A badge in the editor always shows which of the two applies, and the export screen says why.
- **Sound is decided separately:** music or a new volume only re-encode the sound, and the picture is still copied.
- **Sound that plays everywhere:** only AAC is copied. Opus and AMR become AAC, because many galleries play them without sound. After each export the app listens to the new video with the phone's own decoder and says so when nothing can be heard.
- **Aspect ratio:** the clips can be shown whole, with black bars, or fill the new shape and lose their edges. Neither scales the
  largest clip, except where bars around it would make a picture larger than phones can encode.
- After each export the finished file is read again and compared with the original.

## Good to know

- **Copy points:** compressed videos can only be cut without re-encoding where a complete picture is stored, usually about
  once per second. The editor marks these points and moves a cut to them when one is
  within 0.3 seconds. Otherwise it cuts exactly where you want, which re-encodes, and offers the closest copy point instead.
- Videos with B-frames (rare for phone recordings) can lose the last two or three pictures of a clip in an exact copy.
- If the phone's encoder can't manage the original size, the app tries the other codec before anything smaller, and says so.
- HDR clips become normal ones next to normal clips and pictures, and with video overlays, coloured bars or transitions that show the previous clip.
- Transitions hold the last picture of the previous clip while they run. No clip gets shorter by them.
- Files without an index (live recordings, streams) are first put into a proper MP4 inside the app, without encoding.
- The app has no internet access, and only asks for the microphone when you record a voice. Original videos are never changed. Pictures are copied into the app, so a project still works when the original is deleted. Exports are saved in `Movies/TrueCut`.

## Build

`./gradlew testDebugUnitTest assembleDebug` with JDK 17+ and Android platform 36.
`./gradlew connectedDebugAndroidTest` tests the encoding on a connected phone.

## Code layout

- `edit/Project.kt`: clips, texts and music, and how they are changed and saved. `edit/Plan.kt`: decides what is copied and what is encoded.
- `media/Probe.kt`: reads formats and copy points. `media/Copier.kt`: writes an MP4 from data that is already compressed.
- `media/Renderer.kt`: encodes with [Media3 Transformer](https://developer.android.com/media/media3/transformer). `media/Exporter.kt` puts it all together.
- `edit/Layers.kt`: overlays, animations, transitions and filters. `media/Painter.kt` draws them, the same way for preview and export.
- `media/VideoLayer.kt`: video overlays and blurred bars in the export. `media/Pictures.kt`: the app's copies of pictures.
- `media/Hearing.kt`: checks whether something can be heard. `ui/BigPreview.kt`: the full-screen preview.
- `Player.kt`: preview. `ExportService.kt`: exports in the background. `EditorModel.kt`: the open project, undo and saving.
- `assets/fonts/`: the fonts for texts, all under the SIL Open Font License or the Apache License, with their licences.
- `ui/`: Jetpack Compose screens.

## New versions

Android only installs an update that is signed with the same key as the installed app. The key is not in this public repository.
So for each new version, build it with the key and put it into `release/` as `TrueCut-<version>.apk`, instead of the previous one.
The workflow checks the signature and the version and publishes that file. With the repository secrets `STUNDENBLICK_KEYSTORE_BASE64`
and `STUNDENBLICK_KEYSTORE_PASSWORD` it signs its own build instead, and `release/` isn't needed.
