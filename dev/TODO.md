# TODO

## Emulator-Verifikation des PlaylistRepairer nachholen

Der PlaylistRepairer (Ersetzung von Runden mit upstream-defekten Sounds
durch intakte Runden) ist gebaut und in der APK, aber noch nicht auf dem
Emulator verifiziert: der Emulator hat nur 5,8 GB /data und ist mit dem
Teil-Payload (3,5 GB) zu 96% voll, so dass die neue APK nicht
installiert werden konnte ("not enough space"). Das volle Payload
(11 GB) passt dort ohnehin nie drauf.

Beim naechsten Test:

- Speicher freimachen oder Emulator mit groesserer Disk neu anlegen
- APK installieren, Uebung M1T1B1E5 laden
- in-page fetch auf /playlists/M1T1B1E5_Percussions_A.json (ohne
  cache-buster, aber Achtung: die un-reparierte Playlist kann als
  immutable im Webview-Cache stecken - im Zweifel App-Daten des
  Webview-Caches leeren oder frisches Geraet nutzen)
- erwarten: laenge 100, null Referenzen auf die fuenf defekten Hashes,
  logcat zeigt "[PAYLOAD] round ... replaced by round ..."
- Einstellungen: die Zeile "Betroffene Runden werden durch intakte
  ersetzt" zaehlt die Substitutionen

Betroffene Uebungen (upstream defekt, 5 Dateien): M1T1B1E5 (9 von 100
Runden), M1T3B1E3 und M1T5B1E1 (je 1 Button-Sound, bleibt stumm aber
beantwortbar - wird bewusst nicht ersetzt).
