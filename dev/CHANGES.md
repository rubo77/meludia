## 2026-12-20 - Paket-Download mit Fortschritt direkt in der App

Wenn der Nutzer Inhalte erreicht, die lokal fehlen, laedt der
UpstreamFetcher sie einzeln nach - mit spuerbarem Spinner pro Sound.
Jetzt erscheint in dem Moment ein Banner am unteren Bildschirmrand:
"Inhalte von <Modulname> fehlen lokal" plus Button "<Modul> komplett
laden". Der Button startet den PackageDownloader, der das komplette
Modul-Paket mit Fortschrittsbalken und Datei/MB-Anzeige herunterlaedt.

Umsetzung:

- `dev/build-manifests.py` erzeugt pro Paket (m1-m4) eine Manifestdatei
  (groesse<TAB>pfad pro Zeile), liegt auf soundsource.z11.de/manifests/.
  Verifiziert byte-identisch reproduzierbar.
- PackageDownloader: laedt das Manifest, ueberspringt lokal vorhandene
  Dateien (provisioniert oder bereits im upstream-cache - der Cache ist
  derselbe wie beim Einzelnachladen, teilweise geladene Pakete setzen
  also nahtlos fort), laedt den Rest mit 8 parallelen Workern atomar
  (temp+rename) und prueft vorher den freien Speicher (300 MB Marge).
- Banner: natives Overlay, erscheint bei der ersten echten Netz-Holung
  (Hook im UpstreamFetcher), Modul wird aus der aktuellen Seiten-URL
  bestimmt (M1-M4 im Pfad), aktualisiert sich bei Kontextwechsel, lang
  druecken blendet aus. Abschlussmeldung blendet nach 8s aus.
- vm06-Upload verifiziert komplett: 80060 Audiodateien, bytegleiche
  Groessen (audio 9,7 GB, playlists 215 MB). ABER: vm06 / ist jetzt bei
  100%, 0 Byte frei - akut, in neu-aufbau-vm06.md dokumentiert.

Verifiziert auf dem Emulator (kein Audio provisioniert): Banner
erscheint in Uebung M3T1B1E1 mit "Fortgeschritten komplett laden",
nach Kontextwechsel korrekt "Entdecker komplett laden", Klick startet
den Download - Screenshot zeigt "Entdecker: 547/12771 Dateien,
53/1554 MB" mit Fortschrittsbalken, Dateien landen atomar im Cache.

Nebenbefund (dokumentiert, nicht geaendert): der PlaylistRepairer
bewertet Runden nach lokalem Vorhandensein der Audiodateien. Auf einem
Geraet, das auf Einzelnachladen angewiesen ist, ersetzt er daher auch
Runden, deren Dateien upstream intakt wafern, solange sie noch nicht
geladen sind - spielbar bleibt es trotzdem, und nach dem Paketdownload
ist der Zustand korrekt.

## 2026-12-19 - Loginseite auf dem Pixel: Kaltstart-Rennen statt Timer

Die auf dem Pixel wiederholt sichtbare echte Meludia-Loginseite war nicht
der Inaktivitaets-Timer, sondern ein Kaltstart-Rennen: capacitor feuert
den ersten Seitenload, bevor der CachingWebViewClient installiert ist.
Gewinnt der Load das Rennen, geht er unabgefangen ins echte Netz - das
Pixel ist online - und der echte Meludia-Server leitet
nicht-authentifizierte Nutzer auf /de/login um. Auf dem Emulator trat das
nicht auf, weil das Rennen dort anders ausgeht (im Logcat nachgewiesen:
Emulator zeigt `proxied: ...M1T1 [mainframe]`, Pixel zeigte keinerlei
Dokumenten-Interception). Dass die Back-Taste "half", passt dazu: zu dem
Zeitpunkt war der Client laengst aktiv und die Spirale wurde abgefangen
geladen.

Fixes:

- MainActivity erzwingt nach der Client-Installation immer eine frische
  Navigation zur Spirale, die jeden entkommenen Erst-Load verwirft -
  deterministic statt Rennen.
- Logout-Button in den eingefrorenen Seiten: logOut() benutzt eine zweite
  Schreibweise (`window.location = "/de/logout"` ohne .href), die der
  Serve-Zeit-Patch nicht erfasst hatte. Beide Varianten werden jetzt zu
  void 0. Ein tap auf den Menue-Logout wirft den Nutzer damit nicht mehr
  zur Beginner-Spirale zurueck (was sich wie ein Logout anfuehlte).
