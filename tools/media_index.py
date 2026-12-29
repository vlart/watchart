"""Build a Lab snapshot from the three Wikidata direct-property exports."""
import argparse
from collections import Counter
import gzip
import hashlib
import time
import os
from pathlib import Path
import sqlite3
import subprocess
import tempfile

import lab
import wikidata

ASSET = lab.ROOT / 'app/src/main/assets/media.db.gz'


def export(directory):
    rows = []
    kp = wikidata.load(2603, root=directory)
    for kind, prop in enumerate((4947, 4983)):
        resolved = wikidata.resolve(wikidata.load(prop, root=directory), kp)
        rows.extend((kind, t, k) for t, (k, _) in resolved.items())
    counts = Counter(k for _, _, k in rows)
    rows = sorted(row for row in rows if counts[row[2]] == 1)
    path = directory / 'media.db'
    db = sqlite3.connect(path)
    try:
        db.execute("""CREATE TABLE ids(kind INTEGER, tmdb INTEGER, kp INTEGER NOT NULL,
                    PRIMARY KEY(kind, tmdb)) WITHOUT ROWID""")
        db.executemany('INSERT INTO ids VALUES (?,?,?)', rows)
        db.commit()
        if db.execute('PRAGMA integrity_check').fetchone() != ('ok',):
            raise ValueError('Invalid SQLite database')
        for kind, tid, expected in [(0, 693134, 4540126), (1, 37680, 557806)]:
            if db.execute('SELECT kp FROM ids WHERE kind=? AND tmdb=?', (kind, tid)).fetchone() != (expected,):
                raise ValueError('Reference title mismatch')
        if len(rows) < 220000:
            raise ValueError('Unexpectedly small export')
    finally:
        db.close()
    print('Lab rows', len(rows), 'bytes', path.stat().st_size)
    return path


def download(directory):
    for prop in (2603, 4947, 4983):
        query = f'SELECT ?item ?id WHERE {{ ?item wdt:P{prop} ?id . }}'
        subprocess.run(['curl', '-fsS', '--http1.1', '--compressed', '--retry-all-errors', '--max-time', '300', '--retry', '2',
                        '-A', 'WatchArt/0.1 (weekly media index)', '-G', 'https://query.wikidata.org/sparql',
                        '--data-urlencode', 'query=' + query, '-d', 'format=xml',
                        '-o', directory / f'{prop}.xml'], check=True)


def push(path):
    adb = lab.device()
    # run-as writes only Lab's private directory. Replace atomically after verification.
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    current = lab.run(*adb, 'shell', f'run-as {lab.LAB} sha256sum files/media.db 2>/dev/null || true')
    if current.startswith(digest + ' '):
        print('Lab index already current')
        return
    command = ('mkdir -p files && cat > files/media.new && '
               f'test "$(sha256sum files/media.new | cut -d" " -f1)" = {digest} && '
               'mv files/media.new files/media.db')
    with path.open('rb') as data:
        result = subprocess.run([*adb, 'shell', '-T', f"run-as {lab.LAB} sh -c '{command}'"],
                                stdin=data, capture_output=True, timeout=90)
    if result.returncode:
        raise SystemExit('Lab index transfer failed')
    print('Lab index updated')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--refresh', action='store_true')
    parser.add_argument('--bundle', action='store_true')
    parser.add_argument('--push', action='store_true')
    parser.add_argument('--weekly', action='store_true', help='Refresh every seven days and retry delivery daily')
    args = parser.parse_args()
    out = lab.ROOT / 'dist/009'
    out.mkdir(parents=True, exist_ok=True)
    target = out / 'media.db'
    if args.weekly:
        if target.exists() and time.time() - target.stat().st_mtime < 7 * 86400:
            push(target)
            raise SystemExit(0)
        args.refresh = args.push = True
    with tempfile.TemporaryDirectory(dir=out) as temp:
        folder = Path(temp)
        if args.refresh:
            download(folder)
        else:
            for prop in (2603, 4947, 4983):
                (folder / f'{prop}.xml').symlink_to(out / f'{prop}.xml')
        path = export(folder)
        os.replace(path, target)
        if args.bundle:
            ASSET.parent.mkdir(parents=True, exist_ok=True)
            packed = gzip.compress(target.read_bytes(), mtime=0)
            if gzip.decompress(packed) != target.read_bytes():
                raise ValueError('Failed compression check')
            ASSET.write_bytes(packed)
        if args.push:
            push(target)
