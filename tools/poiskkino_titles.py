"""009.2. One title per request. Reuse local search results across runs."""
import csv
import json
import sys
import time
import unicodedata
from collections import Counter, defaultdict
from urllib.parse import urlencode

from poiskkino_batch import FIELDS, ROOT, catalog_client, sample

CACHE = ROOT / 'title-search.jsonl'


def norm(s):
    return ''.join(c for c in unicodedata.normalize('NFKC', s or '').casefold().replace('ё', 'е')
                   if c.isalnum())


def titles():
    labels = {x['item']['value'].split('/')[-1]: x
              for x in json.loads((ROOT / 'names.json').read_text())['results']['bindings']}
    with (ROOT / 'poiskkino-results.csv').open() as f:
        ids = {r['tmdb'] for r in csv.DictReader(f) if r['status'] == 'missing'}
    rows = [r for r in sample() if r['tmdb'] in ids]
    assert len(rows) == 104
    for r in rows:
        x = labels[r['qids']]
        r['ru'] = x.get('ru', {}).get('value', '')
        r['en'] = x.get('en', {}).get('value', '')
        # The 29 web premieres were dated in 2026 by TVmaze.
        r['year'] = 2026 if r['group'] == 'new_tv' else int(r['date'][:4])
    return rows


def saved():
    if not CACHE.exists():
        return {}
    return {x['query']: x for x in map(json.loads, CACHE.read_text().splitlines())}


def fetch(queries, reserve=10):
    get = catalog_client()
    before = get('token')['requestsRemaining']
    print('before', before, 'planned', len(queries), flush=True)
    if before - len(queries) < reserve:
        raise SystemExit('Low quota')
    with CACHE.open('a') as f:
        for i, q in enumerate(queries):
            result = get('movie/search?' + urlencode({'query': q, 'limit': 50}))
            docs = [{k: d.get(k) for k in FIELDS + ('names', 'countries')} for d in result['docs']]
            f.write(json.dumps(dict(query=q, docs=docs, total=result.get('total')), ensure_ascii=False) + '\n')
            f.flush()
            if i % 20 == 0:
                print(i+1, 'docs', len(docs), flush=True)
            time.sleep(0.5)
    print('after', get('token')['requestsRemaining'])


def matches(row, cache, fields):
    names = {norm(row[k]) for k in ('title', 'ru', 'en', 'name') if row[k]}
    results = {}
    for key in fields:
        for d in cache.get(row[key], {}).get('docs', []):
            if d['isSeries'] is not (row['group'] != 'new_movie'):
                continue
            aliases = [d['name'], d['alternativeName']] + [n['name'] for n in d['names'] or []]
            if not names.intersection(norm(a) for a in aliases):
                continue
            results[d['id']] = d
    return results


def classify(row, results):
    exact = [d for d in results.values() if d['year'] == row['year']]
    if not exact:
        return 'year_review' if any(not d['year'] or abs(d['year'] - row['year']) <= 1
                                    for d in results.values()) else 'missing'
    if len(exact) > 1:
        return 'ambiguous'
    d = exact[0]
    if any(row[k] and (d['externalId'] or {}).get(k) and str(d['externalId'][k]) != row[k]
           for k in ('imdb', 'tmdb')):
        return 'conflict'
    return 'candidate'


def report(rows, cache):
    stats = defaultdict(Counter)
    assert all(r[k] in cache for r in rows for k in ('title', 'ru') if r[k]), 'Incomplete cache'
    with (ROOT / 'title-results.csv').open('w', newline='') as f:
        out = csv.writer(f)
        out.writerow(['group', 'title', 'ru', 'name', 'en', 'year', 'tmdb', 'qid', 'status',
                      'kp', 'kp_title', 'kp_original', 'kp_year', 'via'])
        for r in rows:
            hits = {}
            via = {}
            for key in ('title', 'ru', 'name', 'en'):
                hit = matches(r, cache, [key])
                hits.update(hit)
                for kp in hit:
                    via.setdefault(kp, key)
            status = classify(r, hits)
            stats[r['group']][status] += 1
            selected = [d for d in hits.values() if d['year'] == r['year']]
            if status == 'year_review':
                selected = [d for d in hits.values() if not d['year'] or abs(d['year'] - r['year']) <= 1]
            for d in selected or [{}]:
                out.writerow([r[k] for k in ('group','title','ru','name','en','year','tmdb','qids')]
                             + [status, d.get('id'), d.get('name'), d.get('alternativeName'),
                                d.get('year'), via.get(d.get('id'))])
    print('queries', len({r[k] for r in rows for k in ('title', 'ru') if r[k]}), 'groups', dict(stats))


def check():
    row = dict(group='shows', title='Шоу', ru='', name='', en='', year=2020, imdb='', tmdb='1')
    doc = dict(id=10, name='ШОУ!', alternativeName=None, names=[], year=2020, isSeries=True, externalId={})
    hits = matches(row, {'Шоу': {'docs': [doc, dict(doc, id=11, isSeries=False)]}}, ['title'])
    assert list(hits) == [10] and classify(row, hits) == 'candidate'
    assert classify(row, {10: doc, 12: dict(doc, id=12)}) == 'ambiguous'
    assert classify(row, {10: dict(doc, year=2019)}) == 'year_review'
    assert classify(row, {10: dict(doc, externalId={'tmdb': 2})}) == 'conflict'


if __name__ == '__main__':
    check()
    rows = titles()
    if sys.argv[1:] == ['fetch']:
        cache = saved()
        queries = dict.fromkeys(r[k] for k in ('title', 'ru') for r in rows if r[k])
        fetch([q for q in queries if q not in cache])
    elif sys.argv[1:] == ['report']:
        report(rows, saved())
    else:
        raise SystemExit('Use fetch or report (offline)')