- HTML wird nicht mehr mit `Cache-Control: max-age=31536000, immutable`
  ausgeliefert (seit dem ersten Offline-Commit!), sondern mit no-store:
  ein gecachtes HTML umgeht die Interception komplett und behaelt seine
  lebendige Logout-Navigation fuer immer. Der WebView-Cache wird einmalig
  beim ersten Start dieser Version geleert (cacheEpoch1-Migration), damit
  bereits vergiftete Eintraege verschwinden.

Verifiziert auf dem Pixel: drei Kaltstarts hintereinander landen stabil
auf der Spirale (canvas: 2), im Logcat erscheint der Mainframe-Load als
proxied, logOut()-Aufruf navigiert nicht mehr, die verbleibenden
/de/logout-Strings sind Datenwerte eines Config-Objekts und werden
zusaetzlich von der Interceptor-Umleitung abgedeckt.

# Changes

## 2026-12-19 - Payload und Pakete nach /var/www/meludia-soundfiles umgezogen

Der komplette Offline-Inhalt liegt jetzt in `/var/www/meludia-soundfiles/`
statt in /var/tmp (reboot-sicher): `payload/` (11 GB), `packages/`
(base, m1-m4), `soundfiles-dl/` (M1T1-Bestand) und
`playlists-index.json`. Der Umzug per mv innerhalb derselben Partition
hat die hartverlinkten Paketbaeume kostenlos erhalten (verifiziert:
200/200 geteilte Inodes). Alle Script-Defaults und die Doku zeigen auf
die neuen Pfade; PAYLOAD_SRC in dev/.env uebersteuert weiterhin alles.

## 2026-12-19 - PlaylistRepairer, Paketbau und Pixel-8-Provisionierung

Drei Dinge in einem Zug:

- `PlaylistRepairer.java`: fuenf Sounddateien sind upstream selbst defekt
  (zwei leere 200er, zwei 403er, eine null Byte) und betreffen Runden in
  drei Uebungen (M1T1B1E5: 9 von 100 Runden; M1T3B1E3 und M1T5B1E1: je
  ein Button-Sound). Da der Client den Rundenindex hart als
  Math.random()*100 wuerfelt, duerfen Runden nicht entfernt werden -
  stattdessen ersetzt der Repairer beim Ausliefern der Playlist jede
  defekte Runde durch die naechste intakte. Button-Playlists bleiben
  unveraendert: ein stummer Antwortbutton ist beantwortbar, eine
  substituierte Sounddatei wuerde die Antwortsemantik korrumpieren.
  Die Einstellungen zeigen die Zahl der Ersetzungen.
- `dev/build-packages.py` baut fuenf Provisionierungspakete als
  hardlink-Baeume in `packages/` neben dem Payload: base (komplette
  App-Inhalte + Sounds aller Start-Lektionen E1 in allen Modulen,
  2,9 GB), m1 bis m4 als inkrementelle Soundbaeume (1,6 / 1,8 / 3,3 /
  1,0 GB). Paketgroessen ermittelt: M1-M3 je 200 Uebungen, M4 nur 25
  (nur M4T1 existiert upstream).
- Pixel 8 Pro: neue APK installiert; weil nur 6,2 GB frei sind und das
  volle Payload 11 GB gross ist, werden nur base + m1 (zusammen 4,5 GB)
  provisioniert. Damit laufen alle Beginner-Lektionen komplett und die
  Start-Lektionen aller anderen Stufen.

## 2026-12-19 - Voll-Offline-Kiosk: keine Anmeldung, kein Netz, lokaler Fortschritt
: keine Anmeldung, kein Netz, lokaler Fortschritt

Die App ist jetzt ein komplett autarker Offline-Kiosk. Details und
Architektur stehen in `dev/plans/offline-kiosk.md`, die
Payload-Erzeugung in `/var/tmp/devin/projects/meludia/fetch-all.py`
(gross, nicht im Repo).

- kein Login mehr: die App startet direkt in der Spirale, die
  Zugangsdaten sind entfernt, das Netz wird nie benutzt - jeder Request
  wird lokal aus dem Payload im app-externen Speicher beantwortet
  (`CacheProxy`, `Payload`)
- alle 625 aktiven Uebungen (M1-M3 komplett plus M4T1) sind enthalten;
  der Payload umfasst 80.064 Soundfiles, 1250 Playlists, 1275 Seiten/
  Regeln und die komplette JS/CSS/Font/Bild-Hierarchie
