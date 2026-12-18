# Plan: Voll-Offline-Kiosk ohne Konto und ohne Netz

## Ziel

Die App laeuft vollstaendig offline: kein Login, kein Netzwerkverkehr,
kein Server. Alle 625 aktiven Uebungen (4 Module x 8 Targets x 5
Branches x 5 Uebungen, soweit upstream vorhanden: M1-M3 komplett plus
M4T1) sind spielbar, sobald der Payload einmalig per USB auf dem Geraet
liegt. Der Fortschritt (Sterne, Freischaltungen) wird ausschliesslich
lokal im Geraet gespeichert und kann in den Einstellungen zurueckgesetzt
werden, so dass wieder nur die erste Uebung jedes Branchs offen ist.

## Architektur (umgesetzt)

### Offline-Server im WebView

`CacheProxy.java` beantwortet jeden Request der App selbst; das Netz
wird nie benutzt:

- statische Inhalte kommen aus dem Payload-Baum im app-externen Speicher
  (`Payload.java`): `payload/www/<urlpfad>` spiegelt die Serverpfade
  exakt (`/de/game/Target/M1T1`, `/de/game/Exercise/<id>`, `/de/game/e<id>/rule`,
  `/playlists/*.json`, `/audio/**`, `/assets/**`, `/js/*.js`, `/css/*.css`)
- fremde Hosts (S3-Bilder, cdnjs, Google-Fonts) kommen aus
  `payload/ext/<host>/<pfad>`; nicht provisionierte Fremd-Requests
  (Tracking, Analytics) bekommen sofort eine leere 200-Antwort
- dynamische Endpunkte werden synthetisiert: `GET /<locale>/game/module/`
  liefert den User-Status aus dem lokalen Fortschrittsspeicher,
  `get-user-info` ein fixes `{"status":true,"is_trial":false}`
- localhost/Capacitor-interne Requests werden durchgereicht
- POSTs koennen in `shouldInterceptRequest` ihren Body nicht zeigen:
  ein injizierter JS-Shim (`OfflineShim.java`) ersetzt zur Laufzeit die
  sync-Methoden des globalen `dataHandler` (insertResult,
  updateExerciseResult, updateTutoStatus, pushLastGame, setSocial,
  setSurvey) und leitet sie an die Java-Bridge `MeludiaNative`
  (`MeludiaBridge.java`). Nicht abgefangene POSTs bekommen als
 Failsafe ein leeres `{}`.

### Lokaler Fortschritt

`LocalProgress.java` speichert `progress.json` im internen
App-Verzeichnis: je Uebung Sterne+Status, dazu xp/level/tutoStatus und
ein Revisionszaehler. Der Status-Endpunkt wird daraus im exakten
Server-Format synthetisiert (`exerciseStatus`-Liste mit
stars/status als Strings, isPremium, levelTest, social, xpNextlevel).
Die Sperrlogik der Spirale ist upstream rein datengetrieben aus diesem
JSON (erste Uebung offen, naechste sobald die vorherige Sterne hat),
so dass Progression und Freischaltung ohne einen einzigen Patch am
Spiel-JS exakt wie upstream funktionieren. Die Ziel-Locking-Logik der
Targets ist upstream bereits auskommentiert, jedes Target ist offen.

`MainActivity` registriert die Bridge, injiziert den Shim nach jedem
Seitenladen und laedt nach einem Reset (Revisionswechsel) die Spirale
neu. Zurueck-Taste geht immer auf die Spirale statt die App zu
schliessen. Fuenf schnelle Taps in die linke untere Ecke oeffnen die
nativen Einstellungen: Provisionierungszahlen, Fortschrittszaehler,
Zwei-Tap-Reset.

### Payload-Erzeugung (laptop)

Die Scripts liegen in `dev/`, ihre Arbeitsdaten in
`/var/tmp/devin/projects/meludia/payload/` (nicht im Repo, mehrere GB):

- `fetch-all.py` laedt alle 1250 Playlist-JSONs, enumeriert daraus die
  komplette Sound-Menge (80.064 eindeutige Pfade inkl. der
  verschachtelten `SG_*/out/<code>/state_N/out.mp3`-Pfade) und laedt sie
  parallel. Die Normalisierung bildet exakt das clientseitige
  correctUrl ab (js replace strippt nur das erste Vorkommen je
  Legacy-Praefix, dadurch behalten SG-Pfade ihre inneren Slashes).
- `fetch-pages.py` laedt eingeloggt (Zugangsdaten als Argumente) die 25 Spiral-Seiten, 625
  Uebungsseiten und 625 Rule-JSONs.
- `fetch-modulepages.py` laedt die Modul-Seiten `/de/game/M1`-`M4`.
- `fetch-assets.py` laedt alle aus HTML/CSS/JS referenzierten Assets
  (rekursiver Abschluss, Fremd-Hosts nach `ext/`).
- `fetch-gamejs.py` laedt die Laufzeit-JS-Hierarchie unter
  `assets/js/app/` (Boot-Manifest, Loader-Manifeste, die 30
  Layout-Klassen unter `exercise/view/layouts/<Klasse>/` und ihre
  Komponenten unter `assets/game/layouts/<Klasse>/`).

### Provisionierung

`dev/provision-payload.sh` pusht den Payload per `adb push --sync` nach
`/sdcard/Android/data/<pkg>/files/payload/` (resumable), oeffnet
danach per `chmod -R a+rX` den Lesezugriff fuer die App (shell-push
erzeugt Dateien ohne Welt-Leserecht, sonst Permission denied trotz
app-eigenem Verzeichnis) und verifiziert die Dateianzahl geraeteseitig.

## Verifiziert auf dem Emulator (Netz komplett aus)

- Spirale rendert im frischen Zustand: pro Branch nur die erste Uebung
  als farbiger Ring offen, Rest gesperrt
- Uebung M1T1B1E1 (Rhythmus) laedt spielbereit, nach SPIELEN laeuft
  die Audiowiedergabe (dumpsys audio: state:started)
- Dichte-Uebung M1T1B5E1 rendert das Layout komplett
- Bridge-Test: injiziertes Ergebnis landet in progress.json, nach
  Rueckkehr zeigt die Spirale den Stern und die naechste Uebung offen
- Reset in den Einstellungen leert den Fortschritt, Rueckkehr laedt
  die Spirale im Anfangszustand
- null "not provisioned" im Log fuer die getesteten Pfade

## Offene Schritte

1. Sound-Download abschliessen (53.924 Dateien nach Neustart, mehrere
   Stunden Laufzeit) und Payload final verifizieren: Anzahl, keine
   Fehler ausser den zwei bekannten upstream-403ern
2. Emulator mit dem korrigierten Baum nachprovisionieren und den
   Audio-Test der Dichte-Uebung (verschachtelte SG-Pfade) nachholen
3. Pixel 8 Pro: APK installieren, `bash dev/provision-payload.sh
   --serial 3B201FDJG001X3`, Offline-Rauchtest
4. Bekannte Einschraenkung: xp/level wachsen nicht (der Server rechnete
   die xp-Zuwaechse; Sterne sind die eigentliche Progressionswaehrung
   und funktionieren). Kosmetisch.
