"""Warm-start the two UTH networks. Only run_all controls splits and publication.

Training never opens a holdout. The reporting step scores frozen, deployable
files, not just their floating-point training counterparts. No URL classifier
is inferred from the SMS spam labels or the presence of a QR code.
"""

from __future__ import annotations

import copy
import csv
import hashlib
import json
import math
from pathlib import Path
import platform
import re
import struct
import sys
import time

import cv2
import numpy as np
import torch
from torch.nn import functional as F

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "training"))
import qr_yolo as qr
import sms_transformer as sms
import export_models

SEED = 42017
BATCH = 48
EPOCHS = 3
LR = {"sms": 2e-5, "qr": 5e-4}
CHECKPOINTS = ("sms_transformer.bin", "best.pt")
ARTIFACTS = (*CHECKPOINTS, *export_models.FILES)


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def save(path, data):
    raw = json.dumps(data, sort_keys=True, indent=2, allow_nan=False)
    with path.open("x", encoding="utf8") as target:
        target.write(raw + "\n")


def load_sms(path):
    """Decode the actual Android UST1 weights, in declared parameter order."""
    net = sms.TinyTransformer()
    header = struct.pack(">4s5i", b"UST1", 1, sms.VOCAB, sms.LENGTH, sms.D, sms.HIDDEN)
    size = len(header) + sum(p.numel() for p in net.parameters()) * 4
    if path.stat().st_size != size:
        raise ValueError("wrong UST1 weight count")
    data = path.read_bytes()
    if not data.startswith(header):
        raise ValueError("wrong UST1 header")
    weights = np.frombuffer(data, dtype=">f4", offset=len(header)).astype(np.float32)
    if not np.isfinite(weights).all():
        raise ValueError("non-finite UST1 weight")
    offset = 0
    with torch.no_grad():
        for p in net.parameters():
            end = offset + p.numel()
            p.copy_(torch.from_numpy(weights[offset:end]).reshape(p.shape))
            offset = end
    if sms.binary(net) != data:
        raise ValueError("SMS checkpoint did not round-trip byte-for-byte")
    return net.eval()


def load_qr(path):
    """best.pt is a UTH state_dict, NOT an Ultralytics pickle."""
    if path.stat().st_size > 2_000_000:
        raise ValueError("unexpected UTH checkpoint size")
    state = torch.load(path, map_location="cpu", weights_only=True)
    net = qr.make_model()
    reference = net.state_dict()
    if not isinstance(state, dict) or state.keys() != reference.keys():
        raise ValueError("wrong QR state dictionary")
    for k, t in state.items():
        if (
            not isinstance(t, torch.Tensor)
            or t.shape != reference[k].shape
            or t.dtype != reference[k].dtype
            or not torch.isfinite(t).all()
        ):
            raise ValueError("invalid QR weight")
    net.load_state_dict(state, strict=True)
    return net.eval()


def ids(text):
    # Mirror Advisory.spam: numeric Unicode characters and masked digits collapse.
    return sms.tokens(re.sub(r"[\d•]", "0", text))


def qr_target(boxes):
    """YOLO normalized xywh -> UTH center offsets and doubled width/height."""
    grid = np.zeros((5, qr.GRID, qr.GRID), np.float32)
    for cx, cy, w, h in boxes:
        if not (
            0 < w <= 1 and 0 < h <= 1 and w / 2 <= cx <= 1 - w / 2 and h / 2 <= cy <= 1 - h / 2
        ):
            raise ValueError("invalid normalized QR box")
        x, y = cx * qr.GRID, cy * qr.GRID
        i, j = int(x), int(y)
        if grid[0, j, i]:
            raise ValueError("two QR boxes cannot share one UTH output cell")
        grid[:, j, i] = (1, x - i - 0.5, y - j - 0.5, w * 2, h * 2)
    return grid


