"""Reproduce masked-input threshold selection and exploratory SMS evaluation."""
import argparse
import hashlib
import json
from pathlib import Path
import sys

import pandas as pd
import joblib
from sklearn.metrics import confusion_matrix, f1_score
from sklearn.model_selection import StratifiedGroupKFold

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "training"))
from train_sms_experiment import key, make_model
from sms_preprocessing import prepare, REVIEW_THRESHOLD

def measure(y, scores, threshold):
    predicted = scores >= threshold
    tn, fp, fn, tp = confusion_matrix(y, predicted, labels=[0, 1]).ravel().tolist()
    return {"n":len(y),"tp":tp,"fp":fp,"fn":fn,"tn":tn,
            "recall":tp/(tp+fn),"fpr":fp/(fp+tn),"f1":float(f1_score(y,predicted))}

def digest(path): return hashlib.sha256(Path(path).read_bytes()).hexdigest()

def main():
    ap=argparse.ArgumentParser();ap.add_argument("--train", required=True);ap.add_argument("--test", required=True);args=ap.parse_args()
    manifest = json.loads((ROOT / "models" / "sms-original" / "model_metrics.json").read_text(encoding="utf-8"))
    if digest(args.train)!=manifest["train_sha256"] or digest(args.test)!=manifest["test_sha256"]:
        raise ValueError("Dataset hashes do not match the original experiment")
    train=pd.read_csv(args.train,encoding="utf-8-sig"); groups=train.message.map(key)
    indices, validation=next(StratifiedGroupKFold(n_splits=5,shuffle=True,random_state=42).split(train.message,train.label,groups=groups))
    model=make_model("linear_svm_balanced");model.fit(train.message.iloc[indices],train.label.iloc[indices])
    scores=model.decision_function(train.message.iloc[validation].map(prepare)); y=train.label.iloc[validation]
    candidates=[-0.30,-0.20,-0.15,-0.10,-0.05,0.0,0.05,0.10,0.15,0.20]
    rows={str(t):measure(y,scores,t) for t in candidates}
    chosen=max(candidates,key=lambda t:(rows[str(t)]["f1"],-rows[str(t)]["fpr"]))
    if chosen != REVIEW_THRESHOLD: raise ValueError("Threshold does not match runtime")
    test=pd.read_csv(args.test,encoding="utf-8-sig");test=test.loc[~test.message.map(key).isin(set(groups))]
    original=joblib.load(ROOT / "models" / "sms-original" / "sms_model.joblib")
    scores=original.decision_function(test.message.map(prepare)); y=test.label
    print(json.dumps({"validation":rows,"selected_threshold":chosen,
        "test_exploratory_after_excluding_exact_overlap":{str(t):measure(y,scores,t) for t in (0.0,chosen)},
        "warning":"Previously viewed test; near-duplicate overlap and project provenance remain unknown."},ensure_ascii=False,indent=2))

if __name__=="__main__":main()
