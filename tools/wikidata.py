"""Offline coverage study. See docs/009-wikidata.md for input queries."""
import gzip
import heapq
import json
import re
import sqlite3
import xml.etree.ElementTree as ET
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path("dist/009")


def load(name, pattern=r"[1-9][0-9]{0,17}", root=ROOT):
    values = defaultdict(set)
    total = invalid = 0
    for _, row in ET.iterparse(root / f"{name}.xml"):
        if not row.tag.endswith("}result"):
            continue
        fields = {node.get("name"): node[0].text for node in row}
        qid = int(fields["item"].split("/Q")[-1])
        value = fields["id"] or ""
        total += 1
        if re.fullmatch(pattern, value):
            values[qid].add(value if value.startswith("tt") else int(value))
        else:
            invalid += 1
        row.clear()
    print(name, "rows", total, "invalid", invalid)
    return values


def unique(values):
    return next(iter(values)) if len(values) == 1 else None


def resolve(tmdb, kp):
    items = defaultdict(set)
    for qid, ids in tmdb.items():
        for tid in ids:
            items[tid].add(qid)
    candidates = {}
    missing = 0
    for tid, qids in items.items():
        if not any(q in kp for q in qids):
            missing += 1
            continue
        q = unique(qids)
        if q and len(tmdb[q]) == 1 and len(kp[q]) == 1:
            candidates[tid] = (unique(kp[q]), q)
    counts = Counter(k for k, _ in candidates.values())
    matched = {t: pair for t, pair in candidates.items() if counts[pair[0]] == 1}
    print("TMDB in Wikidata", len(items), "missing KP", missing,
          "ambiguous", len(items) - missing - len(matched), "matched", len(matched))
    return matched


def coverage(name, matched):
    path, = ROOT.glob(f"{name}_ids_*.json.gz")
    with gzip.open(path, "rt", encoding="utf8") as stream:
        popularity = {r["id"]: r["popularity"] for r in map(json.loads, stream)}
    top = heapq.nlargest(1000, popularity, key=popularity.get)
    print(path.name, "matched/total", len(matched.keys() & popularity.keys()), len(popularity),
          "top 100/1000", sum(t in matched for t in top[:100]), sum(t in matched for t in top))


def build(rows, with_imdb):
    path = ROOT / ("watchart-imdb.db" if with_imdb else "watchart.db")
    db = sqlite3.connect(":memory:")
    extra = ", imdb TEXT" if with_imdb else ""
    db.execute(f"""CREATE TABLE ids(kind INTEGER, tmdb INTEGER, kp INTEGER NOT NULL{extra},
                   PRIMARY KEY(kind, tmdb)) WITHOUT ROWID""")
    if with_imdb:
        db.executemany("INSERT INTO ids VALUES (?,?,?,?)", rows)
    else:
        db.executemany("INSERT INTO ids VALUES (?,?,?)", (r[:3] for r in rows))
    db.commit()
    temp = path.with_suffix(".tmp")
    with sqlite3.connect(temp) as dest:
        db.backup(dest)
        assert dest.execute("PRAGMA integrity_check").fetchone() == ("ok",)
        assert dest.execute("SELECT count(*) FROM ids").fetchone()[0] == len(rows)
        assert dest.execute("SELECT kp FROM ids WHERE kind=0 AND tmdb=693134").fetchone() == (4540126,)
    dest.close()
    temp.replace(path)
    data = path.read_bytes()
    packed = gzip.compress(data, mtime=0)
    assert gzip.decompress(packed) == data
    path.with_suffix(".db.gz").write_bytes(packed)
    print(path, len(data), "gzip", len(packed))


if __name__ == "__main__":
    assert resolve({1: {1}, 2: {2}, 3: {2}, 4: {4}, 5: {5}, 6: {6}},
                   {1: {11}, 2: {22}, 3: {33}, 4: {44, 45}, 5: {55}, 6: {55}}) == {1: (11, 1)}
    kp = load(2603)
    imdb = load("imdb", r"tt[0-9]{7,10}")
    rows = []
    for kind, (prop, name) in enumerate([(4947, "movie"), (4983, "tv_series")]):
        matches = resolve(load(prop), kp)
        coverage(name, matches)
        rows.extend((kind, t, k, unique(imdb.get(q, ()))) for t, (k, q) in matches.items())
    rows.sort()
    print("total", len(rows), "distinct KP", len({r[2] for r in rows}),
          "with IMDb", sum(r[3] is not None for r in rows))
    build(rows, False)
    build(rows, True)