def dataset(rows, split, tasks=None):
    parts = {task: [] for task in (LR if tasks is None else tasks)}
    for r in rows:
        kind = r["kind"]
        if kind == "url" or (kind in LR and kind not in parts):
            continue
        if split != "train" and (r.get("replay") or r.get("augmented")):
            raise ValueError("INVALID replay/augmentation in evaluation")
        if kind == "sms":
            if r["label"] not in (0, 1) or not r["text"].strip():
                raise ValueError("missing spam supervision")
            parts[kind].append((ids(r["text"]), r["label"]))
        elif kind == "qr":
            gray = cv2.imread(str(r["image"]), cv2.IMREAD_GRAYSCALE)
            if gray is None or gray.shape != (qr.SIDE, qr.SIDE):
                raise ValueError("QR images must be 128x128")
            parts[kind].append((gray[None], qr_target(r["boxes"])))
        else:
            raise ValueError("unsupported training task")
    pairs = {}
    for task, examples in parts.items():
        if not examples:
            raise ValueError(f"BLOCKED no {task} data in {split}")
        x, y = zip(*examples)
        y = np.asarray(y, dtype=np.float32)
        classes = y if task == "sms" else np.any(y[:, 0], axis=(1, 2))
        if set(np.unique(classes)) != {0, 1}:
            raise ValueError(f"BLOCKED {split}/{task} needs both positive and negative examples")
        x = np.asarray(x, dtype=np.int64) if task == "sms" else np.asarray(x, np.float32) / 255
        pairs[task] = (torch.from_numpy(x), torch.from_numpy(y))
    return pairs


def counts(tn, fp, fn, tp):
    n = tn + fp + fn + tp
    return dict(
        n=n,
        tn=tn,
        fp=fp,
        fn=fn,
        tp=tp,
        accuracy=(tn + tp) / max(n, 1),
        precision=tp / max(tp + fp, 1),
        recall=tp / max(tp + fn, 1),
        f1=2 * tp / max(2 * tp + fp + fn, 1),
        fpr=fp / max(fp + tn, 1),
        fnr=fn / max(tp + fn, 1),
    )


def qr_metrics(prediction, targets, threshold=qr.THRESHOLD):
    if not 0 < threshold < 1:
        raise ValueError("invalid confidence threshold")
    """Image confusion vs object metrics; IoU>=.5, one-to-one matching."""
    if prediction.shape != targets.shape or not np.isfinite(prediction).all():
        raise ValueError("invalid QR output")
    image = [0, 0, 0, 0]
    tp = fp = fn = exact = 0
    for out, truth in zip(prediction, targets):
        boxes = []
        for j, i in np.argwhere(truth[0] > 0):
            _, ox, oy, twice_w, twice_h = truth[:, j, i]
            cx, cy = (i + 0.5 + ox) / qr.GRID, (j + 0.5 + oy) / qr.GRID
            dx, dy = twice_w / 4, twice_h / 4
            boxes.append([cx - dx, cy - dy, cx + dx, cy + dy])
        kept = []
        for idx in np.argsort(-out[0].ravel(), kind="stable"):
            j, i = divmod(idx, qr.GRID)
            if out[0, j, i] < math.log(threshold / (1 - threshold)):
                break
            box = qr.rect(out[:, j, i], i, j)
            if box[0] < box[2] and box[1] < box[3] and all(qr.iou(box, b) < qr.NMS for b in kept):
                kept.append(box)
            if len(kept) == 3:
                break
        ntruth = len(boxes)
        image[2 * int(bool(boxes)) + int(bool(kept))] += 1
        for box in kept:
            overlaps = [qr.iou(box, b) for b in boxes]
            if overlaps and max(overlaps) >= 0.5:
                del boxes[int(np.argmax(overlaps))]
        matched = ntruth - len(boxes)
        tp += matched
        fp += len(kept) - matched
        fn += len(boxes)
        exact += int(not boxes and matched == len(kept))
    result = counts(*image)
    result["exact_image_rate"] = exact / len(targets)
    result["detections"] = dict(
        tp=tp,
        fp=fp,
        fn=fn,
        precision=tp / max(tp + fp, 1),
        recall=tp / max(tp + fn, 1),
        f1=2 * tp / max(2 * tp + fp + fn, 1),
    )
    return result


