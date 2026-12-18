#!/usr/bin/env python3
"""Evaluate javascript in the kiosk webview via the devtools unix socket.

Minimal raw websocket client, no dependencies. Usage:
  python3 wv-eval.py '<expression>'        (defaults serial emulator-5554)
"""
import sys, json, socket, base64, os, struct, subprocess, urllib.request

SERIAL = os.environ.get('WV_SERIAL', 'emulator-5554')

def forward():
    out = subprocess.run(['adb', '-s', SERIAL, 'shell', 'cat', '/proc/net/unix'], capture_output=True, text=True).stdout
    sock = None
    for line in out.splitlines():
        if 'webview_devtools_remote' in line:
            sock = 'webview_devtools_remote_' + line.split('webview_devtools_remote_')[-1].strip()
            break
    if not sock:
        raise RuntimeError('kein devtools socket')
    subprocess.run(['adb', '-s', SERIAL, 'forward', 'tcp:9223', 'localabstract:' + sock], capture_output=True)

def ws_connect(url):
    # url: ws://127.0.0.1:9223/devtools/page/<id>
    rest = url.split('://', 1)[1]
    hostport, path = rest.split('/', 1)
    host, port = hostport.split(':')
    s = socket.create_connection((host, int(port)), timeout=10)
    key = base64.b64encode(os.urandom(16)).decode()
    req = ('GET /%s HTTP/1.1\r\nHost: %s\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n'
           'Sec-WebSocket-Key: %s\r\nSec-WebSocket-Version: 13\r\n\r\n') % (path, hostport, key)
    s.sendall(req.encode())
    resp = b''
    while b'\r\n\r\n' not in resp:
        resp += s.recv(4096)
    if b'101' not in resp.split(b'\r\n')[0]:
        raise RuntimeError('ws handshake: ' + resp[:200].decode(errors='replace'))
    return s

def ws_send(s, payload):
    data = payload.encode()
    header = b'\x81'  # fin + text
    mask = os.urandom(4)
    n = len(data)
    if n < 126:
        header += bytes([0x80 | n])
    elif n < 65536:
        header += bytes([0x80 | 126]) + struct.pack('>H', n)
    else:
        header += bytes([0x80 | 127]) + struct.pack('>Q', n)
    masked = bytes(b ^ mask[i % 4] for i, b in enumerate(data))
    s.sendall(header + mask + masked)

def ws_recv(s):
    def read_exact(n):
        buf = b''
        while len(buf) < n:
            chunk = s.recv(n - len(buf))
            if not chunk:
                raise RuntimeError('ws closed')
            buf += chunk
        return buf
    frags = b''
    while True:
        hdr = read_exact(2)
        fin = hdr[0] & 0x80
        opcode = hdr[0] & 0x0f
        length = hdr[1] & 0x7f
        if length == 126:
            length = struct.unpack('>H', read_exact(2))[0]
        elif length == 127:
            length = struct.unpack('>Q', read_exact(8))[0]
        if hdr[1] & 0x80:
            mask = read_exact(4)
        else:
            mask = None
        payload = read_exact(length) if length else b''
        if mask:
            payload = bytes(b ^ mask[i % 4] for i, b in enumerate(payload))
        if opcode == 9:  # ping -> pong
            continue
        frags += payload
        if fin:
            return frags.decode(errors='replace')

def ws_eval(expr):
    forward()
    data = json.loads(urllib.request.urlopen('http://127.0.0.1:9223/json/list', timeout=5).read())
    page = None
    for t in data:
        if 'meludia' in t.get('url', ''):
            page = t
            break
    if not page:
        for t in data:
            if t.get('type') == 'page':
                page = t
                break
    if not page:
        raise RuntimeError('keine seite: ' + json.dumps(data)[:300])
    s = ws_connect(page['webSocketDebuggerUrl'])
    mid = 1
    ws_send(s, json.dumps({'id': mid, 'method': 'Runtime.evaluate',
                           'params': {'expression': expr, 'returnByValue': True, 'awaitPromise': True}}))
    while True:
        msg = json.loads(ws_recv(s))
        if msg.get('id') == mid:
            s.close()
            return msg

if __name__ == '__main__':
    expr = sys.stdin.read() if len(sys.argv) < 2 else sys.argv[1]
    r = ws_eval(expr)
    res = r.get('result', {}).get('result', {})
    val = res.get('value', res.get('description', res))
    print(json.dumps(val, indent=1)[:4000] if not isinstance(val, str) else val[:4000])
    if 'exceptionDetails' in r.get('result', {}):
        print('EXCEPTION:', json.dumps(r['result']['exceptionDetails'])[:600])
