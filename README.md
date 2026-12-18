# Meludia Capacitor App

Android-App auf Basis von Capacitor für das Meludia-Webgame.

## Verhalten

- Startet direkt mit `https://web.meludia.com/de/game/Target/M1T1`
- Ist fest auf Landscape eingestellt, auch wenn das Gerät hochkant gehalten wird
- Nutzt den Vollbildmodus
- Füllt das Meludia-Login automatisch aus und sendet es ab
- Zugangsdaten können in der App gespeichert und geändert werden

## Login-Einstellungen öffnen

Während der App läuft innerhalb von zwei Sekunden fünfmal in die linke untere Bildschirmecke tippen. Dort können Benutzername und Passwort geändert werden.

Standardzugang:

- Benutzername: `meludia-beginner@r.z11.de`
- Passwort: `aaaaaaaa`

## Entwicklung

Voraussetzungen:

- Node.js 24 oder neuer
- JDK 21
- Android Studio beziehungsweise Android SDK mit Platform 37

Abhängigkeiten installieren und Debug-APK bauen:

```sh
npm ci
npm run build
```

Das APK liegt danach unter `android/app/build/outputs/apk/debug/app-debug.apk`.

Nach Änderungen an `capacitor.config.json` oder den Web-Assets:

```sh
npm run cap:sync
```
