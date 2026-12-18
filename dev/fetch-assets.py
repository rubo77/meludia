#!/usr/bin/env python3
"""Download every asset referenced by the provisioned pages.

Scans the html pages in payload/www/de for src=/href=/url() references,
downloads same-host assets into payload/www/ and foreign-host assets into
payload/ext/<host>/. Downloaded css files are scanned recursively for url()
references until the set closes. Resumable: existing files are skipped.
"""
import os, re, time, urllib.request, urllib.error, urllib.parse
import concurrent.futures

BASE = 'https://web.meludia.com'
ROOT = '/var/tmp/devin/projects/meludia/payload'
WWW = os.path.join(ROOT, 'www')
EXT = os.path.join(ROOT, 'ext')
UA = {'User-Agent': 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36'}

REF_RE = re.compile(r'''(?:src|href)\s*=\s*["']([^"']+)["']''', re.I)
URL_RE = re.compile(r'''url\(\s*['"]?([^'")]+)['"]?\s*\)''', re.I)

SKIP_SCHEMES = ('data:', 'javascript:', 'mailto:', 'tel:', '#')

def refs_from(text):
    out = set()
    for m in REF_RE.finditer(text):
        out.add(m.group(1).strip())
    for m in URL_RE.finditer(text):
        out.add(m.group(1).strip())
    return {r for r in out if r and not r.startswith(SKIP_SCHEMES)}

def absolutize(ref, page_path):
    """page_path is the url path of the containing page, e.g. /de/game/Exercise/X"""
    if ref.startswith('//'):
        return 'https:' + ref
    if ref.startswith('http://') or ref.startswith('https://'):
        return ref
    if ref.startswith('/'):
        return BASE + urllib.parse.quote(ref, safe='/%?=&+:@!$,;*()-_.~')
    base = urllib.parse.urljoin(BASE + page_path, ref)
    return base

def dest_for(url):
    parsed = urllib.parse.urlparse(url)
    path = urllib.parse.unquote(parsed.path)
    if parsed.netloc == 'web.meludia.com':
        rel = path.lstrip('/')
        return os.path.join(WWW, rel), 'www'
    rel = path.lstrip('/')
    if not rel:
        rel = 'index'
    return os.path.join(EXT, parsed.netloc.lower(), rel), 'ext'

def fetch(url, dest, tries=3):
    if os.path.exists(dest) and os.path.getsize(dest) > 0:
        return 'skip', None
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    for attempt in range(tries):
        try:
            req = urllib.request.Request(url, headers=UA)
            r = urllib.request.urlopen(req, timeout=30)
            body = r.read()
            if r.status != 200:
                return 'http%d' % r.status, None
            tmp = dest + '.part'
            open(tmp, 'wb').write(body)
            os.replace(tmp, dest)
            return 'ok', body
        except urllib.error.HTTPError as e:
            return 'http%d' % e.code, None
        except Exception:
            time.sleep(1 + attempt)
    return 'fail', None

def main():
    # startmenge: referenzen aus allen html-seiten
    pages = []
    for dirpath, _dirs, files in os.walk(os.path.join(WWW, 'de')):
        for f in files:
            pages.append(os.path.join(dirpath, f))
    print('html-seiten:', len(pages), flush=True)

    pending = set()
    page_url_base = '/de/game/Exercise/x'  # relative refs sind selten; basis egal
    for p in pages:
        try:
            text = open(p, encoding='utf-8', errors='replace').read()
        except OSError:
            continue
        for ref in refs_from(text):
            pending.add(absolutize(ref, page_url_base))

    # feste ergaenzungen: vom js nachgeladene daten
    pending.add(BASE + '/assets/js/jsons/mtbe.de.json')
    pending.add(BASE + '/assets/js/jsons/exercises.de.json')
    pending.add(BASE + '/playlists/index.json')

    seen = set()
    stats = {}
    rounds = 0
    while pending and rounds < 6:
        rounds += 1
        batch = sorted(u for u in pending if u not in seen)
        pending = set()
        for u in batch:
            seen.add(u)
        print('runde %d: %d urls' % (rounds, len(batch)), flush=True)
        new_refs = []
        with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
            futs = {}
            for u in batch:
                path = urllib.parse.urlparse(u).path
                # hreflang-/sprachlinks auf seiten in anderen locales sind
                # keine assets; ebenso alles was nach html-seite statt datei
                # aussieht (kein dateiname mit endung im letzten segment)
                if re.match(r'^/(ar|en|fr|es|it|pt|nl|ru|zh|ja|ko|tr|pl|sv|da|fi|cs|el|he|hi|id|ms|no|ro|th|uk|vi|ca|eu|gl)/', path):
                    stats['locale-skip'] = stats.get('locale-skip', 0) + 1
                    continue
                last = path.rsplit('/', 1)[-1]
                if '.' not in last and not path.startswith('/de/game/e'):
                    stats['page-skip'] = stats.get('page-skip', 0) + 1
                    continue
                dest, kind = dest_for(u)
                futs[pool.submit(fetch, u, dest)] = (u, dest, kind)
            for fut in concurrent.futures.as_completed(futs):
                u, dest, kind = futs[fut]
                res, body = fut.result()
                if res not in ('ok', 'skip'):
                    stats[res] = stats.get(res, 0) + 1
                    if res in ('fail', 'http404'):
                        print('  %s %s' % (res, u), flush=True)
                else:
                    stats[kind] = stats.get(kind, 0) + 1
                # css rekursiv scannen
                if res in ('ok', 'skip') and u.split('?')[0].endswith('.css'):
                    text = None
                    try:
                        text = body.decode('utf-8', 'replace') if body else open(dest, encoding='utf-8', errors='replace').read()
                    except Exception:
                        pass
                    if text:
                        css_base = u.rsplit('/', 1)[0] + '/'
                        for ref in refs_from(text):
                            if ref.startswith('data:'):
                                continue
                            new_refs.append(urllib.parse.urljoin(css_base, ref))
                # js nach /assets/- und /img/-pfaden scannen (spiel-laedt bilder per string)
                if res in ('ok', 'skip') and '.js' in u.split('?')[0]:
                    text = None
                    try:
                        text = body.decode('utf-8', 'replace') if body else open(dest, encoding='utf-8', errors='replace').read()
                    except Exception:
                        pass
                    if text:
                        for m in re.finditer(r"[\"']((?:/assets/|assets/)[^\"']+?\.(?:png|jpg|jpeg|gif|svg|mp3|woff2?|ttf|json|css|js))[\"']", text, re.I):
                            ref = m.group(1)
                            if not ref.startswith('/'):
                                ref = '/' + ref
                            new_refs.append(BASE + urllib.parse.quote(urllib.parse.unquote(ref), safe='/%?=&+:@!$,;*()-_.~'))
        for u in new_refs:
            if u not in seen:
                pending.add(u)
    print('assets fertig:', stats, flush=True)

if __name__ == '__main__':
    main()
