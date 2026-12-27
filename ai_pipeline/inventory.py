"""Resolve audited artifacts by checksum, never by mtime or pickle inspection."""

import csv
import io
import os
import stat
import zipfile
from collections import Counter
from pathlib import Path

from common import ROOT, check_file, digest, encode, keep, read, sha, write


def scan(workspace, output):
    counts = Counter()
    weights = []
    errors = []

    def error(exc):
        errors.append(exc.errno)

    with (output / "tree.txt").open("x", encoding="utf8") as index:
        for base, dirs, names in os.walk(workspace, onerror=error):
            dirs[:] = sorted(
                n
                for n in dirs
                if not (
                    (Path(base) / n).is_symlink()
                    or getattr((Path(base) / n).lstat(), "st_file_attributes", 0)
                    & getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0)
                )
            )
            for name in sorted(names):
                p = Path(base) / name
                relative = p.relative_to(workspace).as_posix()
                index.write(relative + "\n")
                counts[p.suffix.lower() or "(no extension)"] += 1
                if (
                    name
                    in (
                        "best.pt",
                        "sms_transformer.bin",
                        "qr_yolo.bin",
                        "scam_nlp.onnx",
                        "tokenizer.json",
                        "qr_yolo.tflite",
                    )
                    and not p.is_symlink()
                ):
                    weights.append(p)
    write(
        output / "scan.json",
        dict(
            total=sum(counts.values()),
            extensions=counts,
            errors=errors,
            discovered=[p.relative_to(workspace).as_posix() for p in weights],
        ),
    )
    if errors:
        raise OSError("incomplete workspace scan")
    return weights


def bootstrap(workspace, assets, base, discovered):
    pins = read(ROOT / "origin.json")
    backup = base / "models/backup_v1"
    history = base / "data/history/original"
    raw = assets.parent / "res/raw"
    for name, expected in pins.items():
        src = workspace / name
        if name.startswith("project/"):
            src = ROOT.parent / name.split("/", 1)[1]
        if name.endswith(("best.pt", "sms_transformer.bin", "qr_yolo.bin")):
            if name.endswith(".bin"):
                src = raw / src.name
            elif not src.exists():
                src = next(
                    (p for p in discovered if p.name == "best.pt" and sha(p) == expected), src
                )
            target = backup / src.name
        else:
            target = history / name
        if src.exists():
            check_file(src, expected)
            keep(target, src.read_bytes())
        check_file(target, expected)
    # Baseline is permanent. Never replace it with later promotions.
    for p in (raw / "qr_yolo.bin", raw / "sms_transformer.bin"):
        check_file(p, sha(backup / p.name))
    if not (backup / "manifest.json").exists():
        for p in assets.iterdir():
            if p.is_file() and not p.is_symlink():
                keep(backup / "assets" / p.name, p.read_bytes())
        write(
            backup / "manifest.json",
            {p.relative_to(backup).as_posix(): sha(p) for p in backup.rglob("*") if p.is_file()},
        )
    for rel, expected in read(backup / "manifest.json").items():
        check_file(backup / rel, expected)
    keep(history / "pins.json", encode(pins))
    return backup, history


def rows(file):
    with file.open(encoding="utf-8-sig", newline="") as f:
        yield from csv.DictReader(f)


def history_rows(path):
    """Real-only replay. Old synthetic QR fingerprints are exclusion-only."""
    import numpy as np
    import cv2
    import model_training as mt

    index = path / "qa02/sms-clean/indices.csv"
    report = read(path / "qa12/transformer/report.json")
    parts = {n: path / ("qa02/rebuilt/" + n + ".csv") for n in ("train", "validation")}
    for n, p in dict(parts, index=index).items():
        check_file(p, report["source_sha256"][n])
    clean, meta = mt.sms.load(path / "qa02")
    if any(
        meta[k] != report[k]
        for k in ("train", "validation", "unique_components", "train_only_collision_quarantine")
    ):
        raise ValueError("Transformer lineage mismatch")
    selected = {int(r["source_row"]) for r in rows(index) if r["part"] == "train"}
    valid = {x for x, _ in clean["validation"]}
    old, replay = [], []
    for split in ("train", "validation", "test", "quarantine_conflicts"):
        for r in rows(path / ("qa02/rebuilt/" + split + ".csv")):
            item = dict(
                kind="sms",
                text=r["text"],
                group_id="old-vn:" + r["group_id"],
                source="vn-cc-by-4.0",
                license="CC-BY-4.0",
                part=split,
                synthetic=False,
            )
            old.append(item)
            if (
                split == "train"
                and int(r["source_row"]) in selected
                and mt.sms.tokens(r["text"]) not in valid
            ):
                replay.append(dict(item, label=int(r["label"]), replay=True, part="train"))
    if len(replay) != len(clean["train"]):
        raise ValueError("SMS replay count mismatch")

    # Only exclusions: the original SVM, raw source, prior development/holdout corpora and QA.
    def exclude(text, kind="sms"):
        if text and text.strip():
            old.append(dict(kind=kind, text=text, group_id="excluded:" + digest(text)))

    for p, col in [("qa03/hf-train.csv", "message"), ("verification/vn-source.csv", "message")]:
        for r in rows(path / p):
            exclude(r[col])
    for item in read(path / "qa04/cases.json"):
        exclude(item["text"])
    with zipfile.ZipFile(path / "verification/uci0.zip") as z:
        for line in z.read("SMSSpamCollection").decode().splitlines():
            exclude(line.partition("\t")[2])
    for archive, names, column in [
        ("verification/uci1.zip", ["PhiUSIIL_Phishing_URL_Dataset.csv"], "URL"),
        ("qa02/phishvn.zip", ["data/dataset_url.csv"], "url"),
    ]:
        with zipfile.ZipFile(path / archive) as z:
            for name in names:
                with z.open(name) as f:
                    for r in csv.DictReader(io.TextIOWrapper(f, encoding="utf-8-sig")):
                        exclude(r[column], "url")
    qr = path / "qa12/yolo"
    for split, info in read(qr / "manifest.json")["splits"].items():
        with np.load(qr / (split + ".npz"), allow_pickle=False) as store:
            images, labels = store["images"], store["labels"]
        if (
            digest(images.tobytes()) != info["image_sha256"]
            or digest(labels.tobytes()) != info["label_sha256"]
        ):
            raise ValueError("QR training lineage mismatch")
        for i, (im, grid) in enumerate(zip(images, labels, strict=True)):
            boxes = []
            for j, k in zip(*np.where(grid[0] > 0)):
                _, dx, dy, w, h = map(float, grid[:, j, k])
                boxes.append([(k.item() + 0.5 + dx) / 8, (j.item() + 0.5 + dy) / 8, w / 2, h / 2])
            p = path / "frames" / split / (str(i) + ".png")
            if not p.exists():
                keep(p, cv2.imencode(".png", im)[1].tobytes())
            if not np.array_equal(cv2.imread(str(p), 0), im):
                raise ValueError("QR replay frame drift")
            item = dict(
                kind="qr",
                image=str(p),
                boxes=boxes,
                part=split,
                source="uth-qr-v1",
                group_id="old-qr:" + digest(im.tobytes()),
                synthetic=True,
                label=int(bool(boxes)),
            )
            old.append(item)
    write(
        path.parent / "coverage.json",
        dict(
            exclusion_counts=Counter(r["kind"] for r in old),
            eligible_replay=Counter(r["kind"] for r in replay),
            unknown=["H0 review.csv, extra.psv not supplied"],
            note="All synthetic, historical test/validation and non-target data are exclusion-only. No H0 training.",
        ),
    )
    return old, replay
