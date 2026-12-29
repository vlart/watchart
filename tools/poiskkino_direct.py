"""009.3. Direct lookup of the 64 samples without a Wikidata ID match."""
import csv
import json
import sys
from collections import Counter, defaultdict

from poiskkino_batch import ROOT, fetch_ids
from poiskkino_titles import classify, fetch, matches, saved


def sample():
    with (ROOT / 'gaps.csv').open() as f:
        rows = [r for r in csv.DictReader(f) if r['status'] == 'unknown'
                and r['group'] in ('new_movie', 'new_tv', 'shows')]
    assert len(rows) == len({r['tmdb'] for r in rows}) == 64
    for r in rows:
        r.update(ru='', en='', year=2026 if r['group'] == 'new_tv' else int(r['date'][:4]))
    return rows


def id_results(rows):
    hits = defaultdict(dict)
    for field in ('tmdb', 'imdb'):
        data = json.loads((ROOT / f'pk-direct-{field}.json').read_text())
        index = {r[field]: r for r in rows if r[field]}
        assert set(data['ids']) == set(index)
        for d in data['docs']:
            r = index[str(d['externalId'][field])]
            if d['isSeries'] is (r['group'] != 'new_movie'):
                hits[r['tmdb']][d['id']] = d
    return hits


def report(rows):
    by_id = id_results(rows)
    cache = saved()
    stats = defaultdict(Counter)
    found = set()
    with (ROOT / 'direct-results.csv').open('w', newline='') as f:
        out = csv.writer(f)
        out.writerow(['group', 'title', 'year', 'tmdb', 'imdb', 'status', 'method',
                      'kp', 'kp_title', 'kp_year', 'kp_imdb', 'kp_tmdb'])
        for r in rows:
            hits = by_id[r['tmdb']]
            method = 'id'
            if classify(r, hits) != 'candidate':
                assert r['title'] in cache, 'Incomplete search results'
                method = 'id+title' if hits else 'title'
                hits = {**matches(r, cache, ['title']), **hits}
            status = classify(r, hits)
            exact = [d for d in hits.values() if d['year'] == r['year']]
            if status == 'candidate':
                assert len(exact) == 1 and exact[0]['id'] not in found
                found.add(exact[0]['id'])
            stats[r['group']][method if status == 'candidate' else status] += 1
            if status == 'year_review':
                exact = [d for d in hits.values() if not d['year'] or abs(d['year'] - r['year']) <= 1]
            for d in exact or [{}]:
                ids = d.get('externalId') or {}
                out.writerow([r[k] for k in ('group', 'title', 'year', 'tmdb', 'imdb')]
                             + [status, method, d.get('id'), d.get('name') or d.get('alternativeName'),
                                d.get('year'), ids.get('imdb'), ids.get('tmdb')])
    print(dict(stats))


if __name__ == '__main__':
    rows = sample()
    if sys.argv[1:] == ['ids']:
        fetch_ids('direct', rows)
    elif sys.argv[1:] == ['titles']:
        hits = id_results(rows)
        cache = saved()
        queries = [r['title'] for r in rows if r['title'] not in cache
                   and classify(r, hits[r['tmdb']]) != 'candidate']
        if queries:
            fetch(queries, reserve=5)
    elif sys.argv[1:] == ['report']:
        report(rows)
    else:
        raise SystemExit('Use ids, titles or report (offline)')
