import re, os, urllib.request, urllib.error, urllib.parse, http.cookiejar

BASE = 'https://web.meludia.com'
ROOT = '/var/tmp/devin/projects/meludia/payload/www'
UA = {'User-Agent': 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36'}

cj = http.cookiejar.CookieJar()
class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **kw):
        return None
opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj), NoRedirect)

def login():
    req = urllib.request.Request(BASE + '/de/login', headers=UA)
    html = opener.open(req, timeout=30).read().decode('utf-8', 'replace')
    m = re.search(r'name="_csrf_token" value="([^"]+)"', html)
    data = urllib.parse.urlencode({
        '_username': 'meludia-beginner@r.z11.de',
        '_password': 'aaaaaaaa',
        '_csrf_token': m.group(1),
    }).encode()
    req = urllib.request.Request(BASE + '/de/login_check', data=data, headers=UA)
    try:
        opener.open(req, timeout=30)
    except urllib.error.HTTPError:
        pass

login()
for path in ['/de/game/', '/de/game/M1', '/de/game/M2', '/de/game/M3', '/de/game/M4', '/de/game/get-user-info']:
    dest = os.path.join(ROOT, path.lstrip('/'))
    if path.endswith('/'):
        dest = os.path.join(dest, 'index')
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    try:
        req = urllib.request.Request(BASE + path, headers=UA)
        try:
            r = opener.open(req, timeout=30)
            body = r.read()
            status = r.status
        except urllib.error.HTTPError as e:
            print(path, 'http', e.code)
            continue
        open(dest, 'wb').write(body)
        print(path, status, len(body), '->', dest)
    except Exception as e:
        print(path, 'err', e)
