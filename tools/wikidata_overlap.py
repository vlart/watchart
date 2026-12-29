"""Export both sides of cross-type Kinopoisk matches for manual review."""
import csv
import gzip
import io
import json
import zipfile
import sqlite3
from collections import Counter

from wikidata import ROOT, load


def movie_records():
    with zipfile.ZipFile(ROOT / "movies2.zip") as archive:
        with archive.open("TMDB_all_movies.csv") as data:
            yield from csv.DictReader(io.TextIOWrapper(data, encoding="utf8"))


def titles(name, wanted):
    path, = ROOT.glob(f"{name}_ids_*.json.gz")
    with gzip.open(path, "rt", encoding="utf8") as stream:
        return {r["id"]: r.get("original_title") or r.get("original_name")
                for r in map(json.loads, stream) if r["id"] in wanted}


def side(db, kind, prop, name):
    pairs = {kp: (tmdb, imdb) for kp, tmdb, imdb in db.execute("""
        SELECT kp, tmdb, imdb FROM ids WHERE kind=? AND kp IN
        (SELECT kp FROM ids GROUP BY kp HAVING count(*)=2)""", (kind,))}
    wanted = {t for t, _ in pairs.values()}
    qids = {t: q for q, ids in load(prop).items() for t in ids if t in wanted}
    names = titles(name, wanted)
    return {kp: (t, f"Q{qids[t]}", imdb, names.get(t)) for kp, (t, imdb) in pairs.items()}


if __name__ == "__main__":
    db = sqlite3.connect(f"file:{ROOT}/watchart-imdb.db?mode=ro", uri=True)
    movies = side(db, 0, 4947, "movie")
    tv = side(db, 1, 4983, "tv_series")
    assert movies.keys() == tv.keys()
    wanted = {m[0] for m in movies.values()}
    external = {int(r["id"]): r["imdb_id"] for r in movie_records() if int(r["id"]) in wanted}
    counts = Counter()
    with (ROOT / "overlap.csv").open("w", encoding="utf8", newline="") as out:
        writer = csv.writer(out)
        writer.writerow(["kp", "group", "same_number", "title_check", "external_movie_imdb", "review"] + [f"{kind}_{field}" for kind in ("movie", "tv")
                                           for field in ("tmdb", "qid", "imdb", "title")])
        for kp, m in movies.items():
            t = tv[kp]
            group = "same_item" if m[1] == t[1] else "different_items"
            imdb = "missing" if not (m[2] and t[2]) else "same" if m[2] == t[2] else "different"
            title = "missing" if not (m[3] and t[3]) else "same" if m[3] == t[3] else "different"
            counts[group, imdb, title] += 1
            other = external.get(m[0])
            review = group == "different_items" or m[0] == t[0] or bool(other and m[2] and other != m[2])
            writer.writerow([kp, group, m[0] == t[0], title, other, review, *m, *t])
    print(counts)
