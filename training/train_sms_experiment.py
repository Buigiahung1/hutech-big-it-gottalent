#!/usr/bin/env python3
"""Train SMS baselines; do not open URLs or send messages to any service."""
import argparse
import hashlib
import json
import platform
import re
import unicodedata
from pathlib import Path

import joblib
import numpy as np
import pandas as pd
import sklearn
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import confusion_matrix, f1_score, precision_score, recall_score
from sklearn.model_selection import StratifiedGroupKFold
from sklearn.pipeline import make_pipeline
from sklearn.svm import LinearSVC


def key(text):
    return re.sub(r"\s+", " ", unicodedata.normalize("NFKC", str(text)).strip().casefold())


def metrics(y, pred):
    tn, fp, fn, tp = confusion_matrix(y, pred, labels=[0, 1]).ravel().tolist()
    return {"n": len(y), "tp": tp, "fp": fp, "fn": fn, "tn": tn,
            "precision": precision_score(y, pred, zero_division=0),
            "recall": recall_score(y, pred, zero_division=0),
            "f1": f1_score(y, pred, zero_division=0),
            "fpr": fp / (fp + tn) if fp + tn else None}


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def make_model(which):
    vec = TfidfVectorizer(analyzer="char", ngram_range=(3, 5), min_df=2, sublinear_tf=True,
                          lowercase=True, strip_accents=None, dtype=np.float64)
    if which == "logreg":
        clf = LogisticRegression(C=1.0, max_iter=1200, random_state=42)
    elif which == "logreg_balanced":
        clf = LogisticRegression(C=1.0, max_iter=1200, class_weight="balanced", random_state=42)
    elif which == "linear_svm":
        clf = LinearSVC(C=1.0, random_state=42)
    elif which == "linear_svm_balanced":
        clf = LinearSVC(C=1.0, class_weight="balanced", random_state=42)
    else:
        raise ValueError(which)
    return make_pipeline(vec, clf)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--train", required=True)
    parser.add_argument("--test", required=True)
    parser.add_argument("--out", required=True)
    args = parser.parse_args()
    out = Path(args.out); out.mkdir(parents=True, exist_ok=True)
    train = pd.read_csv(args.train, encoding="utf-8-sig")
    test = pd.read_csv(args.test, encoding="utf-8-sig")
    for df in (train, test):
        if not {"message", "label"}.issubset(df.columns) or df.message.isna().any():
            raise ValueError("Expected non-empty message and label columns")
        if not set(df.label.unique()).issubset({0, 1}):
            raise ValueError("Expected binary labels 0 and 1")
    keys = train.message.map(key)
    if (train.assign(k=keys).groupby("k").label.nunique() > 1).any():
        raise ValueError("Conflicting labels for normalized duplicate messages")
    split = StratifiedGroupKFold(n_splits=5, shuffle=True, random_state=42)
    idx_train, idx_val = next(split.split(train.message, train.label, groups=keys))
    assert set(keys.iloc[idx_train]).isdisjoint(set(keys.iloc[idx_val]))
    results = {}
    for name in ("logreg", "logreg_balanced", "linear_svm", "linear_svm_balanced"):
        model = make_model(name)
        model.fit(train.message.iloc[idx_train], train.label.iloc[idx_train])
        results[name] = metrics(train.label.iloc[idx_val], model.predict(train.message.iloc[idx_val]))
        print(name, json.dumps(results[name], ensure_ascii=False), flush=True)
    selected = max(results, key=lambda n: (results[n]["f1"], results[n]["recall"], -results[n]["fpr"]))
    model = make_model(selected)
    model.fit(train.message, train.label)
    joblib.dump(model, out / "sms_model.joblib", compress=3)
    test_keys = test.message.map(key)
    overlap = test_keys.isin(set(keys))
    heldout = test.loc[~overlap]
    summary = {"dataset": "trannguyenthaituan/vietnamese_sms_dataset", "dataset_revision": "a90e2bd7e8df2376939658075ba8094dcee488ad", "license": "CC BY 4.0", "train_sha256":sha(args.train), "test_sha256":sha(args.test),
        "python":platform.python_version(), "sklearn":sklearn.__version__, "numpy":np.__version__, "pandas":pd.__version__,
        "selection": "Highest F1 on one StratifiedGroupKFold validation fold; recall and lower FPR break ties; no threshold tuning", "seed":42,
        "train_rows":len(train), "validation_train_rows":len(idx_train), "validation_rows":len(idx_val), "validation_grouping":"NFKC, casefold, whitespace-normalized exact text; near-duplicates not grouped",
        "validation":results, "selected":selected, "test_exact_overlap_rows_excluded":int(overlap.sum()),
        "test_all":metrics(test.label, model.predict(test.message)),
        "test_without_exact_train_overlap":metrics(heldout.label, model.predict(heldout.message)),
        "limitations":["Spam and scam share one positive label", "Test without exact overlap can still contain near-duplicates", "No independent Zalo evaluation", "No Android integration", "Potential prior use by project unverified"]}
    (out / "metrics.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    print('SELECTED',selected,flush=True)
    print('TEST_CLEAN',json.dumps(summary['test_without_exact_train_overlap']),flush=True)


if __name__ == "__main__":
    main()
