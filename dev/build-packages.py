#!/usr/bin/env python3
"""Build the five provisioning packages from the complete payload tree.

Packages land in packages/ next to the payload (hardlinks, no extra space):

  base/  everything except most of www/audio (pages, playlists, rules,
         assets, foreign ext/) plus the sounds of the start lessons
         (exercise E1 of every branch of every target in all modules)
  m1..m4/ incremental sound trees: all sounds of the module's exercises
         minus what base already carries; they are layered onto base

Usage: python3 dev/build-packages.py [payload-root]
Default payload root: /var/tmp/devin/projects/meludia/payload
"""
import json, os, re, sys, shutil

ROOT = sys.argv[1] if len(sys.argv) > 1 else '/var/tmp/devin/projects/meludia/payload'
PL = os.path.join(ROOT, 'www/playlists')
AU = os.path.join(ROOT, 'www/audio')
OUT = os.path.join(os.path.dirname(ROOT.rstrip('/')), 'packages')

LEGACY = ['az607628.vo.msecnd.net/audio/', 'Files_Audio/', 'http://', 'https://', '/']

def normalize(p):
    for pre in LEGACY:
        p = p.replace(pre, '', 1)
    return p

def walk(x):
    if isinstance(x, dict):
        for k, v in x.items():
            if k == 'mp3path' and isinstance(v, str):
                yield v
            else:
                yield from walk(v)
    elif isinstance(x, list):
        for v in x:
            yield from walk(v)

def exercise_sounds():
    """map exercise id -> set of normalized sound paths, from all playlists."""
    per_ex = {}
    for fn in sorted(os.listdir(PL)):
        if not fn.endswith('.json') or fn == 'index.json':
            continue
        ex = fn.split('_')[0]
        if not re.match(r'M\dT\dB\dE\d$', ex):
            continue
        try:
            data = json.load(open(os.path.join(PL, fn), encoding='utf-8'))
        except Exception:
            continue
        per_ex.setdefault(ex, set()).update(normalize(p) for p in walk(data))
    return per_ex

def linktree_file(src, dst):
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    if os.path.exists(dst):
        return 'skip'
    try:
        os.link(src, dst)
        return 'link'
    except OSError:
        shutil.copy2(src, dst)
        return 'copy'

def main():
    per_ex = exercise_sounds()
    base_sounds = set()
    mod_sounds = {'M1': set(), 'M2': set(), 'M3': set(), 'M4': set()}
    for ex, paths in per_ex.items():
        m = re.match(r'(M\d)T\dB\dE(\d)', ex)
        if not m:
            continue
        mod, enum = m.group(1), m.group(2)
        if mod in mod_sounds:
            mod_sounds[mod] |= paths
        if enum == '1':
            base_sounds |= paths

    stats = {}

    # base package: whole payload tree minus audio, plus base sounds
    base = os.path.join(OUT, 'base')
    n = 0
    for dirpath, _d, files in os.walk(os.path.join(ROOT, 'www')):
        rel_dir = os.path.relpath(dirpath, ROOT)
        if rel_dir.startswith('www/audio'):
            continue
        for f in files:
            srcf = os.path.join(dirpath, f)
            dstf = os.path.join(base, rel_dir, f)
            if linktree_file(srcf, dstf) != 'skip':
                n += 1
    for rel in sorted(base_sounds):
        srcf = os.path.join(AU, rel)
        if not os.path.exists(srcf):
            continue
        dstf = os.path.join(base, 'www/audio', rel)
        if linktree_file(srcf, dstf) != 'skip':
            n += 1
    # foreign host assets
    ext = os.path.join(ROOT, 'ext')
    if os.path.isdir(ext):
        for dirpath, _d, files in os.walk(ext):
            rel_dir = os.path.relpath(dirpath, ROOT)
            for f in files:
                if linktree_file(os.path.join(dirpath, f), os.path.join(base, rel_dir, f)) != 'skip':
                    n += 1
    stats['base'] = n

    # module packages: incremental sound trees
    for mod, sounds in sorted(mod_sounds.items()):
        pkg = os.path.join(OUT, mod.lower())
        n = 0
        for rel in sorted(sounds - base_sounds):
            srcf = os.path.join(AU, rel)
            if not os.path.exists(srcf):
                continue
            dstf = os.path.join(pkg, 'www/audio', rel)
            if linktree_file(srcf, dstf) != 'skip':
                n += 1
        stats[mod.lower()] = n

    print('pakete gebaut in', OUT)
    for k, v in sorted(stats.items()):
        print(' ', k, '| neue dateien verlinkt:', v)

if __name__ == '__main__':
    main()
