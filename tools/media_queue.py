"""Prepare P2603 suggestions for review. No Wikidata write credentials or edits."""
from collections import Counter, defaultdict
import csv
from datetime import date, timedelta
import json
from pathlib import Path
import re
import sqlite3
import subprocess
import sys
from urllib.parse import urlencode

from poiskkino_batch import ROOT, FIELDS, catalog_client


def recent():
    end = date.today()
    start = end - timedelta(days=7)
    template = Path(__file__).with_name('recent_media.rq').read_text()
    query = template.replace('START', f'{start}T00:00:00Z').replace('END', f'{end}T00:00:00Z')
    response = subprocess.check_output(['curl', '-fsS', '--compressed', '--max-time', '90',
        '-A', 'WatchArt/0.1 (media matching queue)', '-G', 'https://query.wikidata.org/sparql',
        '--data-urlencode', 'query=' + query, '-d', 'format=json'])
    json.loads(response)['results']['bindings']
    (ROOT / 'recent.json').write_bytes(response)


def candidates(data):
    values = defaultdict(set)
    for fields in data['results']['bindings']:
        x = {k: v['value'] for k, v in fields.items()}
        qid = x['item'].split('/')[-1]
        if (re.fullmatch('Q[1-9][0-9]*', qid) and re.fullmatch('tt[0-9]{7,10}', x['imdb'])
                and re.fullmatch('[1-9][0-9]{0,15}', x['tmdb']) and x['kind'] in ('movie', 'series')):
            values[qid].add((x['imdb'], x['kind'], int(x['tmdb']), int(x['date'][:4])))
    rows = [(q, *next(iter(v))) for q, v in values.items() if len(v) == 1]
    counts = Counter(r[1] for r in rows)
    return [r for r in rows if counts[r[1]] == 1]


def suggestions(rows, docs):
    by_imdb = defaultdict(dict)
    for d in docs:
        ids = d.get('externalId') or {}
        if isinstance(d.get('id'), int) and d['id'] > 0:
            by_imdb[ids.get('imdb')][d['id']] = d
    for q, imdb, kind, tmdb, year in rows:
        hits = by_imdb[imdb]
        if len(hits) != 1:
            continue
        doc = next(iter(hits.values()))
        if (doc['externalId'].get('tmdb') == tmdb and doc.get('year') == year
                and doc.get('isSeries') is (kind == 'series')):
            yield (q, imdb, kind, tmdb, year, doc['id'])


def run(live):
    if live:
        recent()
    rows = candidates(json.loads((ROOT / 'recent.json').read_text()))
    if live:
        get = catalog_client()
        if get('token')['requestsRemaining'] <= 10:
            print('Quota reserved for playback')
            return
        docs = []
        for i in range(0, min(len(rows), 200), 100):
            query = urlencode({'externalId.imdb': [r[1] for r in rows[i:i+100]],
                               'selectFields': FIELDS, 'limit': 250}, doseq=True)
            result = get('movie?' + query)
            if result.get('hasNext'):
                raise ValueError('Incomplete result')
            docs.extend(result['docs'])
    else:
        docs = [d for path in ROOT.glob('pk-*-imdb.json') for d in json.loads(path.read_text())['docs']]
    db = sqlite3.connect(f"file:{ROOT}/media.db?mode=ro", uri=True)
    existing = {row[0] for row in db.execute('SELECT kp FROM ids')}
    db.close()
    found = list(suggestions(rows, docs))
    counts = Counter(r[-1] for r in found)
    safe = [r for r in found if counts[r[-1]] == 1 and r[-1] not in existing]
    target = ROOT / f"review-{date.today()}{'' if live else '-offline'}.csv"
    with target.open('w', newline='') as out:
        writer = csv.writer(out)
        writer.writerow(['qid', 'imdb', 'kind', 'tmdb', 'year', 'proposed_kp'])
        writer.writerows(safe)
    print('Recent items', len(rows), 'for review', len(safe))


if __name__ == '__main__':
    if sys.argv[1:] not in (['--live'], ['--offline']):
        raise SystemExit('Use --offline or --live')
    run(sys.argv[1] == '--live')
