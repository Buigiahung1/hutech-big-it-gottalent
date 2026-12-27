"""Train a small QR proposal network, not a scam classifier or Ultralytics checkpoint.

All images and boxes are SYNTHETIC. No real-world claim. Run from workspace:
python -B -u project/training/qr_yolo.py --out qa12/yolo
Requires cv2, numpy, torch. No network, GPU or personal images.
"""
import argparse
import hashlib
import json
import os
import platform
import struct
import sys
import time
from pathlib import Path

import cv2
import numpy as np
import torch
from torch import nn
from torch.nn import functional as F

SEED = 73191
SIDE, GRID = 128, 8
THRESHOLD, NMS = 0.60, 0.35
SPLITS = {"train": 1536, "validation": 256, "test": 320}
EPOCHS = 14
LAYERS = [(1, 6, 3, 2), (6, 10, 3, 2), (10, 16, 3, 2),
          (16, 24, 3, 2), (24, 24, 3, 1), (24, 5, 1, 1)]


def sha(data):
    return hashlib.sha256(data).hexdigest()


def generate(split, count, seed):
    # Unique QR payload per scene, plus independently generated non-QR documents.
    rng = np.random.default_rng(seed)
    ri = lambda a, b: int(rng.integers(a, b))
    encoder = cv2.QRCodeEncoder_create()
    images = np.empty((count, SIDE, SIDE), dtype=np.uint8)
    labels = np.zeros((count, 5, GRID, GRID), np.float32)
    for n in range(count):
        frame = np.full((256, 256), ri(165, 256), dtype=np.uint8)
        for _ in range(ri(3, 12)):
            x, y = ri(0, 248), ri(0, 248)
            cv2.rectangle(frame, (x, y), (x + ri(6, 128), y + ri(2, 40)), ri(0, 230), ri(-1, 3))
        for _ in range(ri(1, 7)):
            cv2.putText(frame, str(ri(100000, 99999999)), (ri(0, 220), ri(10, 255)),
                        cv2.FONT_HERSHEY_SIMPLEX, 0.37, ri(0, 150), 1)
        if n % 4:
            payload = f"DEMO-{split}-{n}-" + str(ri(1, 999999))
            code = encoder.encode(payload)
            if ri(0, 2):
                code = 255 - code
            w, h = ri(36, 149), ri(36, 149)
            h = min(162, max(30, int(0.80 * w + 0.20 * h)))
            qr = cv2.resize(code, (w, h), interpolation=cv2.INTER_NEAREST)
            x, y = ri(0, 257 - w), ri(0, 257 - h)
            frame[y:y+h, x:x+w] = qr
            cx, cy = (x + w/2)/32, (y + h/2)/32
            ix, iy = int(cx), int(cy)
            labels[n, :, iy, ix] = [1, cx-ix-.5, cy-iy-.5, w/128, h/128]
        if ri(0, 2):
            frame = 255 - frame
        img = cv2.resize(frame, (SIDE, SIDE), interpolation=cv2.INTER_AREA)
        if ri(0, 5) == 0:
            img = cv2.GaussianBlur(img, (3, 3), .45)
        images[n] = img
    return images, labels


