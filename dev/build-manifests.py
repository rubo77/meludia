#!/usr/bin/env python3
"""Build the package manifests for the in-app package download.

For each module package (m1..m4) in /var/www/meludia-soundfiles/packages/
this writes one text file per module: one "size<TAB>path" line per file,
paths relative to the package www root (which mirrors the soundsource
server root). The app downloads the manifest, skips files already present
locally and bulk-downloads the missing ones with progress. Upload the
results to soundsource.z11.de/manifests/ with dev/upload-soundsource.sh
or plain rsync (see header of that script).

Usage: python3 dev/build-manifests.py
"""
import os

PACKAGES = '/var/www/meludia-soundfiles/packages'
OUT = '/var/www/meludia-soundfiles/manifests'


def main():
    os.makedirs(OUT, exist_ok=True)
    for pkg in ['m1', 'm2', 'm3', 'm4']:
        root = os.path.join(PACKAGES, pkg, 'www')
        lines = []
        total = 0
        for dirpath, _dirs, files in os.walk(root):
            for name in files:
                full = os.path.join(dirpath, name)
                rel = os.path.relpath(full, root)
                if '\t' in rel or '\n' in rel:
                    raise ValueError('unsuitable filename: ' + rel)
                size = os.path.getsize(full)
                total += size
                lines.append('%d\t%s' % (size, rel))
        lines.sort()
        target = os.path.join(OUT, pkg + '.txt')
        with open(target, 'w') as fh:
            fh.write('\n'.join(lines) + '\n')
        print('%s: %d files, %.1f GB -> %s' % (pkg, len(lines), total / 1e9, target))


if __name__ == '__main__':
    main()
