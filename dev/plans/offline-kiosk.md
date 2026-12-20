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
`/var/www/meludia-soundfiles/payload/` (nicht im Repo, mehrere GB):

- `fetch-all.py` laedt alle 1250 Playlist-JSONs, enumeriert daraus die
  komplette Sound-Menge (80.064 eindeutige Pfade inkl. der
  verschachtelten `SG_*/out/<code>/state_N/out.mp3`-Pfade) und laedt sie
  parallel. Die Normalisierung bildet exakt das clientseitige
  correctUrl ab (js replace strippt nur das erste Vorkommen je
  Legacy-Praefix, dadurch behalten SG-Pfade ihre inneren Slashes).
- `fetch-pages.py` laedt eingeloggt (Zugangsdaten als Argumente) die 25 Spiral-Seiten, 625
  Uebungsseiten und 625 Rule-JSONs.
- `fetch-modulepages.py` laedt die Modul-Seiten `/de/game/M1`-`M4`
  (nur eingeloggt erreichbar, unauthenticated gibt es 302 zum Login).

### Doppel-M-URLs der Modulnavigation

Das Modul-Menue des Spiels baut Spiral-URLs als `"Target/M" + id +
"T1"`, wobei `id` das M schon enthaelt (upstream bug, der Server
toleriert ihn). Der CacheProxy beantwortet Requests auf
`/de/game/Target/MM<x>T<y>` mit einer kleinen Redirect-Seite
(`location.replace` auf die kanonische Adresse), weil der Spiral-Boot
seine Id aus der sichtbaren URL parst und echte 3xx-Antworten in
`WebResourceResponse` verboten sind. Dieselbe Redirect-Seite bekommen
`/de/logout` und `/de/login`: die eingefrorenen Seiten tragen einen
20-Minuten-Inaktivitaets-Timer, der dorthin navigiert, plus einen
Logout-Button im Seitenmenue (logOut(), andere Schreibweise). Drei
zusaetzliche Schichten: der OfflineShim raeumt den Timer bei jeder
Seitenladung ab, der CacheProxy ersetzt beim Ausliefern jeder HTML-Seite
beide Logout-Statements durch `void 0` (Strecken der Verzoegerung ist
unmoeglich: setTimeout laeuft jenseits von 2^31-1 ms ueber und feuert
sofort), und HTML wird mit no-store ausgeliefert, weil ein gecachtes
HTML die Interception komplett umgeht.

Kaltstart-Rennen: capacitor feuert den ersten Seitenload, bevor der
CachingWebViewClient installiert ist. Entkommt er, trifft er auf einem
Online-Geraet den echten Server, der auf /de/login umleitet. MainActivity
erzwingt nach der Client-Installation eine frische Spiral-Navigation,
die den entkommenen Load verwirft. Der Back-Button fuehrt zur zugehoerigen bzw.
zuletzt besuchten Spirale (siehe MainActivity).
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

1. Pixel 8 Pro: APK installieren, `bash dev/provision-payload.sh
   --serial 3B201FDJG001X3`, Offline-Rauchtest
2. Bekannte Einschraenkung: xp/level wachsen nicht (der Server rechnete
   die xp-Zuwaechse; Sterne sind die eigentliche Progressionswaehrung
   und funktionieren). Kosmetisch.

## Payload-Stand

Der Download ist abgeschlossen: 80.060 von 80.064 Sounddateien
(zusammen ca. 11 GB inklusive Seiten, Playlists und Assets).

### Upstream-defekte Sounddateien

Fuenf Dateien sind auf dem Meludia-Server selbst defekt und niemals
behebbar (in allen Encoding-Varianten getestet):

Die Ortsangaben nutzen die sichtbaren App-Begriffe: Modul (Entdecker,
Zwischenstufe, Fortgeschritten, Experte) mit seinen 8 Spiralen, die
Nummer der Spirale (1 bis 8), den Namen der Kategorie am Spiralzweig
(z.B. Rhythmus) und die Position der Lektion im Zweig in der
Reihenfolge des Freischaltens (1 bis 5). Die internen Ids stehen in
Klammern.

"Runden" ist die technische Einheit der Playlists: jede Lektion hat
eine Playlist mit genau 100 einzelnen Aufgaben (Runden), und der
Client wuerfelt bei jeder gespielten Aufgabe per Math.random()*100,
welche Runde drankommt. "In N Runden" heisst also: von den 100
moeglichen Aufgaben der Lektion referenzieren N eine defekte Datei,
statistisch also jede soundso-vielte gespielte Aufgabe.

