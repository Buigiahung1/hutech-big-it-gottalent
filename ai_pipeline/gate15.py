"""Re-evaluate frozen QA24 URL and QA21 detector on development only."""

import numpy as np
import onnxruntime as ort
from ai_edge_litert.interpreter import Interpreter
from common import read, write, check_file
from refine import BASE, mt
import transfer as t
from pathlib import Path

out = Path("qa25")
val = read(
    check_file(
        BASE / "validation.json",
        "7504da4d2b97b8aaa43606e68c2162d984b0624768d19b718ca5869626de7ccb",
    )
)
x, y = t.tensors([r for r in val if r["kind"] == "url"])
s = ort.InferenceSession(
    str(
        check_file(
            Path("qa24/url_host.onnx"),
            "f059299617cc32af7f44dfd033409821ed1683c85412f16d52d7c7e8f2b641a9",
        )
    ),
    providers=["CPUExecutionProvider"],
)
z = np.array([s.run(None, {"ids": r[None]})[0][0] for r in x.numpy()], dtype=float)
scores = 1 / (1 + np.exp(-z))
curve = [
    dict(threshold=i / 10000, **mt.measure("sms", scores - i / 10000, y.numpy()))
    for i in range(3500, 10001)
]
best = max(
    (r for r in curve if r["fpr"] < 0.03),
    key=lambda r: (r["f1"], r["recall"], -r["fpr"]),
)
print(best, curve[4500])
write(
    out / "url.json", dict(selected=best, examples=[curve[i] for i in (0, 4500, 5500)])
)
images, labels = mt.dataset(
    [r for r in val if r["kind"] == "qr"], "validation", ["qr"]
)["qr"]


def predict(path):
    m = Interpreter(model_path=str(path), num_threads=1)
    m.allocate_tensors()
    (i,) = m.get_input_details()
    (o,) = m.get_output_details()
    a, b = i["quantization"]
    c, d = o["quantization"]
    pred = []
    for im in images.numpy():
        v = im[..., None]
        if a:
            v = np.clip(np.rint(v / a) + b, -128, 127).astype(np.int8)
        m.set_tensor(i["index"], v)
        m.invoke()
        v = m.get_tensor(o["index"])[0].astype(float)
        pred.append((v - d) * c if c else v)
    return np.stack(pred).transpose(0, 3, 1, 2)


p = predict(
    check_file(
        t.OLD / "qr_yolo.tflite",
        "e507b35495cdeaf7e69264398a12e36486f1a11854cb0012bc07c49393c6e7c1",
    )
)
h = predict(Path("qa24/qr_yolo.tflite"))
ref = mt.load_qr(t.OLD / "best.pt")(images).detach().numpy()
report = {"max_fp16_delta": float(np.max(abs(h - ref)))}
f = p.copy()
for row in f:
    for j, i in np.ndindex(8, 8):
        l, u, r, b = mt.qr.rect(row[:, j, i], i, j)
        if b <= u or not 0.75 <= (r - l) / (b - u) <= 1.35:
            row[0, j, i] = -100
for name, v, c in [
    ("half55", h, 0.55),
    ("float55", ref, 0.55),
    ("int55", p, 0.55),
    ("int65", p, 0.65),
    ("square65", f, 0.65),
]:
    report[name] = mt.qr_metrics(v, labels.numpy(), c)
    print(name, report[name]["fp"], report[name]["detections"])
write(out / "qr.json", report)