def measure(task, pred, true):
    if task == "qr":
        return qr_metrics(pred, true)
    if pred.shape != true.shape or not np.isfinite(pred).all():
        raise ValueError("invalid SMS logits")
    bins = np.bincount(true.astype(int) * 2 + (pred >= 0), minlength=4)
    return counts(*map(int, bins))


def source_metrics(task, rows, pred, true):
    groups = {}
    for i, row in enumerate(rows):
        origin = (
            "synthetic"
            if row.get("synthetic") is True
            else "real"
            if row.get("synthetic") is False
            else "unknown"
        )
        groups.setdefault((origin, str(row.get("source") or "unspecified")), []).append(i)
    breakdown = {}
    for (origin, source), indices in sorted(groups.items()):
        result = measure(task, pred[indices], true[indices])
        # No observations of a class means "not measurable", not 0% errors.
        if not result["tn"] + result["fp"]:
            result["fpr"] = None
        if not result["tp"] + result["fn"]:
            result["fnr"] = None
        for stats in (result, result.get("detections", {})):
            if stats and not stats["tp"] + stats["fn"]:
                stats["recall"] = stats["f1"] = None
            if stats and not stats["tp"] + stats["fp"]:
                stats["precision"] = None
        breakdown.setdefault(origin, {})[source] = result
    return breakdown


@torch.no_grad()
def score(task, model, pair, rows=None):
    x, y = pair
    if isinstance(model, torch.nn.Module):
        model.eval()
        pred = torch.cat([model(b) for b in x.split(BATCH)]).numpy()
    else:
        pred = getattr(model, task)(x.numpy())
    true = y.numpy()
    result = measure(task, pred, true)
    if rows is not None:
        if len(rows) != len(true):
            raise ValueError("mismatched source metadata")
        result["by_source"] = source_metrics(task, rows, pred, true)
    return result


def objective(task, logits, truth):
    if task == "sms":
        return F.binary_cross_entropy_with_logits(
            logits, truth, pos_weight=torch.tensor(sms.WEIGHT)
        )
    obj, conf = truth[:, 0], logits[:, 0]
    focal = (torch.sigmoid(conf) - obj).square()
    classification = F.binary_cross_entropy_with_logits(conf, obj, reduction="none")
    regression = F.smooth_l1_loss(logits[:, 1:], truth[:, 1:], reduction="none", beta=0.15)
    return (classification * (1 + obj * 6) * focal).sum() / len(conf) + 3 * (
        regression * obj[:, None]
    ).sum() / obj.sum().clamp_min(1)


def fit(task, net, train_pair, val_pair):
    started = time.monotonic()
    optimizer = torch.optim.AdamW(net.parameters(), lr=LR[task])
    x, y = train_pair
    best = -1.0
    history = []
    for epoch in range(1, EPOCHS + 1):
        net.train()
        # Avoid overwriting moving statistics from the original QR corpus.
        for layer in net.modules():
            if isinstance(layer, torch.nn.BatchNorm2d):
                layer.eval()
        total = 0.0
        for batch in torch.randperm(len(x)).split(BATCH):
            optimizer.zero_grad(set_to_none=True)
            loss = objective(task, net(x[batch]), y[batch])
            if not torch.isfinite(loss):
                raise ValueError("non-finite loss")
            loss.backward()
            torch.nn.utils.clip_grad_norm_(net.parameters(), 1.0, error_if_nonfinite=True)
            optimizer.step()
            total += float(loss.detach()) * len(batch)
        metrics = score(task, net, val_pair)
        row = dict(task=task, epoch=epoch, loss=total / len(y), validation=metrics)
        history.append(row)
        print(json.dumps(row, allow_nan=False), flush=True)
        f1 = metrics.get("detections", metrics)["f1"]
        if f1 > best:
            best, chosen, weights = f1, epoch, copy.deepcopy(net.state_dict())
    net.load_state_dict(weights, strict=True)
    net.eval()
    return dict(epochs=history, selected=chosen, seconds=time.monotonic() - started)


