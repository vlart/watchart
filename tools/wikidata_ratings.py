"""Compare Wikidata review scores with the 011 IMDb coverage snapshot."""

import argparse
from collections import Counter, defaultdict
from datetime import date, timedelta
import json
from pathlib import Path
import re
from statistics import median

from imdb_coverage import index_rows, read_ratings
from wikidata import load, resolve


def score_out_of_ten(text):
    match = re.fullmatch(r"\s*(\d+(?:[.,]\d+)?)\s*/\s*10\s*", text)
    if match:
        value = float(match[1].replace(",", "."))
        if 1 <= value <= 10:
            return value
    return None


def date_bucket(dates, as_of):
    if not dates:
        return "undated"
    age = as_of - max(dates)
    if age <= timedelta(days=30):
        return "last_30_days"
    if age <= timedelta(days=365):
        return "31_to_365_days"
    return "older"


def report(rows, matches, official, bindings, as_of):
    sources = {"Q37312": "IMDb", "Q2389071": "Kinopoisk"}
    ratings = {source: defaultdict(set) for source in sources.values()}
    statements = {source: set() for source in sources.values()}
    for row in bindings:
        fields = {key: field["value"] for key, field in row.items()}
        source = sources[fields["source"].rsplit("/", 1)[-1]]
        statements[source].add(fields["statement"])
        score = score_out_of_ten(fields["score"])
        if score is None or "part" in fields:
            continue
        qid = int(fields["item"].rsplit("/Q", 1)[-1])
        observed = None
        if fields.get("precision") in {"11", "12", "13", "14"}:
            try:
                day = date.fromisoformat(fields["date"][:10])
                if day <= as_of:
                    observed = day
            except ValueError:
                pass
        ratings[source][qid].add((score, observed))

    totals = Counter()
    counts = {source: Counter() for source in sources.values()}
    new_imdb = []
    coverage = {source: [] for source in sources.values()}
    for kind, tmdb, kp, imdb in rows:
        missing = imdb not in official
        totals["titles"] += 1
        totals["missing_official_imdb"] += missing
        qid = matches.get((kind, tmdb, kp))
        if qid is None:
            totals["unmatched_wikidata_items"] += 1
            continue
        for source, items in ratings.items():
            if qid not in items:
                continue
            dates = {day for _, day in items[qid] if day is not None}
            bucket = date_bucket(dates, as_of)
            counts[source]["titles"] += 1
            counts[source]["tv" if kind else "movies"] += 1
            counts[source][bucket] += 1
            counts[source]["missing_official_imdb"] += missing
            if dates:
                coverage[source].append(max(dates))
            if source == "IMDb" and missing:
                new_imdb.append({
                    "kind": kind, "tmdb": tmdb, "kp": kp, "imdb": imdb, "wikidata": f"Q{qid}",
                    "latest_score_date": max(dates).isoformat() if dates else None,
                })

    return {
        "as_of": as_of.isoformat(), **totals,
        "sources": {
            source: {
                **{key: count[key] for key in ("titles", "movies", "tv", "last_30_days",
                   "31_to_365_days", "older", "undated", "missing_official_imdb")},
                "global_statements": len(statements[source]),
                "global_items_with_usable_score": len(ratings[source]),
                "oldest_latest_date": min(coverage[source]).isoformat() if coverage[source] else None,
                "newest_date": max(coverage[source]).isoformat() if coverage[source] else None,
                "median_dated_age_days": median((as_of - day).days for day in coverage[source])
                    if coverage[source] else None,
            }
            for source, count in counts.items()
        },
        "new_imdb": new_imdb,
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--as-of", required=True, type=date.fromisoformat)
    parser.add_argument("--input", type=Path, default=Path("dist/011/wikidata-ratings.json"))
    parser.add_argument("--verified", type=Path)
    parser.add_argument("--output", type=Path, default=Path("dist/011/wikidata-coverage.json"))
    args = parser.parse_args()
    previous = Path("dist/009")
    rows = index_rows(previous / "media.db", previous / "watchart-imdb.db")
    official, _ = read_ratings(Path("dist/011/title.ratings.tsv.gz"), {row[3] for row in rows})
    kp_ids = load(2603, root=previous)
    matches = {
        (kind, tmdb, kp): qid
        for kind, property_id in enumerate((4947, 4983))
        for tmdb, (kp, qid) in resolve(load(property_id, root=previous), kp_ids).items()
    }
    if args.verified:
        verified = defaultdict(set)
        for row in json.loads(args.verified.read_text())["results"]["bindings"]:
            fields = {key: field["value"] for key, field in row.items()}
            kind = {"P4947": 0, "P4983": 1}[fields["prop"].rsplit("/", 1)[-1]]
            key = kind, int(fields["tmdb"]), int(fields["kp"])
            verified[key].add(int(fields["item"].rsplit("/Q", 1)[-1]))
        for key, qids in verified.items():
            if len(qids) == 1:
                matches.setdefault(key, next(iter(qids)))
    bindings = json.loads(args.input.read_text())["results"]["bindings"]
    result = report(rows, matches, official, bindings, args.as_of)
    args.output.write_text(json.dumps(result, indent=2) + "\n")
    print(json.dumps({key: value for key, value in result.items() if key != "new_imdb"}, indent=2))
