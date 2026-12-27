"""CPU research only. No crawling, no test scoring, no Android deployment."""
import csv
import hashlib
import io
import json
import platform
import re
import subprocess
import sys
import time
import unicodedata
import zipfile
from collections import Counter, defaultdict
from pathlib import Path
from urllib.parse import urlsplit

import joblib
import numpy as np
from lightgbm import LGBMClassifier
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.svm import LinearSVC
from threadpoolctl import threadpool_limits
from validate_sms_candidate import measure

SEED = 20261226
SOURCES = [
    ("sms_spam", "228/sms+spam+collection", "1587ea43e58e82b14ff1f5425c88e17f8496bfcdb67a583dbff9eefaf9963ce3"),
    ("url_phishing", "967/phiusiil+phishing+url+dataset", "0a639fd03aea6308c5b1c10c92aa23c2ce1505447a9137271865cd0badc9a59a"),
]


def digest(data):
    return hashlib.sha256(data).hexdigest()


def rows(z, index):
    if index == 0:
        for line in io.TextIOWrapper(z.open("SMSSpamCollection"), encoding="utf8"):
            label, text = line.split("\t", 1)
            yield text, {"ham": 0, "spam": 1}[label]
    else:
        data = io.TextIOWrapper(z.open("PhiUSIIL_Phishing_URL_Dataset.csv"), encoding="utf-8-sig")
        for row in csv.DictReader(data):
            yield row["URL"], {"0": 1, "1": 0}[row["label"]]


def sanitize(text, index):
    text = unicodedata.normalize("NFKC", text).casefold()
    if index:
        # No query, path, fragment, port or user info. One representative per domain group.
        try:
            host = urlsplit(text).hostname
        except ValueError:
            return "", ""
        if not host:
            return "", ""
        host = re.sub(r"\d+", "#", host.strip(".").removeprefix("www."))
        return host, ".".join(host.split(".")[-2:])
    text = re.sub(r"\S+@\S+|(?:https?://|www\.)\S+", " link ", text)
    text = re.sub(r"\d+", " num ", text)
    text = " ".join(re.findall(r"\w+", text))
    return text, text


def prepare_fold(z, index):
    counts, groups = Counter(), {}
    for raw, label in rows(z, index):
        counts[label] += 1
        text, group = sanitize(raw, index)
        if not group:
            continue
        if group in groups and groups[group][1] != label:
            groups[group] = ("", -1)
        else:
            groups.setdefault(group, (text, label))
    # Fixed CPU budget. Sort by group hash, not source order or label.
    ordered = sorted(groups, key=lambda g: digest(f"{SEED}:{g}".encode()))
    kept, buckets = [], defaultdict(list)
    for group in ordered:
        text, label = groups[group]
        if label < 0:
            continue
        grams = frozenset(text[i:i+3] for i in range(len(text)-2)) or {text}
        prefix = sorted(grams)[:len(grams) - (4*len(grams)+4)//5 + 1]
        if any(5*len(grams & other) >= 4*len(grams | other)
               for k in prefix for other in buckets[k]):
            continue
        for k in prefix:
            buckets[k].append(grams)
        kept.append((text, label, digest(group.encode())))
        if len(kept) == 12000:
            break
    return counts, kept


def run(index, root, out):
    name, slug, expected = SOURCES[index]
    data = (root / f"uci{index}.zip").read_bytes()
    if digest(data) != expected:
        raise ValueError("Unexpected archive")
    counts, kept = prepare_fold(zipfile.ZipFile(io.BytesIO(data)), index)
    print(name, counts, len(kept), flush=True)
    n = len(kept)
    stop = n*4//5
    manifest = dict(source="https://archive.ics.uci.edu/static/public/"+slug+".zip",
                    license="CC BY 4.0", sha256=expected, raw=counts, seed=SEED,
                    groups=[r[2] for r in kept], test_start=stop,
                    locked_test_sha256=digest(json.dumps(kept[stop:]).encode()),
                    dev=Counter(r[1] for r in kept[:stop]), locked=Counter(r[1] for r in kept[stop:]))
    (out / (name+".json")).write_text(json.dumps(manifest))
    x, y, _ = map(np.asarray, zip(*kept[:stop]))
    results = []
    for part in (2, 3):
        end = n*part//5
        val = slice(end, n*(part+1)//5)
        vec = TfidfVectorizer(analyzer="char", ngram_range=(3, 5), min_df=2,
                              max_features=12000, sublinear_tf=True)
        train = vec.fit_transform(x[:end])
        valid = vec.transform(x[val])
        known = valid.getnnz(axis=1) > 0
        for family in ("lr", "svm", "lgbm"):
            for param in (1, 2):
                model = {
                    "lr": LogisticRegression(C=param, max_iter=500, random_state=SEED),
                    "svm": LinearSVC(C=param, random_state=SEED),
                    "lgbm": LGBMClassifier(n_estimators=40*param, num_leaves=15,
                                          random_state=SEED, n_jobs=2, verbosity=-1),
                }[family]
                start = time.perf_counter()
                model.fit(train, y[:end])
                elapsed = time.perf_counter()-start
                scores = (model.predict_proba(valid)[:, 1] - .5 if family == "lgbm"
                          else model.decision_function(valid))
                path = out / f"{name}-{part}-{family}-{param}.joblib"
                joblib.dump((vec, model), path, compress=3)
                for threshold in (-.2, -.1, 0., .1, .2):
                    row = dict(fold=part, train=end, family=family, param=param,
                               threshold=threshold, seconds=elapsed, weights=digest(path.read_bytes()),
                               **measure(y[val], scores, known, threshold))
                    results.append(row)
                print(path.name, elapsed, flush=True)
    (out / (name+"-validation.json")).write_text(json.dumps(results, indent=2))
    for family in ("lr", "svm", "lgbm"):
        options = defaultdict(list)
        for row in results:
            if row["family"] == family:
                options[row["param"], row["threshold"]].append(row)
        def rank(pair):
            values = options[pair]
            return max(r["fpr"] for r in values) <= .03, sum(r["f1"] for r in values)
        print(name, family, options[max(options, key=rank)], flush=True)


if __name__ == "__main__":
    root, out = map(Path, sys.argv[1:])
    out.mkdir()
    print(platform.platform(), sys.version, SEED, digest(Path(__file__).read_bytes()), flush=True)
    (out/"requirements.txt").write_bytes(subprocess.check_output([sys.executable, "-m", "pip", "freeze"]))
    with threadpool_limits(limits=2):
        for index in range(2):
            run(index, root, out)