- `Percussions_631d73d901198fd2c364b2815bf328a6326d30f294c264836e311d03cc0203d8.mp3`
  (serverseitig 200 mit leerem Body) - in 4 von 100 Runden von: Entdecker,
  Spirale 1, Kategorie Rhythmus, 5. Lektion (M1T1B1E5)
- `Percussions_829f695421f4f3aa07e7844dc6ec64ac3511127a0ed06dd2a50e9fc7c0a8ee89.mp3`
  (403) - in 2 von 100 Runden von: Entdecker, Spirale 1,
  Kategorie Rhythmus, 5. Lektion (M1T1B1E5)
- `Percussions_cc474f7ea975135711568fa4bf3bf72fb2aec4c5d4ec633c0ba41023fe6e8ee9.mp3`
  (403) - in 3 von 100 Runden von: Entdecker, Spirale 1,
  Kategorie Rhythmus, 5. Lektion (M1T1B1E5)
- `C2_200MTI=Percussions_e8a2f02e6ad8eced0080271de90985077c580a2f34f561e884be622bdc59ea3c.mp3`
  (leer) - Button-Sound in 1 von 100 Runden von: Entdecker,
  Spirale 5, Kategorie Rhythmus, 1. Lektion (M1T5B1E1)
- `C4Clic_f4288441d11a1292cc8b7bb73a795a0610ba69c7496b19925ea4af2650daa6c8.mp3`
  (leer) - Button-Sound in 1 von 100 Runden von: Entdecker,
  Spirale 3, Kategorie Rhythmus, 3. Lektion (M1T3B1E3)

Betroffen sind damit nur drei Uebungen, keine fehlt ganz. Der
`PlaylistRepairer` ersetzt beim Ausliefern von Sequenz-Playlists jede
Runde, die eine defekte Datei referenziert, durch die naechste intakte
Runde (Entfernen ist unmoeglich, weil der Client den Rundenindex hart
als Math.random()*100 wuerfelt). Button-Playlists bleiben unveraendert:
ein stummer Antwortbutton ist beantwortbar. Die Einstellungen zeigen
die laufende Zahl der Ersetzungen.

### On-demand-Nachladen (soundsource.z11.de)

Der gesamte Sound/Playlist-Bestand liegt gespiegelt auf vm06 unter
`https://soundsource.z11.de/audio/` bzw. `/playlists/` (Upload per
rsync aus dem Laptop-Payload). Der `UpstreamFetcher` laedt jede
fehlende Inhaltsdatei genau einmal von dort in den app-internen
Speicher (`files/upstream-cache/`), danach ist sie offline verfuegbar.
Provisionierte Dateien beruehren das Netz nie; der Payload-Baum selbst
bleibt read-only (shell-owned, scoped storage).

### Paket-Download in der App

Erreicht der Nutzer lokal fehlende Inhalte (der UpstreamFetcher holt
eine Datei aus dem Netz), erscheint ein Banner mit Button "<Modul>
komplett laden". Der PackageDownloader zieht dann das ganze Modulpaket:
`dev/build-manifests.py` erzeugt aus den Paketbaeumen Manifeste
(`groesse<TAB>pfad` je Zeile) unter `/var/www/meludia-soundfiles/manifests/`,
gespiegelt nach `soundsource.z11.de/manifests/`. Der Download nutzt
denselben upstream-cache wie das Einzelnachladen - vorhandene Dateien
werden uebersprungen, Unterbrechungen setzen nahtlos fort. 8 parallele
Worker, atomares Schreiben, Speicherplatz-Pruefung vorab. `dev/upload-soundsource.sh`
spiegelt audio/, playlists/ und manifests/ nach vm06 (resumable).

### Pakete (USB)

`dev/build-packages.py` baut aus dem vollstaendigen Baum fuenf
hartverlinkte Pakete in `packages/`:

- `base` (2,9 GB): die komplette App-Infrastruktur (Seiten, Playlists,
  Regeln, Assets, Fremd-Assets) plus die Sounds aller Start-Lektionen
  (E1 jeder Branch aller Targets in allen vier Modulen) - damit laeuft
  die App vollstaendig und die erste Lektion jedes Kurses ist in allen
  Schwierigkeitsstufen spielbar
- `m1` (1,6 GB), `m2` (1,8 GB), `m3` (3,3 GB), `m4` (1,0 GB):
  inkrementelle Soundbaeume je Schwierigkeitsstufe ohne die in base
  schon enthaltenen E1-Sounds; sie werden auf base geschichtet

Provisionierung eines Pakets wie gehabt, zum Beispiel:
`PAYLOAD_SRC=/var/www/meludia-soundfiles/packages/m1 bash dev/provision-payload.sh --serial <serial> --force`
