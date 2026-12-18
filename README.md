# Meludia Capacitor App

Android-App auf Basis von Capacitor für das Meludia-Webgame.

## Verhalten

- Startet direkt mit `https://web.meludia.com/de/game/Target/M1T1`
- Ist fest auf Landscape eingestellt, auch wenn das Gerät hochkant gehalten wird
- Nutzt den Vollbildmodus
- Füllt das Meludia-Login automatisch aus und sendet es ab
- Zugangsdaten können in der App gespeichert und geändert werden

## Offline-Nutzung

Die App ist für den Offline-Betrieb vorbereitet:

- Alle Sounddateien, die die 25 M1T1-Übungen jemals anfordern können
  (4414 Dateien, ca. 430 MB), sind fest in der App gebündelt unter
  `android/app/src/main/assets/soundfiles/`. Die Menge ist endlich und
  unveränderlich; die Dateien werden vor jedem Netzwerkzugriff direkt
  aus der App ausgeliefert - online wie offline.
- HTML-Seiten, Skripte, Playlists und sonstige Ressourcen landen bei
  normaler Online-Nutzung automatisch in einem Offline-Cache auf dem
  Gerät (network-first, bei Verbindungsfehler oder Offline-Betrieb wird
  der Cache bedient). Ein versteckter WebView lädt dazu nach dem Login
  im Hintergrund alle 25 Übungen vor; Fortschritt und Cache-Größe zeigen
  die Login-Einstellungen an, dort lässt sich der Cache auch leeren.
- Voraussetzung für Offline-Spielbarkeit ist ein einmaliger
  Online-Start mit Login, damit Seiten und Playlists im Cache landen.
  Beim Wechsel der Zugangsdaten werden Cookies, WebStorage und der
  Offline-Cache gelöscht.
- `python3 dev/fetch-soundfiles.py` lädt die Soundfiles erneut vom
  Server (resumable), falls sie sich upstream doch einmal ändern oder
  der Assets-Ordner fehlt.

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