def make_model():
    modules = []
    for ci, co, k, s in LAYERS:
        modules.append(nn.Conv2d(ci, co, k, s, k//2))
        if k != 1:
            modules.extend([nn.BatchNorm2d(co), nn.ReLU()])
    return nn.Sequential(*modules)


def rect(row, x, y):
    cx, cy = (x+.5+float(row[1]))/GRID, (y+.5+float(row[2]))/GRID
    w, h = np.clip(row[3:5] / 2, .05, .9)
    return [max(0, cx-w/2), max(0, cy-h/2), min(1, cx+w/2), min(1, cy+h/2)]


def iou(a, b):
    def area(box):
        return max(0, box[2]-box[0])*max(0, box[3]-box[1])
    overlap = area([max(a[0], b[0]), max(a[1], b[1]), min(a[2], b[2]), min(a[3], b[3])])
    return overlap / max(1e-7, area(a) + area(b) - overlap)


@torch.no_grad()
def evaluate(net, pairs):
    net.eval()
    data, labels = pairs
    predictions = torch.cat([net(block) for block in data.split(64)]).numpy()
    tp = fp = fn = 0
    for out, y in zip(predictions, labels.numpy()):
        truth = [rect(y[:,j,i], i, j) for j,i in zip(*np.where(y[0] > 0))]
        kept = []
        for pos in np.argsort(-out[0].ravel(), kind="stable"):
            j, i = divmod(int(pos), GRID)
            if out[0,j,i] < np.log(THRESHOLD/(1 - THRESHOLD)):
                break
            b = rect(out[:,j,i], i, j)
            if all(iou(b, other) < NMS for other in kept):
                kept.append(b)
            if len(kept) >= 3:
                break
        good = int(bool(truth) and any(iou(b, truth[0]) >= .5 for b in kept))
        tp += good
        fp += len(kept) - good
        fn += len(truth) - good
    return dict(tp=tp, fp=fp, fn=fn, precision=tp/max(tp+fp,1), recall=tp/max(tp+fn,1),
                f1=2*tp/max(2*tp+fp+fn,1))


@torch.no_grad()
def export(net, out):
    # Fuse batch normalization once, layout: big-endian OIHW floats then biases.
    net.eval()
    fused = []
    blob = bytearray(b"QY01")
    for idx in range(0, len(net), 3):
        conv = net[idx]
        if idx+1 < len(net):
            conv = torch.nn.utils.fusion.fuse_conv_bn_eval(conv, net[idx+1])
        fused.append(conv)
        if idx+1 < len(net):
            fused.append(nn.ReLU())
        for tensor in (conv.weight, conv.bias):
            blob.extend(tensor.numpy().astype(">f4").tobytes())
    model = nn.Sequential(*fused).eval()
    grid = np.arange(SIDE * SIDE, dtype=np.int32)
    sample = ((grid * 37 + (grid // SIDE) * 53) % 256).astype(np.uint8)
    inp = torch.from_numpy(sample).reshape(1,1,SIDE,SIDE).float()/255
    expected = model(inp)
    torch.testing.assert_close(net(inp), expected, atol=1e-4, rtol=1e-4)
    np.savetxt(out/"parity.txt", expected.numpy().reshape(-1))
    dest = Path(__file__).resolve().parents[1]/"zalo-app/src/main/res/raw/qr_yolo.bin"
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.exists() and dest.read_bytes()!=blob:
        raise FileExistsError(f"Preserving existing weights: {dest}")
    dest.write_bytes(blob)
    return dict(bytes=len(blob), sha256=sha(blob), parity=expected.numpy()[0,:,3,4].tolist())


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("--out", type=Path, required=True)
    out=parser.parse_args().out
    out.mkdir(parents=True, exist_ok=True)
    if (out/"manifest.json").exists():
        raise FileExistsError("Select a new run directory; do not overwrite a locked evaluation")
    start=time.monotonic()
    torch.set_num_threads(2)
    torch.set_num_interop_threads(1)
    torch.manual_seed(SEED)
    cv2.setNumThreads(1)
    torch.use_deterministic_algorithms(True)
    run=dict(scope="synthetic QR localization only, no fraud labels or real data",
             seed=SEED, epochs=EPOCHS, layers=LAYERS, threshold=THRESHOLD, nms=NMS, device="cpu",
             command=sys.argv, python=sys.version, platform=platform.platform(), torch=torch.__version__,
             cv2=cv2.__version__, numpy=np.__version__, script_sha256=sha(Path(__file__).read_bytes()),
             splits={})
    print(json.dumps(run))
    tensors={}
    known=set()
    for index,(name,size) in enumerate(SPLITS.items()):
        images, labels=generate(name,size,SEED+index)
        image_ids=set(sha(img.tobytes()) for img in images)
        assert len(image_ids)==size and not known.intersection(image_ids)
        known.update(image_ids)
        run["splits"][name]=dict(n=size, seed=SEED+index, positive=int(labels[:,0].sum()),
                                image_sha256=sha(images.tobytes()), label_sha256=sha(labels.tobytes()))
        np.savez_compressed(out/(name+".npz"), images=images, labels=labels)
        tensors[name]=(torch.from_numpy(images[:,None]).float()/255, torch.from_numpy(labels))
    manifest=json.dumps(run,indent=2)
    (out/"manifest.json").write_text(manifest,encoding="utf8")
    print("locked before training",sha(manifest.encode()),run["splits"])
    net=make_model()
    opt=torch.optim.AdamW(net.parameters(),lr=.003)
    best=-1
    x,y=tensors["train"]
    for epoch in range(EPOCHS):
        net.train()
        losses=[]
        for ids in torch.randperm(len(x)).split(48):
            logits=net(x[ids])
            truth=y[ids]
            obj=truth[:,0]
            conf=logits[:,0]
            error=(torch.sigmoid(conf)-obj).abs()
            loss_obj=(F.binary_cross_entropy_with_logits(conf,obj,reduction="none") *
                      (1+obj*6)*error.square()).sum()/len(ids)
            loss_box=(F.smooth_l1_loss(logits[:,1:],truth[:,1:],reduction="none",beta=.15)
                      * obj[:,None]).sum()/obj.sum().clamp_min(1)
            loss=loss_obj+3*loss_box
            opt.zero_grad(set_to_none=True)
            loss.backward()
            opt.step()
            losses.append(loss.item())
        val=evaluate(net,tensors["validation"])
        print(json.dumps(dict(epoch=epoch+1, loss=float(np.mean(losses)),val=val,elapsed=time.monotonic()-start)))
        if val["f1"]>best:
            best=val["f1"]
            torch.save(net.state_dict(),out/"best.pt")
            chosen=epoch+1
    net.load_state_dict(torch.load(out/"best.pt", map_location="cpu", weights_only=True))
    weights=export(net,out)
    metrics=dict(chosen_epoch=chosen, validation=evaluate(net,tensors["validation"]),
                 synthetic_test=evaluate(net,tensors["test"]),weights=weights,
                 checkpoint_sha256=sha((out/"best.pt").read_bytes()), elapsed_seconds=time.monotonic()-start)
    (out/"results.json").write_text(json.dumps(metrics,indent=2),encoding="utf8")
    print(json.dumps(metrics))


if __name__=="__main__":
    main()
