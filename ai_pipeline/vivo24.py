"""Fixed validation experiment; never reads Golden labels or promotes a release."""

import math
from pathlib import Path
import numpy as np
import torch
import onnxruntime as ort
from ai_edge_litert.interpreter import Interpreter
from common import ROOT, read, write, sha, check_file
import transfer as t
from refine import BASE, mt


def run(out):
    torch.set_num_threads(2)
    torch.manual_seed(t.SEED)
    torch.use_deterministic_algorithms(True)
    t.verify_seals(ROOT)
    t.prior_batches(t.DATA / "history/batches", t.G)
    a = read(
        check_file(
            BASE / "train.json",
            "2ff672ce7ab991c5e860aba36719ce7672c1713f03dc42959c27801b11b78307",
        )
    )
    b = read(
        check_file(
            BASE / "validation.json",
            "7504da4d2b97b8aaa43606e68c2162d984b0624768d19b718ca5869626de7ccb",
        )
    )
    t.rc.require_real(a + b)
    t.G.disjoint(a, b, t.G.golden(t.DATA / "golden_test"))
    x, y = t.tensors([r for r in a if r["kind"] == "url"])
    vx, vy = t.tensors([r for r in b if r["kind"] == "url"])
    if set(map(tuple, x.tolist())) & set(map(tuple, vx.tolist())):
        raise ValueError("host overlap")
    net = mt.load_sms(ROOT / "models/backup_v1/sms_transformer.bin")
    ck = check_file(
        ROOT / "runs/20261226T162924020532Z/url-only.pt",
        "6d3dede8f8f7801ed83e478aa23efca861576783c6a210e6df6f75bb06be1549",
    )
    net.load_state_dict(torch.load(ck, weights_only=True, map_location="cpu"))

    def scores(z):
        return {
            str(c): mt.measure("sms", z - math.log(c / (1 - c)), vy.numpy())
            for c in (0.35, 0.5)
        }

    report = dict(
        before=scores(net.eval()(vx).detach().numpy()), loss=[], seed=t.SEED, lr=3e-5
    )
    opt = torch.optim.AdamW(net.parameters(), lr=3e-5)
    for _ in range(3):
        net.train()
        losses = []
        for batch in torch.randperm(len(x)).split(48):
            opt.zero_grad()
            loss = mt.objective("sms", net(x[batch]), y[batch])
            loss.backward()
            torch.nn.utils.clip_grad_norm_(net.parameters(), 1, error_if_nonfinite=True)
            opt.step()
            losses.append(loss.item())
        report["loss"].append(float(np.mean(losses)))
    torch.save(net.state_dict(), out / "url-only.pt")
    net.eval()
    report["after"] = scores(net(vx).detach().numpy())
    path = out / "url_host.onnx"
    torch.onnx.export(
        net,
        vx[:1],
        path,
        opset_version=17,
        dynamo=False,
        input_names=["ids"],
        output_names=["logit"],
    )
    session = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
    z = np.array([session.run(None, {"ids": row[None]})[0][0] for row in vx.numpy()])
    np.testing.assert_allclose(z, net(vx).detach().numpy(), atol=1e-5)
    report["onnx"] = scores(z)
    write(out / "url.json", report)
    qr = mt.load_qr(
        check_file(
            t.OLD / "best.pt",
            "db398f5ecaa7dc09dad065a9b4daef6acaa2c7455493917f9ad0921bbd9fca08",
        )
    )
    images, labels = mt.dataset(
        [r for r in b if r["kind"] == "qr"], "validation", ["qr"]
    )["qr"]
    target = out / "qr_yolo.tflite"
    with torch.no_grad():
        t.export._tflite(qr, torch.zeros(1, 1, 128, 128), target, half=True)
        ref = qr(images).numpy()
    lite = Interpreter(model_path=str(target), num_threads=1)
    lite.allocate_tensors()
    pred = []
    for im in images.numpy():
        lite.set_tensor(lite.get_input_details()[0]["index"], im[..., None])
        lite.invoke()
        pred.append(lite.get_tensor(lite.get_output_details()[0]["index"])[0])
    p = np.stack(pred).transpose(0, 3, 1, 2)
    np.testing.assert_allclose(p, ref, atol=0.05)
    write(
        out / "qr.json",
        {
            k: mt.qr_metrics(v, labels.numpy(), 0.55)
            for k, v in [("float", ref), ("half", p)]
        },
    )
    write(
        out / "hashes.json",
        {"parent_sha256": sha(ck), **{f.name: sha(f) for f in (path, target, out / "url-only.pt", out / "url.json", out / "qr.json")}},
    )


if __name__ == "__main__":
    import sys

    run(Path(sys.argv[1]))
