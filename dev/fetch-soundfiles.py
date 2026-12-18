#!/usr/bin/env python3
# Downloads every sound file the M1T1 exercises can ever request into
# android/app/src/main/assets/soundfiles/, mirroring the server paths.
# The set is finite and immutable (the game picks sounds per round, so
# runtime caching can never be complete). Resumable: existing files are
# skipped. Usage: python3 dev/fetch-soundfiles.py [--workers N] [--dry-run]
# Requires no login: playlists and audio files are public.

import argparse
import json
import os
import queue
import re
import sys
import threading
import time
import urllib.request

BASE = "https://web.meludia.com"
INDEX_URL = BASE + "/playlists/index.json"
AUDIO_BASE = BASE + "/audio"
USER_AGENT = "meludia-soundfiles/1.0"


def repo_root():
    here = os.path.dirname(os.path.abspath(__file__))
    return os.path.dirname(here)


def fetch_json(url, timeout=60):
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def extract_mp3paths(obj, acc):
    if isinstance(obj, dict):
        path = obj.get("mp3path")
        if path:
            acc.add(path)
        for value in obj.values():
            extract_mp3paths(value, acc)
    elif isinstance(obj, list):
        for value in obj:
            extract_mp3paths(value, acc)


def enumerate_sound_paths():
    """Returns the sorted list of all mp3 server paths used by M1T1."""
    print("Lade Playlist-Index...")
    index = fetch_json(INDEX_URL)
    exercises = sorted(k for k in index if re.match(r"M1T1B\d+E\d+$", k))
    print(f"{len(exercises)} M1T1-Uebungen gefunden")

    paths = set()
    for exercise in exercises:
        instruments = list(index[exercise].keys())
        for instrument in instruments:
            for variant in ("A", "boutons_A"):
                name = f"{exercise}_{instrument}_{variant}.json"
                try:
                    data = fetch_json(f"{BASE}/playlists/{name}")
                except Exception as exc:
                    print(f"  Warnung: Playlist {name} nicht ladbar: {exc}")
                    continue
                before = len(paths)
                extract_mp3paths(data, paths)
                print(f"  {name}: +{len(paths) - before} Sounds")
    return sorted(paths)


def main():
    parser = argparse.ArgumentParser(
        description="Laedt alle M1T1-Soundfiles nach android/app/src/main/assets/soundfiles/ (resumable)."
    )
    parser.add_argument("--workers", type=int, default=6, help="parallele Downloads (Standard: 6)")
    parser.add_argument("--dry-run", action="store_true", help="nur zaehlen, nichts laden")
    args = parser.parse_args()

    target_root = os.path.join(repo_root(), "android/app/src/main/assets/soundfiles")
    paths = enumerate_sound_paths()
    print(f"{len(paths)} eindeutige Sound-Pfade enumeriert")

    if args.dry_run:
        missing = [p for p in paths if not os.path.exists(os.path.join(target_root, p.strip("/")))]
        print(f"dry-run: {len(paths) - len(missing)} vorhanden, {len(missing)} wuerden geladen")
        return 0

    tasks = queue.Queue()
    for path in paths:
        tasks.put(path)
    total = len(paths)
    done = [0]
    skipped = [0]
    failed = []
    lock = threading.Lock()

    def worker():
        while True:
            try:
                path = tasks.get_nowait()
            except queue.Empty:
                return
            target = os.path.join(target_root, path.strip("/"))
            try:
                if os.path.exists(target) and os.path.getsize(target) > 0:
                    with lock:
                        skipped[0] += 1
                        done[0] += 1
                    tasks.task_done()
                    continue
                os.makedirs(os.path.dirname(target), exist_ok=True)
                tmp = target + ".part"
                url = AUDIO_BASE + (path if path.startswith("/") else "/" + path)
                req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
                with urllib.request.urlopen(req, timeout=60) as resp, open(tmp, "wb") as out:
                    while True:
                        chunk = resp.read(65536)
                        if not chunk:
                            break
                        out.write(chunk)
                os.replace(tmp, target)
                with lock:
                    done[0] += 1
            except Exception as exc:
                with lock:
                    failed.append((path, str(exc)))
                    done[0] += 1
            tasks.task_done()

    print(f"Lade {total} Soundfiles mit {args.workers} Workern...")
    threads = [threading.Thread(target=worker, daemon=True) for _ in range(args.workers)]
    for thread in threads:
        thread.start()
    while any(thread.is_alive() for thread in threads):
        time.sleep(15)
        with lock:
            print(f"  Fortschritt: {done[0]}/{total} ({skipped[0]} bereits vorhanden), Fehler: {len(failed)}", flush=True)

    print(f"Fertig: {done[0] - len(failed)}/{total} Dateien in {target_root}")
    if failed:
        print(f"{len(failed)} Dateien nicht ladbar:")
        for path, error in failed:
            print(f"  {path}: {error}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
