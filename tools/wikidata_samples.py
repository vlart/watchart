"""Sample top titles independently of Wikidata. Run after wikidata_overlap.py."""
import csv
import gzip
import json
import sqlite3
from collections import defaultdict
from datetime import date, timedelta

from wikidata import ROOT
from wikidata_overlap import movie_records

END = date(2026, 12, 28)
START = END - timedelta(days=89)


def catalog(name):
    path, = ROOT.glob(f"{name}_ids_*.json.gz")
    with gzip.open(path, "rt", encoding="utf8") as source:
        return {x["id"]: (x["popularity"], x.get("original_title") or x.get("original_name"))
                for x in map(json.loads, source)}


def movies(groups):
    external = {}
    for x in movie_records():
        if x["status"] != "Released" or not x["release_date"] or x["release_date"] > END.isoformat():
            continue
        tid = int(x["id"])
        if x["release_date"] >= START.isoformat():
            groups["new_movie"].add(tid)
        if "Russia" in x["production_countries"].split(", "):
            groups["ru_movie"].add(tid)
            if x["original_language"] == "ru":
                groups["ru_language_movie"].add(tid)
        if "Animation" in x["genres"].split(", "):
            groups["animation_movie"].add(tid)
        if x["imdb_id"]:
            external[tid] = x["imdb_id"]
    return external


def shows(groups):
    older = set()
    with gzip.open(ROOT / "tv-details.json.gz") as data:
        for x in json.load(data):
            if not x["first_air_date"] or x["first_air_date"] > "2026-02-12":
                continue
            older.add(x["id"])
            if x["type"] in ("Scripted", "Miniseries") and "RU" in x["origin_country"]:
                groups["ru_series"].add(x["id"])
            if "Animation" in x["genres"]:
                groups["animation_tv"].add(x["id"])
            if x["type"] in ("Reality", "Talk Show"):
                groups["shows"].add(x["id"])
                groups[x["type"]].add(x["id"])
    return older


def premieres(tv, older):
    by_name = defaultdict(list)
    for tid, (_, name) in tv.items():
        if name:
            by_name[name.strip().casefold()].append(tid)
    series = {}
    for i in range(90):
        day = START + timedelta(days=i)
        with (ROOT / "schedule" / f"{day}.json").open() as source:
            for episode in json.load(source):
                show = episode["_embedded"]["show"]
                if show["type"] in ("Scripted", "Animation") and show["premiered"] == str(day):
                    series[show["id"]] = show
    candidates = defaultdict(list)
    for x in series.values():
        ids = by_name[x["name"].strip().casefold()]
        if len(ids) == 1:
            candidates[ids[0]].append(x)
    selected = {tid: entries[0] for tid, entries in candidates.items() if len(entries) == 1 and tid not in older}
    print("TVmaze premieres", len(series), "unique titles matched", len(selected))
    return selected


def report(kind, groups, titles, new, writer):
    db = sqlite3.connect(f"file:{ROOT}/watchart-imdb.db?mode=ro", uri=True)
    ids = {t: (kp, imdb) for t, kp, imdb in db.execute("SELECT tmdb,kp,imdb FROM ids WHERE kind=?", (kind,))}
    with (ROOT / "overlap.csv").open() as source:
        overlap = {int(x["kp"]): x["group"] for x in csv.DictReader(source)}
    for group, pool in groups.items():
        eligible = pool.intersection(titles)
        top = sorted(eligible, key=lambda t: (-titles[t][0], t))[:100]
        assert len(top) == 100, group
        found = same = conflict = compared = mismatch = 0
        for t in top:
            kp, imdb = ids.get(t, (None, None))
            flag = overlap.get(kp, "")
            found += kp is not None
            same += flag == "same_item"
            conflict += flag == "different_items"
            show = new[t] if group == "new_tv" else {}
            external = new.get(t) if kind == 0 else show.get("externals", {}).get("imdb")
            if external and imdb:
                compared += 1
                mismatch += external != imdb
            writer.writerow([group, t, titles[t][1], kp, flag, imdb, show.get("id"), external])
        assert same + conflict <= found <= len(top)
        print(group, "pool", len(eligible), "hits", found, "/", len(top), "same/conflict", same, conflict,
              "IMDb compared/mismatch", compared, mismatch)


if __name__ == "__main__":
    with (ROOT / "samples.csv").open("w", encoding="utf8", newline="") as out:
        writer = csv.writer(out)
        writer.writerow(["group", "tmdb", "title", "kp", "overlap", "imdb", "tvmaze", "external_imdb"])
        groups = defaultdict(set)
        movie_imdb = movies(groups)
        report(0, groups, catalog("movie"), movie_imdb, writer)
        del movie_imdb
        groups = defaultdict(set)
        older = shows(groups)
        tv = catalog("tv_series")
        new = premieres(tv, older)
        groups["new_tv"] = set(new)
        report(1, groups, tv, new, writer)
