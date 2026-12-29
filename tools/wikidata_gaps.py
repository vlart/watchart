"""Diagnose gaps in the frozen samples, keeping title-only matches separate."""
import csv
import gzip
import json
import re
import statistics
from collections import Counter, defaultdict

from wikidata import ROOT, load
from wikidata_overlap import movie_records

GROUPS = ("new_movie", "new_tv", "shows", "Talk Show", "Reality")


def metadata():
    with (ROOT / "comparison.csv").open() as f:
        rows = [r for r in csv.DictReader(f) if r["group"] in GROUPS]
    wanted = {int(r["tmdb"]) for r in rows if r["group"] == "new_movie"}
    movies = {int(x["id"]): x for x in movie_records() if int(x["id"]) in wanted}
    with gzip.open(ROOT / "tv-details.json.gz") as f:
        tv = {x["id"]: x for x in json.load(f)}
    kp = load(2603)
    items = defaultdict(set)
    for kind, prop in enumerate((4947, 4983)):
        for qid, ids in load(prop).items():
            for tid in ids:
                items[kind, tid].add(qid)
    imdb = defaultdict(set)
    missing = sorted({r["bridge"] for r in rows if not r["kp"] and r["bridge"]
                      and (int(r["group"] != "new_movie"), int(r["tmdb"])) not in items})
    query = """SELECT ?item ?id ?kp ?movie ?tv WHERE { VALUES ?id { %s }
        ?item wdt:P345 ?id . OPTIONAL { ?item wdt:P2603 ?kp }
        OPTIONAL { ?item wdt:P4947 ?movie } OPTIONAL { ?item wdt:P4983 ?tv } }"""
    (ROOT / "missing-imdb.rq").write_text(query % " ".join(map(json.dumps, missing)))
    response = ROOT / "missing-imdb.json"
    if not response.exists():
        raise SystemExit("Run missing-imdb.rq on WDQS and save missing-imdb.json, then rerun.")
    for x in json.loads(response.read_text())["results"]["bindings"]:
        imdb[x["id"]["value"]].add(int(x["item"]["value"].split("/Q")[-1]))
    ranks = Counter()
    for row in rows:
        kind = int(row["group"] != "new_movie")
        tid = int(row["tmdb"])
        ranks[row["group"]] += 1
        x = (tv if kind else movies).get(tid, {})
        qids = items[kind, tid]
        method = "tmdb" if qids else "imdb"
        if not qids:
            qids = imdb[row["bridge"]]
        status = "hit" if row["kp"] else "unknown"
        if not row["kp"] and qids:
            status = "kp_present" if any(kp.get(q) for q in qids) else "missing_kp"
        yield dict(group=row["group"], rank=ranks[row["group"]], tmdb=tid, title=row["title"],
                   imdb=row["bridge"], status=status, via=method if qids else "",
                   qids=" ".join(f"Q{q}" for q in sorted(qids)), name=x.get("name") or x.get("title"),
                   lang=x.get("original_language"), date=x.get("release_date") or x.get("first_air_date"),
                   rating=x.get("vote_average"), votes=x.get("vote_count"), runtime=x.get("runtime"))


def queries(rows):
    labels = set()
    for r in rows:
        if r["status"] != "unknown":
            continue
        title = r["title"]
        lang = r["lang"] or ("ru" if re.search("[а-яА-Я]", title) else "en")
        for code in {lang, "en", "zh" if lang in ("cn", "zh") else lang}:
            if re.fullmatch("[a-z]{2}", code):
                labels.add(json.dumps(title, ensure_ascii=False) + "@" + code)
        if r["name"]:
            labels.add(json.dumps(r["name"], ensure_ascii=False) + "@en")
    labels = sorted(labels)
    for i in range(0, len(labels), 30):
        query = """SELECT DISTINCT ?label ?item ?type ?date ?kp ?imdb WHERE {
          VALUES ?label { %s }
          ?item rdfs:label ?label ; wdt:P31 ?type .
          OPTIONAL { ?item wdt:P577 ?date }
          OPTIONAL { ?item wdt:P2603 ?kp }
          OPTIONAL { ?item wdt:P345 ?imdb }
        }""" % " ".join(labels[i:i+30])
        (ROOT / f"labels-{i//30}.rq").write_text(query)


if __name__ == "__main__":
    rows = list(metadata())
    # Manual checks of the December sample. Titles alone are not resolver keys.
    checks = {("new_movie", 1620334): 15842254, ("new_movie", 1145110): 11128050,
              ("new_movie", 1148365): 6601550, ("new_movie", 1137888): 6750358,
              ("new_movie", 656908): 1283387, ("new_tv", 335981): 15174966,
              ("new_tv", 340566): 15331241, ("new_tv", 337087): 5260326,
              ("new_tv", 316083): 13829071, ("new_tv", 329802): 14336912,
              ("shows", 82873): 14872828, ("Talk Show", 82873): 14872828}
    possible = {340566: "Q142392580", 337087: "Q142394178", 316083: "Q142394130",
                329802: "Q141284170", 302118: "Q142392736", 65270: "Q12593921",
                63942: "Q27952906", 219783: "Q116624016"}
    for r in rows:
        r["possible_qid"] = possible.get(r["tmdb"]) if r["group"] != "new_movie" else None
        r["manual_kp"] = checks.get((r["group"], r["tmdb"]))
        assert not r["manual_kp"] or r["status"] != "hit"
    with (ROOT / "gaps.csv").open("w", newline="") as f:
        writer = csv.DictWriter(f, rows[0].keys())
        writer.writeheader()
        writer.writerows(rows)
    queries(rows)
    for group in GROUPS:
        subset = [r for r in rows if r["group"] == group]
        assert len(subset) == 100
        print(group, Counter((r["status"], r["via"]) for r in subset))
        print("top 10 misses", sum(r["status"] != "hit" for r in subset[:10]))
        for hit in (False, True):
            ratings = [float(r["rating"]) for r in subset if (r["status"] == "hit") == hit
                       and r["votes"] and float(r["votes"]) >= 10]
            if ratings:
                print(hit, len(ratings), statistics.median(ratings), sum(v >= 7 for v in ratings))