- lokaler Fortschritt statt Konto: `LocalProgress` speichert Sterne und
  Freischaltungen in `progress.json` auf dem Geraet, der User-Status-
  Endpunkt wird daraus im Serverformat synthetisiert - die upstream
  datengetriebene Sperrlogik funktioniert unveraendert (erste Uebung
  je Branch offen, naechste nach Sternen)
- Ergebnis-POSTs werden per JS-Shim (`OfflineShim`) auf eine
  Java-Bridge (`MeludiaBridge`) umgeleitet, weil POST-Bodies in
  shouldInterceptRequest nicht zugaenglich sind
- Reset in den nativen Einstellungen (5 Taps linke untere Ecke):
  loescht den Fortschritt, danach ist wieder nur die erste Uebung je
  Branch offen; Anzeige der Provisionierungszahlen
- Zurueck-Taste laedt immer die Spirale statt die App zu schliessen
- `dev/provision-payload.sh` uebertraegt den Payload per USB
  (adb push --sync, resumable) inklusive chmod-Fix fuer shell-pushte
  Dateien
- APK schrumpft von 440 MB auf ca. 5 MB, weil die Soundfiles nicht
  mehr gebuendelt sind

Verifiziert auf dem Emulator mit komplett abgeschaltetem Netz: Spirale
im frischen Zustand, Rhythmus-Uebung mit Audiowiedergabe, Dichte-Uebung
mit verschachtelten SG-Pfaden, Bridge-Progression sichtbar in der
Spirale, Reset und Rueckkehr-Reload.


## 2026-12-18 - Emulator verification of the Capacitor app (PR #1 follow-up)

Verified the debug APK on emulator `Pixel_6_Pro` (API 36) after building locally
with `npm ci` + `npm run build` (Node 24, JDK 21). All acceptance tests passed:

- Landscape is forced even when the device is held portrait (manifest
  `screenOrientation="landscape"` rotates the display)
- `https://web.meludia.com/de/game/Target/M1T1` loads and the auto-login leads
  directly into the M1T1 exercise tree (verified logged-in state and `cjsData`
  via the WebView DevTools protocol on `webview_devtools_remote_<pid>`)
- Five quick taps in the bottom-left corner open the native login settings
- After changing the saved password the old session is gone: WebStorage/cookies
  are wiped in `MainActivity.onResume` and the app lands on the login page;
  restoring the correct password logs in again automatically

Local build note: the pinned wrapper distribution gradle-9.8.2-all could not be
downloaded on a slow connection (`networkTimeout=10000`, `retries=0` in
`gradle-wrapper.properties`). The build succeeds unchanged with the locally
cached gradle 9.9.3 binary run directly instead of `./gradlew`; no repo change
needed. Reference behavior of the login redirect (`_target_path`) was
additionally verified server-side with curl: `POST /de/login_check` answers
302 straight to the game URL.

The same checks were then run on a connected physical Pixel 6 Pro: landscape
enforcement confirmed (framebuffer 2340x1080), auto-login completed on the
device and the user could enter exercise `M1T1B5E5` from the M1T1 tree.

## 2026-12-18 - Offline-Spielbarkeit: gebundelte Soundfiles + Offline-Cache

Zwei komplementaere Mechanismen machen die M1T1-Uebungen offline spielbar
(getestet auf dem Emulator mit komplett abgeschaltetem Netz):

1. **Soundfiles fest in der APK** (`android/app/src/main/assets/soundfiles/`,
   4414 Dateien, ca. 426 MB). Die Playlists enumerieren den kompletten
   endlichen Sound-Bedarf: 50 Playlists (pro Uebung `<id>_<instrument>_A`
   und `<id>_<instrument>_boutons_A`, B1=Percussions, B2-B5=Piano) mit je
   bis zu 100 Runden. Da das Spiel pro Runde zufaellige Varianten zieht,
   kann Laufzeit-Caching nie vollstaendig sein - nur die Enumeration.
   `Soundfiles.java` bildet `/audio/<path>` auf `soundfiles/<path>` ab und
   wird im CacheProxy vor allem anderen bedient. Download-Skript:
   `dev/fetch-soundfiles.py` (resumable, parallel, oeffentliche URLs).
2. **Offline-Cache fuer HTML/JS/Playlists** (MeludiaCache + CacheProxy +
   CachingWebViewClient + Prefetcher): network-first fuer Dokumente und
   JSON, cache-first fuer statische Assets, Offline-Schnellpfad ueber
   ConnectivityManager. Ein versteckter WebView laedt nach dem Login alle
   25 Uebungen plus die Target-Startseite vor (resumable via
   SharedPreferences).

