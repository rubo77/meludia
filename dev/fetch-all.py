#!/usr/bin/env python3
"""Download the complete Meludia offline content universe.

Phase 1: all playlist JSONs for the 625 exercises listed in playlists-index.json
Phase 2: extract unique sound paths
Phase 3: download all unique sound files
Everything is resumable; existing files are skipped.
"""
import json, os, sys, time, urllib.request, urllib.error
import concurrent.futures

BASE = 'https://web.meludia.com'
ROOT = '/var/tmp/devin/projects/meludia/payload'
PL_DIR = os.path.join(ROOT, 'playlists')
SF_DIR = os.path.join(ROOT, 'soundfiles')
INDEX_SRC = '/var/tmp/devin/projects/meludia/playlists-index.json'
M1T1_STOCK = '/var/tmp/devin/projects/meludia/soundfiles-dl'
UA = {'User-Agent': 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36'}

def fetch(url, dest, tries=4):
    if os.path.exists(dest) and os.path.getsize(dest) > 100:
        return 'skip'
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    for attempt in range(tries):
        try:
            req = urllib.request.Request(url, headers=UA)
            with urllib.request.urlopen(req, timeout=30) as r:
                data = r.read()
            if len(data) < 50:
                return 'empty'
            tmp = dest + '.part'
            open(tmp, 'wb').write(data)
            os.replace(tmp, dest)
            return 'ok'
        except urllib.error.HTTPError as e:
            if e.code in (403, 404):
                return 'http%d' % e.code
            time.sleep(1 + attempt)
        except Exception:
            time.sleep(1 + attempt)
    return 'fail'

def instrument_of(entry):
    ins = entry if isinstance(entry, dict) else {}
    if '' in ins and ins['']:
        return ''
    for k, v in ins.items():
        if v:
            return k
    keys = list(ins.keys())
    return keys[0] if keys else ''

def phase_playlists():
    idx = json.load(open(INDEX_SRC, encoding='utf-8'))
    jobs = []
    for ex, entry in sorted(idx.items()):
        instr = instrument_of(entry)
        for kind, suffix in (('seq', '_A'), ('btn', '_boutons_A')):
            name = '%s_%s%s.json' % (ex, instr, suffix)
            url = '%s/playlists/%s' % (BASE, name)
            jobs.append((url, os.path.join(PL_DIR, name), name))
    print('playlist-jobs:', len(jobs), flush=True)
    stats = {}
    done = 0
    with concurrent.futures.ThreadPoolExecutor(max_workers=10) as pool:
        futs = {pool.submit(fetch, u, d): n for (u, d, n) in jobs}
        for fut in concurrent.futures.as_completed(futs):
            res = fut.result()
            stats[res] = stats.get(res, 0) + 1
            done += 1
            if done % 100 == 0:
                print('playlists %d/%d %s' % (done, len(jobs), stats), flush=True)
    print('playlists fertig:', stats, flush=True)

def walk_paths(x, out):
    if isinstance(x, dict):
        p = x.get('mp3path')
        if p:
            out.add(p)
        for v in x.values():
            walk_paths(v, out)
    elif isinstance(x, list):
        for v in x:
            walk_paths(v, out)

LEGACY = ['az607628.vo.msecnd.net/audio/', 'Files_Audio/', 'http://', 'https://', '/']

def normalize(mp3path):
    # replicates correctUrl exactly: javascript string.replace with a string
    # argument replaces only the FIRST occurrence, so nested paths like
    # /SG_Density/out/x/state_1/out.mp3 keep their inner slashes while the
    # leading one is stripped.
    p = mp3path
    for pre in LEGACY:
        p = p.replace(pre, '', 1)
    return p

def phase_enumerate():
    paths = set()
    bad = []
    for fn in sorted(os.listdir(PL_DIR)):
        if not fn.endswith('.json'):
            continue
        fp = os.path.join(PL_DIR, fn)
        try:
            data = json.load(open(fp, encoding='utf-8'))
        except Exception:
            bad.append(fn)
            continue
        walk_paths(data, paths)
    norm = sorted(set(normalize(p) for p in paths if p.strip('/')))
    open(os.path.join(ROOT, 'soundpaths.txt'), 'w').write('\n'.join(norm) + '\n')
    print('eindeutige sound-pfade:', len(norm), '| unparseable playlists:', len(bad), flush=True)
    if bad:
        print('bad:', bad[:10], flush=True)

def phase_sounds():
    listf = os.path.join(ROOT, 'soundpaths.txt')
    paths = [l.strip() for l in open(listf) if l.strip()]
    # reuse existing M1T1 stock first
    copied = 0
    jobs = []
    for rel in paths:
        dest = os.path.join(SF_DIR, rel)
        if os.path.exists(dest):
            continue
        stock = os.path.join(M1T1_STOCK, rel)
        if os.path.exists(stock):
            os.makedirs(os.path.dirname(dest), exist_ok=True)
            try:
                os.link(stock, dest)
                copied += 1
                continue
            except OSError:
                pass
        jobs.append((rel, dest))
    print('aus M1T1-bestand verlinkt:', copied, '| zu laden:', len(jobs), flush=True)
    stats = {}
    done = 0
    def dl(job):
        rel, dest = job
        url = '%s/audio/%s' % (BASE, urllib.request.quote(rel))
        return fetch(url, dest)
    with concurrent.futures.ThreadPoolExecutor(max_workers=10) as pool:
        futs = {pool.submit(dl, j): j[0] for j in jobs}
        for fut in concurrent.futures.as_completed(futs):
            res = fut.result()
            stats[res] = stats.get(res, 0) + 1
            done += 1
            if done % 200 == 0:
                print('sounds %d/%d %s' % (done, len(jobs), stats), flush=True)
    print('sounds fertig:', stats, flush=True)

if __name__ == '__main__':
    os.makedirs(PL_DIR, exist_ok=True)
    os.makedirs(SF_DIR, exist_ok=True)
    which = sys.argv[1] if len(sys.argv) > 1 else 'all'
    if which in ('playlists', 'all'):
        phase_playlists()
    if which in ('enum', 'all'):
        phase_enumerate()
    if which in ('sounds', 'all'):
        phase_sounds()
