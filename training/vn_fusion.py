"""Validation-only score fusion experiment. Not the Android decision engine."""
import json
import sys
import time
from pathlib import Path
import joblib
import numpy as np
import pandas as pd
from offline_benchmark import (SEED, digest, TfidfVectorizer, LogisticRegression,
                               LinearSVC, LGBMClassifier, measure, threadpool_limits)
from sms_preprocessing import prepare

root, out = map(Path, sys.argv[1:])
out.mkdir()
train, val = [pd.read_csv(root / name) for name in ("train.csv", "validation.csv")]
print(SEED, digest(Path(__file__).read_bytes()), flush=True)
for name in ("train.csv", "validation.csv"):
    print(name, digest((root/name).read_bytes()))
if set(train.group_id) & set(val.group_id):
    raise ValueError("Group leakage")
x, v = [df.text.map(prepare) for df in (train, val)]
if set(x.str.casefold()) & set(v.str.casefold()):
    raise ValueError("Masked overlap")
vec = TfidfVectorizer(analyzer="char", ngram_range=(3, 5), sublinear_tf=True, min_df=2)
a, b = vec.fit_transform(x), vec.transform(v)
known = b.getnnz(axis=1) > 0
scores = {}
with threadpool_limits(limits=2):
    for name, model in [
        ("lr", LogisticRegression(C=2, class_weight="balanced", random_state=SEED)),
        ("svm", LinearSVC(C=1, class_weight="balanced", random_state=SEED)),
        ("lgbm", LGBMClassifier(n_estimators=80, n_jobs=2, verbosity=-1, random_state=SEED)),
    ]:
        start = time.perf_counter()
        model.fit(a, train.label)
        seconds = time.perf_counter()-start
        scores[name] = (1/(1+np.exp(-model.decision_function(b))) if name == "svm"
                        else model.predict_proba(b)[:, 1])
        path = out / (name+".joblib")
        joblib.dump((vec, model), path, compress=3)
        print(name, seconds, digest(path.read_bytes()), flush=True)
results = []
for i in range(5):
    for j in range(5-i):
        weights = [i/4, j/4, (4-i-j)/4]
        fused = np.average(list(scores.values()), axis=0, weights=weights)
        for threshold in (.35, .4, .45, .5, .55, .6, .65):
            results.append(dict(weights=dict(zip(scores, weights)), threshold=threshold,
                                **measure(val.label, fused, known, threshold)))
(out/"grid.json").write_text(json.dumps(results, indent=2))
for family in [*scores, "fusion"]:
    options = [r for r in results if (r["weights"].get(family)==1 if family in scores
                                      else max(r["weights"].values())<1)]
    print(family, max(options, key=lambda r: (r["fpr"]<=.03, r["f1"], -r["fp"])))