Verifikation offline (Netz komplett aus): Target-Spirale rendert, Uebung
M1T1B1E1 (Rhythmus) und M1T1B5E1 (Dichte) laden spielbereit, nach Tippen
auf SPIELEN laeuft die Audiowiedergabe (`dumpsys audio`: state:started
fuer die App-PID). Zudem harter Beleg der Bundle-Auslieferung: zwei
Soundfiles, die nachweislich in keinem Cache lagen, lieferten im WebView
offline `status 200` mit exakten Byte-Groessen (97209 bzw. 122252),
eine nicht-existente Datei schlug korrekt fehl.

Wichtige Fallen bei der Umsetzung:

- Capacitors `WebViewLocalServer` faengt wegen `server.url` in
  `capacitor.config.json` alle web.meludia.com-Requests selbst ab; der
  CacheProxy muss in `CachingWebViewClient` VOR `super` greifen, sonst
  sieht der Haupt-WebView den Cache nie (befuellte sich sonst nur ueber
  den versteckten Prefetch-WebView).
- `WebResourceResponse` kann keine 3xx-Statuscodes abbilden: Redirects
  werden nicht gespiegelt, sondern mit `null` dem WebView zur nativen
  Behandlung ueberlassen.
- `ACCESS_NETWORK_STATE` ist Pflicht fuer die Offline-Erkennung, ohne
  die Permission stirbt die App mit SecurityException.
- Sound-Requests des WebViews sind einfache GETs ohne Range-Header.
- Der Server liefert eines der referenzierten Soundfiles leer aus
  (HTTP 200, 0 Bytes) und zwei weitere mit 403 - siehe eigenen Eintrag.

## 2026-12-18 - Kaputte Soundfiles auf dem Meludia-Server (HTTP 403)

Zwei der enumerierten Soundfiles liefert der Server dauerhaft mit
`403 Forbidden` aus (verifiziert mit curl, betrifft also auch jeden echten
Browser, nicht nur die App). Sie fehlen zwangslaeufig in
`android/app/src/main/assets/soundfiles/`; `dev/fetch-soundfiles.py`
meldet sie am Ende als nicht ladbar. Beide treten nur in der Uebung
**Entdecker, Spirale 1, Kategorie Rhythmus, 5. Lektion** (intern M1T1B1E5) auf,
und zwar in der Playlist `M1T1B1E5_Percussions_A`:

| Datei | Runden | erwartete Antwort | mdt |
|---|---|---|---|
| `/Percussions_829f695421f4f3aa07e7844dc6ec64ac3511127a0ed06dd2a50e9fc7c0a8ee89.mp3` | 39, 67 | 2 Schlaege | 625 ms |
| `/Percussions_cc474f7ea975135711568fa4bf3bf72fb2aec4c5d4ec633c0ba41023fe6e8ee9.mp3` | 17, 57, 68 | 3 Schlaege | 1000 ms |

Kommt eine dieser Runden im Spiel, kann der Frage-Sound nicht abgespielt
werden - ein upstream content bug bei Meludia, den nur der Anbieter
beheben kann. Ein zusaetzlich leer ausgeliefertes File (HTTP 200, 0
Bytes) ist `/Percussions_631d73d901198fd2c364b2815bf328a6326d30f294c264836e311d03cc0203d8.mp3`;
es wird spiegelbildlich zum Server ebenfalls als 0-Byte-Datei mitgeliefert.

## 2026-12-19 - Doppel-M-Navigationsbug (Target/MM1T1) und Modulseiten

Das Modul-Menue des Spiels baut die Spiral-URLs als `"Target/M" + id +
"T1"`, wobei `id` das M bereits enthaelt - es entstehen Pfade wie
`/de/game/Target/MM2T1`. Upstream toleriert der Server das; der Offline-
Kiosk musste drei getrennte Probleme loesen:

1. Die Modulseiten `/de/game/M2`-`M4` fehlten im Payload, weil sie nur
   eingeloggt ausgeliefert werden (unauthenticated: 302 zum Login).
   Nachgeholt mit `dev/fetch-modulepages.py`-Mechanik, liegen jetzt im
   Payload und im base-Paket.
2. `Payload.open(Uri)` las den Pfad immer original aus der URI - eine
   Normalisierung im CacheProxy griff nicht. Jetzt zentral
   `Payload.openPath(context, path)`, der normalisierte Pfad geht in
   den Lookup ein.
