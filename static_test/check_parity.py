import base64
import subprocess
import sys
from pathlib import Path
import joblib
import numpy as np
import pandas as pd
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "training"))
from sms_preprocessing import prepare

model_path, asset_path, csv_path, classes = sys.argv[1:]
model = joblib.load(model_path)
data = pd.read_csv(csv_path)
column = "message" if "message" in data.columns else "text"
texts = data[column].fillna("").astype(str).tolist() + ["không gửi mã OTP", "mã 123456", "Đừng gửi mã", "  a\n\nb  ", "✉️ tiếng Việt", "i İ ı ß Σ", "😀"]
encoded = "".join(base64.b64encode(s.encode()).decode()+"\n" for s in texts)
result = subprocess.run(["java", "-cp", classes, "SmsModelCli", asset_path], input=encoded, text=True, capture_output=True, check=True)
print(result.stderr.strip())
java_scores = np.array([float(x) for x in result.stdout.splitlines()])
prepared = [prepare(x) for x in texts]
python_scores = model.decision_function(prepared)
nonempty = np.asarray(model[0].transform(prepared).getnnz(axis=1) > 0)
if not np.array_equal(np.isnan(java_scores), ~nonempty): raise SystemExit("No-feature behavior mismatch")
delta = np.abs(python_scores[nonempty]-java_scores[nonempty])
print(f"compared={len(texts)} no_feature={np.count_nonzero(~nonempty)} max_abs_difference={delta.max():.12g} mismatched_decisions={np.count_nonzero((java_scores[nonempty]>=-0.15)!=(python_scores[nonempty]>=-0.15))}")
if not np.all(np.isfinite(delta)) or delta.max() > 1e-9 or not np.array_equal(
    java_scores[nonempty] >= -0.15, python_scores[nonempty] >= -0.15
):
    raise SystemExit("Parity failed")
