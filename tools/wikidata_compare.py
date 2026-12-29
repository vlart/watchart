"""Measure incremental IMDb → Kinopoisk candidates without changing the resolver."""
import csv
import gzip
import json
import re
import sqlite3
from collections import Counter, defaultdict

from wikidata import ROOT, load, unique
from wikidata_overlap import movie_records


def pairs(rows):
    result = defaultdict(set)
    for imdb, kp in rows:
        if re.fullmatch(r"tt[0-9]{7,10}", str(imdb)) and re.fullmatch(r"[1-9][0-9]{0,9}", str(kp)):
            result[imdb].add(int(kp))
    return result


def sources():
    with (ROOT / "externalids.json").open() as f:
        yield "externalids", pairs(json.load(f, object_pairs_hook=list))
    with gzip.open(ROOT / "veoveo.json") as f:
        yield "veoveo", pairs((x.get("imdbId"), x.get("kinopoiskId")) for x in json.load(f))
    with gzip.open(ROOT / "kodik.json") as f:
        yield "kodik", pairs((x.get("imdb_id"), x.get("kinopoisk_id")) for x in json.load(f))
    with (ROOT / "PizdatoeDb.json").open() as f:
        yield "PizdatoeDb", pairs((x.get("imdb"), x.get("kp")) for x in json.load(f).values())


def links():
    ids = defaultdict(set)
    with gzip.open(ROOT / "movie_ids_12_28_2026.json.gz") as f:
        valid = {x["id"] for x in map(json.loads, f)}
    for x in movie_records():
        tid = int(x["id"])
        if tid in valid and re.fullmatch(r"tt[0-9]{7,10}", x["imdb_id"]):
            ids[0, tid].add(x["imdb_id"])
    with gzip.open(ROOT / "tv_series_ids_12_28_2026.json.gz") as f:
        valid = {x["id"] for x in map(json.loads, f)}
    tv = load(4983)
    for q, values in load("tv-imdb", r"tt[0-9]{7,10}").items():
        tid = unique(tv.get(q, ()))
        if tid in valid:
            ids[1, tid].update(values)
    return {key: unique(v) for key, v in ids.items() if len(v) == 1}


def compare(base, bridge, mapping):
    used = set(base.values())
    counts = Counter()
    candidates = {}
    for key, imdb in bridge.items():
        options = mapping.get(imdb)
        if not options:
            continue
        kp = unique(options)
        if not kp:
            counts["ambiguous"] += 1
        elif key in base:
            counts["agree" if base[key] == kp else "conflict"] += 1
        elif kp in used:
            counts["reused"] += 1
        else:
            candidates[key] = kp
    freq = Counter(candidates.values())
    extra = {key: kp for key, kp in candidates.items() if freq[kp] == 1}
    counts["duplicate"] = len(candidates) - len(extra)
    return extra, counts


def samples(base, bridge, mapping, extra):
    with (ROOT / "samples.csv").open() as src, (ROOT / "comparison.csv").open("w", newline="") as dest:
        rows = csv.DictReader(src)
        out = csv.DictWriter(dest, rows.fieldnames + ["bridge", "options", "extra", "status"])
        out.writeheader()
        stats = defaultdict(Counter)
        for row in rows:
            group = row["group"]
            key = (int(not group.endswith("movie")), int(row["tmdb"]))
            assert str(base.get(key, "")) == row["kp"]
            imdb = bridge.get(key)
            options = mapping.get(imdb, set())
            if key in base:
                status = "existing"
            elif key in extra:
                status = "candidate"
            elif not imdb:
                status = "no_imdb"
            else:
                status = "excluded" if options else "no_kp"
            stats[group][status] += 1
            out.writerow(dict(row, bridge=imdb, options=sorted(options), extra=extra.get(key), status=status))
    for group, counts in stats.items():
        assert sum(counts.values()) == 100
        print(group, dict(counts))


if __name__ == "__main__":
    assert compare({1: 7}, {1: "a", 2: "b", 3: "c", 4: "d", 5: "e", 6: "f"},
                   {"a": {8}, "b": {7}, "c": {9, 10}, "d": {11}, "e": {11}, "f": {12}})[0] == {6: 12}
    db = sqlite3.connect(f"file:{ROOT}/watchart-imdb.db?mode=ro", uri=True)
    base = {(k, t): p for k, t, p in db.execute("SELECT kind,tmdb,kp FROM ids")}
    bridge = links()
    print("bridge", Counter(k for k, _ in bridge))
    kp = load(2603)
    control = pairs((unique(v), unique(kp.get(q, ())))
                    for q, v in load("imdb", r"tt[0-9]{7,10}").items())
    wd, _ = compare(base, bridge, control)
    print("Wikidata via IMDb", Counter(k for k, _ in wd))
    merged = defaultdict(set)
    votes = Counter()
    for name, data in sources():
        extra, counts = compare(base, bridge, data)
        print(name, len(data), counts, "new", len(extra))
        for imdb, values in data.items():
            merged[imdb].update(values)
            if len(values) == 1:
                votes[imdb, unique(values)] += 1
    extra, counts = compare(base, bridge, merged)
    print("combined", len(merged), counts, "new", Counter(k for k, _ in extra))
    assert not (set(extra) & base.keys()) and not (set(extra.values()) & set(base.values()))
    print("also in control", sum(wd.get(key) == p for key, p in extra.items()),
          "file support", Counter(votes[bridge[key], p] for key, p in extra.items()))
    with (ROOT / "candidates.csv").open("w", newline="") as f:
        writer = csv.writer(f)
        writer.writerow(["kind", "tmdb", "imdb", "kp", "support", "wikidata_via_imdb"])
        for key, p in sorted(extra.items()):
            writer.writerow([*key, bridge[key], p, votes[bridge[key], p], wd.get(key)])
    # TVmaze title joins are provisional and only used for the sample.
    with (ROOT / "samples.csv").open() as f:
        for row in csv.DictReader(f):
            if row["group"] == "new_tv" and row["external_imdb"]:
                key = (1, int(row["tmdb"]))
                if key in bridge and bridge[key] != row["external_imdb"]:
                    del bridge[key]
                else:
                    bridge[key] = row["external_imdb"]
    sample_extra, _ = compare(base, bridge, merged)
    samples(base, bridge, merged, sample_extra)
    wd_sample, _ = compare(base, bridge, control)
    with (ROOT / "samples.csv").open() as f:
        print("control hits", Counter(r["group"] for r in csv.DictReader(f)
                                      if (int(not r["group"].endswith("movie")), int(r["tmdb"])) in wd_sample))
