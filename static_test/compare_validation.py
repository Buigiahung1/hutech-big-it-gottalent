"""Local trusted joblib files only. Historical validation can overlap ZIP training."""
import hashlib
import json
from pathlib import Path
import sys
import joblib
import pandas as pd

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "training"))
from sms_preprocessing import prepare
from validate_sms_candidate import measure

validation, old, candidate = map(Path, sys.argv[1:])
if validation.name != "validation.csv":
    raise ValueError("Expected historical validation only")
data = pd.read_csv(validation)
texts = data.text.map(prepare)
for path, threshold in [(old, -.15), (candidate, -.10)]:
    model = joblib.load(path)
    known = model[0].transform(texts).getnnz(axis=1) > 0
    print(json.dumps(dict(model=path.name, sha256=hashlib.sha256(path.read_bytes()).hexdigest(),
                          threshold=threshold, **measure(data.label, model.decision_function(texts),
                                                         known, threshold))))
