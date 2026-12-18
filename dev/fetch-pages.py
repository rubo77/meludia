#!/usr/bin/env python3
"""Download the server-rendered pages and rule JSONs for the offline payload.

Needs a logged-in session (exercise pages redirect to login otherwise).
Re-logs in automatically when a 302 appears. Resumable: existing files
are skipped.
"""
import json, os, time, urllib.request, urllib.error, http.cookiejar
import concurrent.futures

BASE = 'https://web.meludia.com'
ROOT = '/var/tmp/devin/projects/meludia/payload/www'
INDEX_SRC = '/var/tmp/devin/projects/meludia/playlists-index.json'
USER = 'meludia-beginner@r.z11.de'
PASS = 'aaaaaaaa'
UA = {'User-Agent': 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36'}

cj = http.cookiejar.CookieJar()
opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))

def login():
    req = urllib.request.Request(BASE + '/de/login', headers=UA)
    html = opener.open(req, timeout=30).read().decode('utf-8', 'replace')
    import re
    m = re.search(r'name="_csrf_token" value="([^"]+)"', html)
    if not m:
        raise RuntimeError('kein csrf token')
    data = urllib.parse.urlencode({
        '_username': USER,
        '_password': PASS,
        '_csrf_token': m.group(1),
    }).encode()
    req = urllib.request.Request(BASE + '/de/login_check', data=data, headers=UA)
    try:
        opener.open(req, timeout=30)
    except urllib.error.HTTPError as e:
        if e.code not in (301, 302, 303):
            raise

import urllib.parse

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **kw):
        return None

opener_no_redir = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj), NoRedirect)

def fetch_page(url, dest, tries=4):
    if os.path.exists(dest) and os.path.getsize(dest) > 500:
        return 'skip'
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    for attempt in range(tries):
        try:
            req = urllib.request.Request(url, headers=UA)
            try:
                r = opener_no_redir.open(req, timeout=30)
                status = r.status
                body = r.read()
            except urllib.error.HTTPError as e:
                if e.code in (301, 302, 303):
                    login()
                    continue
                raise
            if status != 200 or len(body) < 200:
                time.sleep(1 + attempt)
                continue
            tmp = dest + '.part'
            open(tmp, 'wb').write(body)
            os.replace(tmp, dest)
            return 'ok'
        except urllib.error.HTTPError as e:
            if e.code in (403, 404):
                return 'http%d' % e.code
            time.sleep(1 + attempt)
        except Exception:
            time.sleep(1 + attempt)
    return 'fail'

def jobs():
    out = []
    idx = json.load(open(INDEX_SRC, encoding='utf-8'))
    exs = sorted(idx.keys())
    # spiral-seiten: 25 targets (M1-M3 T1-8 + M4T1)
    targets = []
    for m in (1, 2, 3):
        for t in range(1, 9):
            targets.append('M%dT%d' % (m, t))
    targets.append('M4T1')
    for tg in targets:
        url = '%s/de/game/Target/%s' % (BASE, tg)
        dest = os.path.join(ROOT, 'de/game/Target', tg)
        out.append((url, dest, 'target/' + tg))
    for ex in exs:
        url = '%s/de/game/Exercise/%s' % (BASE, ex)
        dest = os.path.join(ROOT, 'de/game/Exercise', ex)
        out.append((url, dest, 'exercise/' + ex))
        url = '%s/de/game/e%s/rule' % (BASE, ex)
        dest = os.path.join(ROOT, 'de/game/e%s' % ex, 'rule')
        out.append((url, dest, 'rule/' + ex))
    return out

def main():
    print('einloggen...', flush=True)
    login()
    alljobs = jobs()
    print('page-jobs:', len(alljobs), flush=True)
    stats = {}
    done = 0
    # pages sequentiell wegen session, aber rules sind json - trotzdem einheitlich
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        futs = {pool.submit(fetch_page, u, d): n for (u, d, n) in alljobs}
        for fut in concurrent.futures.as_completed(futs):
            res = fut.result()
            stats[res] = stats.get(res, 0) + 1
            done += 1
            if done % 100 == 0:
                print('pages %d/%d %s' % (done, len(alljobs), stats), flush=True)
    print('pages fertig:', stats, flush=True)

if __name__ == '__main__':
    main()
