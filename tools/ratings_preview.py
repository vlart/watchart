"""Build a personal offline SQLite preview from the 011 snapshots."""
import argparse
from contextlib import closing
from datetime import datetime, timezone
import gzip
import json
from pathlib import Path
import random
import sqlite3
from tempfile import TemporaryDirectory
from urllib.parse import urlencode

from imdb_coverage import index_rows, read_ratings

ROOT = Path("dist/011")
SAMPLE = ROOT / "kp-sample.json"


def sample_kp(keys):
    from poiskkino_batch import catalog_client

    ids = random.Random(11).sample(sorted(keys), 250)
    query = urlencode(dict(id=ids, selectFields=["id", "rating", "votes"], limit=250), doseq=True)
    get = catalog_client()
    before = get("token")["requestsRemaining"]
    if before <= 10:
        raise SystemExit("Low quota")
    result = get("movie?" + query)
    after = get("token")["requestsRemaining"]
    rows = [(d["id"], (d.get("rating") or {}).get("kp"), (d.get("votes") or {}).get("kp"))
            for d in result["docs"]]
    hits = {k for k, _, _ in rows}
    if hits.difference(ids) or len(hits) != len(rows) or result.get("hasNext"):
        raise ValueError("Unexpected IDs or pagination")
    with SAMPLE.open("x") as out:
        json.dump(dict(date=datetime.now(timezone.utc).date().isoformat(), ids=ids,
                       rows=rows, used=before - after), out)


def build(keys, imdb, sample):
    with TemporaryDirectory(dir=ROOT) as folder:
        path = Path(folder) / "ratings-preview.db"
        with closing(sqlite3.connect(path)) as db, db:
            db.execute("CREATE TABLE imdb (kp INTEGER PRIMARY KEY, tenths INTEGER, votes INTEGER)")
            db.execute("CREATE TABLE kinopoisk (kp INTEGER PRIMARY KEY, thousandths INTEGER, votes INTEGER)")
            db.executemany("INSERT INTO imdb VALUES (?,?,?)", (
                (kp, round(imdb[title][0] * 10), imdb[title][1])
                for kp, title in sorted(keys.items()) if title in imdb))
            db.executemany("INSERT INTO kinopoisk VALUES (?,?,?)", (
                (kp, round(score * 1000), votes) for kp, score, votes in sample
                if kp in keys and score and 0 < score <= 10 and votes and votes > 0))
            if not imdb or db.execute("PRAGMA integrity_check").fetchall() != [("ok",)]:
                raise ValueError("Invalid ratings preview")
            print("IMDb, KP, both:", db.execute("""
                SELECT (SELECT count(*) FROM imdb), (SELECT count(*) FROM kinopoisk),
                       (SELECT count(*) FROM imdb JOIN kinopoisk USING (kp))
            """).fetchone())
        archive = path.with_suffix(".db.gz")
        archive.write_bytes(gzip.compress(path.read_bytes(), mtime=0))
        for file in (path, archive):
            print(file.name, file.stat().st_size, "bytes")
            file.replace(ROOT / file.name)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sample-kp", action="store_true",
                        help="Use Lab for one batch of 250 IDs only if no sample is cached")
    args = parser.parse_args()
    rows = index_rows(Path("dist/009/media.db"), Path("dist/009/watchart-imdb.db"))
    keys = {kp: title for _, _, kp, title in rows}
    titles = [title for title in keys.values() if title]
    if len(keys) != len(rows) or len(titles) != len(set(titles)):
        raise ValueError("Ambiguous mapping")
    imdb, _ = read_ratings(ROOT / "title.ratings.tsv.gz", set(titles))
    if args.sample_kp and not SAMPLE.exists():
        sample_kp(keys)
    sample = json.loads(SAMPLE.read_text())["rows"] if SAMPLE.exists() else []
    build(keys, imdb, sample)
