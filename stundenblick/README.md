# StundenBlick

## 📲 [App herunterladen (APK)](https://github.com/auftrag2020/WeatherForecastApp/releases/download/stundenblick/StundenBlick.apk)

Auf dem Android-Handy den Link antippen, die Datei öffnen und **Installieren** wählen. Der Link führt immer
zur neuesten Version.

Inoffizielle Android-App (ab Android 8) für WebUntis: Stundenplan, zwei Widgets und Benachrichtigungen
bei Entfall, Vertretung, Raumänderung, Prüfungen, Zusatzstunden und anderen Änderungen.

## Bauen

- Android Studio: Ordner `stundenblick` öffnen und starten.
- Kommandozeile: `./gradlew assembleRelease`, die APK liegt dann in `app/build/outputs/apk/release/`.
- Tests: `./gradlew testDebugUnitTest`. Sie schreiben Bilder aller Bildschirme nach `app/build/shots`.

## Aufbau

| Ordner | Inhalt |
| --- | --- |
| `net` | WebUntis: Schulsuche, Anmeldung (Passwort oder QR-Schlüssel), Stundenplan |
| `model` | Stunden, Schuldaten und reine Stundenplan-Logik |
| `data` | Einstellungen, verschlüsselte Anmeldedaten, Zwischenspeicher, Beispieldaten |
| `notify` | Änderungen erkennen, Texte, Benachrichtigungen |
| `work` | Regelmäßiger Abruf und Wecker für Stundenwechsel und Erinnerungen |
| `widget` | Die beiden Widgets und ihre Einstellungen |
| `ui` | Oberfläche (Jetpack Compose) |

## Gut zu wissen

- WebUntis hat keine öffentlich dokumentierte Schnittstelle für Schüler. Die App nutzt die der Website und
  weicht auf die ältere JSON-RPC-Schnittstelle aus, wenn die Schule die neue sperrt.
- Nach einer abgelehnten Anmeldung fragt die App nicht weiter, weil WebUntis Konten sonst sperrt.
- WebUntis schickt keine Push-Nachrichten an fremde Apps. Änderungen kommen mit dem nächsten Abruf an.

## Updates ohne Neuinstallation

Android installiert ein Update nur über eine vorhandene App, wenn beide denselben Signaturschlüssel haben. Dafür
braucht das Repository zwei Actions-Secrets: `STUNDENBLICK_KEYSTORE_BASE64` und `STUNDENBLICK_KEYSTORE_PASSWORD`.
Ohne sie baut GitHub die App auch, sie muss vor einem Update aber deinstalliert werden.
