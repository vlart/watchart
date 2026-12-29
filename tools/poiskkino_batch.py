"""009.1. Run a single named pair of requests, or inspect saved results offline."""
from collections import Counter, defaultdict
import csv
from http.client import HTTPSConnection
import json
import sys
import time
from urllib.parse import urlencode
import xml.etree.ElementTree as ET

import lab

ROOT = lab.ROOT / 'dist/009'
FIELDS = ('id', 'externalId', 'name', 'alternativeName', 'year', 'isSeries', 'type')


def sample():
    with (ROOT / 'gaps.csv').open() as f:
        rows = [r for r in csv.DictReader(f) if r['group'] in ('new_movie', 'new_tv', 'shows')
                and r['status'] == 'missing_kp']
    assert len(rows) == len({r['qids'] for r in rows}) == len({r['tmdb'] for r in rows}) == 126
    assert len({r['imdb'] for r in rows if r['imdb']}) == 120
    return rows


def catalog_client():
    xml = lab.run(*lab.device(), 'exec-out', 'run-as', lab.LAB, 'cat', 'shared_prefs/catalog.xml')
    key = ET.fromstring(xml).findtext("string[@name='key']")
    if not key:
        raise SystemExit("Lab catalog key missing")

    def get(path):
        conn = HTTPSConnection('eu-api.poiskkino.dev', timeout=30)
        try:
            conn.request('GET', '/v1.5/' + path, headers={'X-API-KEY': key})
            response = conn.getresponse()
            if response.status != 200:
                raise SystemExit(f'HTTP {response.status}')
            return json.load(response)
        finally:
            conn.close()

    return get


def fetch(stage):
    rows = [r for r in sample() if bool(r['manual_kp']) == (stage == 'pilot')]
    fetch_ids(stage, rows)


def fetch_ids(stage, rows):
    get = catalog_client()
    for field in ('imdb', 'tmdb'):
        dest = ROOT / f'pk-{stage}-{field}.json'
        if dest.exists():
            continue
        ids = [r[field] for r in rows if r[field]]
        query = urlencode({'externalId.' + field: ids, 'selectFields': FIELDS, 'limit': 250}, doseq=True)
        before = get('token')['requestsUsed']
        if before >= 195:
            raise SystemExit('Low quota')
        start = time.monotonic()
        try:
            result = get('movie?' + query)
        finally:
            elapsed = round(time.monotonic() - start, 3)
            after = get('token')['requestsUsed']
            print(stage, field, len(ids), 'used', before, after, 'seconds', elapsed)
        docs = [{k: d.get(k) for k in FIELDS} for d in result['docs']]
        if result.get('hasNext') or len(docs) >= 250:
            raise SystemExit('Check pagination')
        hits = {str((d['externalId'] or {}).get(field)) for d in docs}
        print('docs', len(docs), 'distinct hits', len(hits.intersection(ids)), 'unexpected', len(hits-set(ids)))
        if hits-set(ids):
            raise SystemExit('Check filter')
        with dest.open('x') as out:
            json.dump(dict(ids=ids, docs=docs, before=before, after=after, seconds=elapsed), out, ensure_ascii=False)
        time.sleep(1)


def report():
    rows = sample()
    hits = defaultdict(dict)
    rejected = Counter()
    cost = 0
    for field in ('imdb', 'tmdb'):
        expected = {r[field]: r for r in rows if r[field]}
        sent = []
        for stage in ('pilot', 'rest'):
            result = json.loads((ROOT / f'pk-{stage}-{field}.json').read_text())
            sent.extend(result['ids'])
            cost += result['after'] - result['before']
            for d in result['docs']:
                value = str(d['externalId'][field])
                assert value in result['ids']
                row = expected[value]
                if d['isSeries'] is not (row['group'] != 'new_movie'):
                    rejected[field] += 1
                    continue
                hits[row['tmdb'], field][d['id']] = d
        assert sorted(sent) == sorted(expected)
    stats = defaultdict(Counter)
    with (ROOT / 'poiskkino-results.csv').open('w', newline='') as f:
        writer = csv.writer(f)
        writer.writerow(['group', 'title', 'qid', 'imdb', 'tmdb', 'kp_by_imdb', 'kp_by_tmdb',
                         'api_title', 'api_year', 'status'])
        for row in rows:
            a, b = (hits[row['tmdb'], field] for field in ('imdb', 'tmdb'))
            doc = next(iter((a or b).values()), {})
            year = doc.get('year')
            if not a and not b:
                status = 'missing'
            elif len(a.keys() | b.keys()) > 1:
                status = 'conflict'
            elif year and row['date'] and str(year) != row['date'][:4]:
                status = 'year_mismatch'
            elif a and b:
                status = 'both'
            else:
                status = 'imdb_only' if a else 'tmdb_only'
            stats[row['group']][status] += 1
            writer.writerow([row['group'], row['title'], row['qids'], row['imdb'], row['tmdb'],
                             ' '.join(map(str, a)), ' '.join(map(str, b)),
                             doc.get('alternativeName') or doc.get('name'), year, status])
    print('quota used', cost, 'wrong type', dict(rejected))
    for group, counts in stats.items():
        print(group, dict(counts))
    assert sum(sum(c.values()) for c in stats.values()) == 126


if __name__ == '__main__':
    if sys.argv[1:] in (['pilot'], ['rest']):
        fetch(sys.argv[1])
    elif sys.argv[1:] == ['report']:
        report()
    else:
        raise SystemExit('Use pilot, rest or report (offline)')