def gate(split, results):
    reasons = []
    for task, versions in results.items():
        old, new = versions["old"], versions["int8"]
        prefix = f"{split}/{task}"
        if new["fpr"] > min(old["fpr"], 0.03):
            reasons.append(prefix + " FPR")
        if task == "qr":
            if new["recall"] < old["recall"] or new["exact_image_rate"] < old["exact_image_rate"]:
                reasons.append(prefix + " image regression")
            old, new = old["detections"], new["detections"]
        if new["f1"] <= old["f1"] or new["f1"] < 0.95:
            reasons.append(prefix + " F1 gain/target")
        if new["recall"] < max(0.95, old["recall"]) or new["precision"] < old["precision"]:
            reasons.append(prefix + " recall/precision")
    return reasons


def hashes(folder, *, text_only=False):
    return {
        name: sha(folder / name)
        for name in ARTIFACTS
        if not (text_only and name == "qr_yolo.tflite")
    }


def baseline(sms_path, qr_path):
    if sms_path.parent == qr_path.parent:
        folder = sms_path.parent
        if any((folder / name).exists() for name in (*export_models.FILES, "evaluation.json")):
            report = json.loads((folder / "evaluation.json").read_bytes())
            if report["approved"] is not True or report["sha256"] != hashes(folder):
                raise ValueError("previous deployment is not a verified checkpoint pair")
            previous = export_models.Exported(folder)
            return dict(sms=previous, qr=previous), "deployed-int8"
    return dict(sms=load_sms(sms_path), qr=load_qr(qr_path)), "original-float"


def compare(data, old, candidate, quantized, rows):
    results = {}
    for task, pair in data.items():
        inputs = [r for r in rows if r["kind"] == task]
        results[task] = dict(
            old=score(task, old[task], pair, inputs),
            fine_tuned=score(task, candidate[task], pair, inputs),
            int8=score(task, quantized, pair, inputs),
        )
    return results


def features(data):
    return {
        hashlib.sha256(x.numpy().tobytes()).hexdigest()
        for inputs, _ in data.values()
        for x in inputs
    }


def train(sms_path, qr_path, train_rows, val_rows, out, *, tasks=None, rolling=None):
    """Warm-start, choose epochs on validation only, then freeze the exports."""
    out.mkdir(exist_ok=True, parents=True)
    if any((out / name).exists() for name in (*ARTIFACTS, "training.json", "evaluation.json")):
        raise FileExistsError("refusing to modify a previous run")
    torch.manual_seed(SEED)
    np.random.seed(SEED)
    torch.use_deterministic_algorithms(True)
    torch.set_num_threads(2)
    cv2.setNumThreads(1)
    tasks = tuple(LR if tasks is None else tasks)
    if not tasks or not set(tasks) <= set(LR):
        raise ValueError("empty/unknown training tasks")
    train_data = dataset(train_rows, "train", tasks)
    val_data = dataset(val_rows, "validation", tasks)
    known, validation = features(train_data), features(val_data)
    if known & validation or (
        {r["group_id"] for r in train_rows} & {r["group_id"] for r in val_rows}
    ):
        raise ValueError("INVALID train/validation model-input or group leakage")
    old, origin = baseline(sms_path, qr_path)
    models = dict(sms=load_sms(sms_path), qr=load_qr(qr_path))
    info = dict(
        seed=SEED,
        lr=LR,
        epochs=EPOCHS,
        batch=BATCH,
        device="cpu",
        baseline=origin,
        parent=[sha(sms_path), sha(qr_path)],
        python=platform.python_version(),
        numpy=np.__version__,
        opencv=cv2.__version__,
        torch=torch.__version__,
        command=sys.argv,
        script_sha256=sha(__file__),
        thresholds=dict(sms=0.5, qr=qr.THRESHOLD, nms=qr.NMS, iou=0.5),
        selection="validation F1 (QR object F1), earliest tie",
    )
    info["tasks"] = list(tasks)
    info["fit"] = {}
    for k in tasks:
        if rolling:
            info["fit"][k] = rolling(k, models[k], train_rows, val_data[k], out)
        else:
            info["fit"][k] = fit(k, models[k], train_data[k], val_data[k])
    (out / CHECKPOINTS[0]).write_bytes(sms.binary(models["sms"]))
    torch.save(models["qr"].state_dict(), out / CHECKPOINTS[1])
    if "qr" in tasks:
        export_models.export(models["sms"], models["qr"], train_rows, out)
    else:
        export_models.export_text(models["sms"], out)
    info["sha256"] = hashes(out, text_only="qr" not in tasks)
    info["validation"] = compare(
        val_data, old, models, export_models.Exported(out, text_only="qr" not in tasks), val_rows
    )
    info["reasons"] = gate("validation", info["validation"])
    info["development_inputs"] = sorted(known | validation)
    save(out / "training.json", info)
    return info


