"""Measure IMDb ratings coverage of the shipped WatchArt index."""

import argparse
from collections import Counter
from contextlib import closing
import csv
import gzip
import json
from pathlib import Path
import sqlite3


def index_rows(index, mapping):
    with closing(sqlite3.connect(":memory:", uri=True)) as db:
        db.execute("ATTACH DATABASE ? AS media", (index.resolve().as_uri() + "?mode=ro",))
        db.execute("ATTACH DATABASE ? AS wikidata", (mapping.resolve().as_uri() + "?mode=ro",))
        return db.execute("""
            SELECT m.kind, m.tmdb, m.kp, w.imdb
            FROM media.ids AS m LEFT JOIN wikidata.ids AS w USING (kind, tmdb, kp)
        """).fetchall()


def read_ratings(ratings, wanted):
    rated = {}
    rating_rows = 0
    with gzip.open(ratings, "rt", encoding="utf-8", newline="") as stream:
        reader = csv.reader(stream, delimiter="\t")
        if next(reader, None) != ["tconst", "averageRating", "numVotes"]:
            raise ValueError("Unexpected IMDb ratings header")
        for imdb, score, votes in reader:
            rating_rows += 1
            if imdb in wanted and 1 <= float(score) <= 10 and int(votes) > 0:
                if imdb in rated:
                    raise ValueError("Duplicate IMDb rating")
                rated[imdb] = (float(score), int(votes))
    if not rating_rows:
        raise ValueError("IMDb ratings file has no data rows")
    return rated, rating_rows


def coverage(index, mapping, ratings):
    rows = index_rows(index, mapping)
    uses = Counter(imdb for _, _, _, imdb in rows if imdb is not None)
    rated, rating_rows = read_ratings(ratings, uses)
    counts = {kind: Counter() for kind in ("movies", "tv")}
    for kind, _, _, imdb in rows:
        group = counts[{0: "movies", 1: "tv"}[kind]]
        group["titles"] += 1
        if imdb is None:
            group["missing_imdb"] += 1
        elif imdb not in rated:
            group["missing_rating"] += 1
        elif uses[imdb] > 1:
            group["rated_shared_id"] += 1
        else:
            group["rated_unique_id"] += 1

    fields = ("titles", "missing_imdb", "missing_rating", "rated_shared_id", "rated_unique_id")
    total = counts["movies"] + counts["tv"]
    return {
        "imdb_rating_rows": rating_rows,
        **{name: {field: group[field] for field in fields}
           for name, group in {**counts, "total": total}.items()},
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--index", type=Path, default=Path("dist/009/media.db"))
    parser.add_argument("--mapping", type=Path, default=Path("dist/009/watchart-imdb.db"))
    parser.add_argument("--ratings", type=Path, default=Path("dist/011/title.ratings.tsv.gz"))
    args = parser.parse_args()
    print(json.dumps(coverage(args.index, args.mapping, args.ratings), indent=2))