3. Der Spiral-Boot parst seine Target-Id aus der sichtbaren URL: stilles
   Ausliefern der kanonischen Datei unter der Doppel-M-Adresse renderte
   leer. Echte 3xx-Redirects sind in `WebResourceResponse` verboten
   (`IllegalArgumentException: statusCode can't be in the [300, 399]
   range` - wirft die Exception auf dem UI-Thread und toetet die App).
   Loesung: der CacheProxy antwortet auf `Target/MM<x>T<y>` mit einer
   kleinen HTML-Seite, die per `location.replace` auf die kanonische
   Adresse weiterleitet. Verifiziert auf dem Emulator: alle vier Module
   landen auf der kanonischen Spirale und rendern.

## 2026-12-19 - Inactivity-Logout der eingefrorenen Seiten und Back-Button

Jede eingefrorene Meludia-Seite traegt einen Inline-Inaktivitaets-Timer:
nach 20 Minuten ohne `mousemove`/`keydown` navigiert sie zu `/de/logout`.
Touch-Eingaben im WebView feuern diese Events nie, der Timer lief also
immun gegen jede Benutzung immer ab. Zwei unabhaengige Massnahmen:

1. Der OfflineShim raeumt den Timer bei jeder Seitenladung ab
   (`clearTimeout(window.afkTimer)`) und ersetzt `resetAfkTimer` durch
   eine Leerfunktion.
2. Zusaetzlich beantwortet der CacheProxy `/de/logout` und `/de/login`
   mit der Redirect-Seite zurueck ins Spiel, falls der Timer oder ein
   anderer Mechanismus doch einmal dorthin navigiert.

Nachtrag zur Timer-Neutralisierung (spaeter am selben Tag): das
Strecken der Verzoegerung ist keine Option, weil `setTimeout` jenseits
von 2^31-1 ms (~24,8 Tage) ueberlaeuft und der Timer dann SOFORT feuert
- ein erster Patch mit `Number.MAX_SAFE_INTEGER` loeste den Logout
dadurch bei jedem Seitenladen aus. Endgueltige Loesung: der CacheProxy
patcht jede ausgelieferte HTML-Seite bei der Auslieferung und ersetzt
`window.location.href = "/de/logout"` durch `void 0` - der Timer darf
feuern so oft er will, er tut nichts mehr. Verifiziert: im ausgelieferten
HTML steht kein Logout-Statement mehr, die Spirale rendert. Die Payload-
Dateien auf der Platte bleiben unveraendert.

Der Back-Button fuehrt nicht mehr starr zur Beginner-Spirale: aus einer
Uebung heraus geht es zur zugehoerigen Spirale (die Target-Id steckt in
der Uebungs-URL), von sonstigen Seiten zur zuletzt besuchten Spirale
(persistiert in den App-Preferences), auf einer Spirale selbst ist der
Button ein No-op. Dieselbe gemerkte Spirale gilt fuer den Reload nach
Fortschritts-Reset.

## 2026-12-19 - Selbstvervollstaendigender Cache ueber soundsource.z11.de

Der komplette Sound- und Playlist-Bestand ist auf vm06 gespiegelt:
`https://soundsource.z11.de/audio/...` bzw. `/playlists/...` (statischer
nginx-vhost, TLS terminiert am Proxy). Der neue `UpstreamFetcher` der
App laedt jede angefragte Inhaltsdatei, die nicht im provisionierten
Baum liegt, genau einmal von dort, schreibt sie in den app-privaten
internen Speicher (`files/upstream-cache/`) und liefert sie aus; ab dann
ist sie offline verfuegbar wie alles andere. Bereits provisionierte
Dateien beruehren das Netz nie. Der interne Speicher ist noetig, weil
der per adb gepushte Payload-Baum dem shell-Nutzer gehoert und die App
dort nicht schreiben darf (scoped storage). Gefetcht wird nur unter
`/audio/` und `/playlists/` - Seiten und Assets sind komplett im
base-Paket und upstream ohnehin loginpflichtig. Bei ausgeschaltetem
Netz schlaegt der Fetch schnell fehl und es gilt der bisherige
not-provisioned-Zustand. Verifiziert auf dem Emulator: Erstabruf zieht
die Datei in den internen Cache, Zweitabruf ohne jede Netzanfrage.

Zwei Fallen dabei: `File.createTempFile` verlangt ein Praefix mit
mindestens 3 Zeichen ("Prefix string too short"), und die Pfade muessen
per `java.net.URI`-Konstruktor kodiert werden, weil Dateinamen
Sonderzeichen wie `=` enthalten.