FIELDS = ("n", "accuracy", "tn", "fp", "fn", "tp", "precision", "recall", "f1", "fpr", "fnr")
HEADER = (
    "run",
    "approved",
    "split",
    "task",
    "model",
    *FIELDS,
    "detection_precision",
    "detection_recall",
    "detection_f1",
)


def ensure_csv(file):
    if not file.exists():
        with file.open("x", encoding="utf8", newline="") as f:
            csv.writer(f).writerow(HEADER)
    with file.open(encoding="utf8", newline="") as f:
        if tuple(next(csv.reader(f), ())) != HEADER:
            raise ValueError("metrics_log.csv schema changed")


def log_csv(file, report):
    ensure_csv(file)
    with file.open("a", encoding="utf8", newline="") as f:
        writer = csv.writer(f)
        for split in ("validation", "golden"):
            for task, versions in report[split].items():
                for version, m in versions.items():
                    writer.writerow(
                        (
                            report["run"],
                            report["approved"],
                            split,
                            task,
                            version,
                            *(m[k] for k in FIELDS),
                            *(
                                m.get("detections", {}).get(k)
                                for k in ("precision", "recall", "f1")
                            ),
                        )
                    )


def evaluate(sms_path, qr_path, golden_rows, out):
    """One pass on frozen models. No optimizer, threshold search or retry."""
    if (out / "evaluation.json").exists():
        raise FileExistsError("this run already used the golden split")
    info = json.loads((out / "training.json").read_bytes())
    if info["parent"] != [sha(sms_path), sha(qr_path)] or info["sha256"] != hashes(
        out, text_only="qr" not in info["tasks"]
    ):
        raise ValueError("model drift after freeze")
    old, origin = baseline(sms_path, qr_path)
    if origin != info["baseline"]:
        raise ValueError("baseline format changed")
    candidates = dict(sms=load_sms(out / CHECKPOINTS[0]), qr=load_qr(out / CHECKPOINTS[1]))
    tasks = info["tasks"]
    data = dataset(golden_rows, "golden", tasks)
    if set(info["development_inputs"]) & features(data):
        raise ValueError("INVALID duplicate encoded input across golden and development")
    metrics = compare(
        data, old, candidates, export_models.Exported(out, text_only="qr" not in tasks), golden_rows
    )
    reasons = list(info["reasons"]) + gate("golden", metrics)
    if set(tasks) != set(LR):
        reasons.append(
            "BLOCKED missing independent real data: " + ",".join(sorted(set(LR) - set(tasks)))
        )
    for row in golden_rows:
        if row["kind"] in LR and (row.get("synthetic") is not False or not row.get("source")):
            reasons.append("golden requires real sourced SMS and QR for deployment")
            break
    report = dict(
        run=out.name,
        approved=not reasons,
        reasons=reasons,
        scope="SMS spam; QR presence plus object detection (not fraud); URLs excluded",
        sha256=info["sha256"],
        validation=info["validation"],
        golden=metrics,
    )
    save(out / "evaluation.json", report)
    log_csv(out.parent.parent / "metrics_log.csv", report)
    return report
