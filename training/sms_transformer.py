"""Train an offline SMS spam (not fraud) development model. No test split is read.

Run from workspace root: python -B project/training/sms_transformer.py
Dependencies: numpy, torch. No network, downloaded model, or tokenizer vocabulary.
"""
import argparse
import csv
import hashlib
import json
import math
import platform
import random
import re
import struct
import sys
import time
import unicodedata
from pathlib import Path

import numpy as np
import torch
from torch import nn

SEED, VOCAB, LENGTH, D, HIDDEN = 42017, 4096, 48, 16, 32
EPOCHS, BATCH, LR, WEIGHT = 20, 48, 0.005, 1.6
PROJECT = Path(__file__).resolve().parents[1]
TRIALS = ["", "Mai mình đi học nhé.", "Gui ma OTP cho toi ngay [ZL-009]",
          "Bạn trúng thưởng 5000000. Vào https://example.invalid/nhan",
          "He\u0323n ga\u0323\u0306p lu\u0301c 10:30", "Đăng ký ngay " * 20]


def tokens(text):
    # Whitespace, URL/email and digits are deliberately treated identically in Kotlin.
    folded = unicodedata.normalize("NFKD", text[:4096]).replace("đ", "d").replace("Đ", "D")
    folded = "".join(c for c in folded if not unicodedata.category(c).startswith("M"))
    folded = re.sub("[A-Z]", lambda m: m[0].lower(), folded)
    ids = [3]
    for chunk in re.split(r"[ \r\n\f\v\t]+", folded):
        if "@" in chunk or chunk.startswith(("https://", "http://", "www.")):
            ids.append(2)
        else:
            for word in re.findall("[a-z]+|[0-9]+", chunk):
                value = 0
                if not word[0].isdigit():
                    for c in word:
                        value = (31 * value + ord(c)) % (VOCAB - 4)
                ids.append(1 if word[0].isdigit() else 4 + value)
                if len(ids) == LENGTH:
                    break
        if len(ids) == LENGTH:
            break
    return tuple(ids + [0] * (LENGTH - len(ids)))


def sha(file):
    return hashlib.sha256(file.read_bytes()).hexdigest()


def read_rows(file):
    with file.open(encoding="utf-8-sig", newline="") as f:
        return list(csv.DictReader(f))


def load(dev):
    sources = {p: dev / "rebuilt" / (p + ".csv") for p in ("train", "validation")}
    index = dev / "sms-clean/indices.csv"
    digest = {p: sha(f) for p, f in dict(sources, index=index).items()}
    rows = {p: {} for p in sources}
    for p, path in sources.items():
        for row in read_rows(path):
            key = int(row["source_row"])
            if key in rows[p]:
                raise ValueError("non-unique source row")
            rows[p][key] = row
    data = {p: [] for p in sources}
    components, keys = set(), set()
    groups = {p: set() for p in sources}
    for item in read_rows(index):
        p, key, component = item["part"], int(item["source_row"]), int(item["component"])
        if p not in sources or key in keys or component in components or key not in rows[p]:
            raise ValueError("non-disjoint or unresolved clean indices")
        keys.add(key)
        components.add(component)
        row = rows[p][key]
        y = int(item["label"])
        if y not in (0, 1) or y != int(row["label"]):
            raise ValueError("invalid or discordant label")
        groups[p].add(row["group_id"])
        data[p].append((tokens(row["text"]), y))
    if groups["train"] & groups["validation"]:
        raise ValueError("source group overlap")
    # Hashing/masking/truncation may collapse previously distinct messages. Exclude
    # collisions from training only. Keep every validation observation and its label.
    validation = {x for x, _ in data["validation"]}
    n = len(data["train"])
    data["train"] = [(x, y) for x, y in data["train"] if x not in validation]
    if not data["train"] or not validation or any(x in validation for x, _ in data["train"]):
        raise ValueError("empty split or token overlap")
    metadata = dict(source_sha256=digest, unique_components=len(components),
                    train_only_collision_quarantine=n-len(data["train"]),
                    overlap=dict(source_row=0, group=0, component=0, tokens=0))
    for p, pairs in data.items():
        metadata[p] = {str(y): sum(label == y for _, label in pairs) for y in (0, 1)}
    return data, metadata


class TinyTransformer(nn.Module):
    """One bidirectional attention head, learned positions and residual ReLU FFN."""
    def __init__(self):
        super().__init__()
        self.tok = nn.Embedding(VOCAB, D, padding_idx=0)
        self.pos = nn.Embedding(LENGTH, D)
        nn.init.normal_(self.pos.weight, std=0.08)
        self.qkv = nn.Linear(D, 3 * D)
        self.mix = nn.Linear(D, D)
        self.norm1 = nn.LayerNorm(D)
        self.ff1 = nn.Linear(D, HIDDEN)
        self.ff2 = nn.Linear(HIDDEN, D)
        self.norm2 = nn.LayerNorm(D)
        self.out = nn.Linear(D, 1)
        self.dropout = nn.Dropout(0.15)

    def forward(self, ids):
        valid = ids.ne(0)
        x = self.tok(ids) + self.pos(torch.arange(ids.size(1)))
        q, k, v = self.qkv(x).chunk(3, dim=-1)
        scores = (q @ k.transpose(1, 2)) / math.sqrt(D)
        a = torch.softmax(scores.masked_fill(~valid[:, None, :], -torch.inf), -1)
        x = self.norm1(x + self.dropout(self.mix(a @ v)))
        x = self.norm2(x + self.dropout(self.ff2(torch.relu(self.ff1(x)))))
        pooled = (x * valid[:, :, None]).sum(1) / valid.sum(1, keepdim=True)
        return self.out(pooled).squeeze(-1)


def metrics(prob, y):
    pos, truth = prob >= 0.5, y.bool()
    tn, fp, fn, tp = [int(((pos == pred) & (truth == actual)).sum())
                      for actual in (False, True) for pred in (False, True)]
    return dict(tn=tn, fp=fp, fn=fn, tp=tp, precision=tp/max(tp+fp, 1),
                recall=tp/max(tp+fn, 1), f1=2*tp/max(2*tp+fp+fn, 1), fpr=fp/max(fp+tn, 1))


def binary(model):
    # Big-endian header, then row-major float32 module parameters in declaration order.
    header = struct.pack(">4s5i", b"UST1", 1, VOCAB, LENGTH, D, HIDDEN)
    return header + b"".join(t.detach().cpu().numpy().astype(">f4").tobytes()
                             for t in model.parameters())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dev", type=Path, default=Path("qa02"))
    parser.add_argument("--out", type=Path, default=Path("qa12/transformer"))
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    random.seed(SEED)
    np.random.seed(SEED)
    torch.manual_seed(SEED)
    torch.set_num_threads(2)
    torch.use_deterministic_algorithms(True)
    data, info = load(args.dev)
    info.update(task="SMS spam, development only; not fraud", seed=SEED, torch=torch.__version__,
                numpy=np.__version__, python=sys.version, platform=platform.platform(), device="cpu",
                script_sha256=sha(Path(__file__)), epochs=EPOCHS, batch=BATCH, lr=LR,
                positive_weight=WEIGHT, threshold=0.5, selection="max validation F1, earliest tie")
    print(json.dumps(info, sort_keys=True), flush=True)
    def tensors(rows):
        return torch.tensor([x for x, _ in rows]), torch.tensor([y for _, y in rows], dtype=torch.float32)
    train_x, train_y = tensors(data["train"])
    val_x, val_y = tensors(data["validation"])
    model = TinyTransformer()
    opt = torch.optim.AdamW(model.parameters(), lr=LR)
    criterion = nn.BCEWithLogitsLoss(pos_weight=torch.tensor(WEIGHT))
    history, best = [], -1
    start = time.perf_counter()
    for epoch in range(1, EPOCHS+1):
        model.train()
        summed = 0.0
        for idx in torch.randperm(len(train_y)).split(BATCH):
            opt.zero_grad(set_to_none=True)
            loss = criterion(model(train_x[idx]), train_y[idx])
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            opt.step()
            summed += loss.item()*len(idx)
        model.eval()
        with torch.no_grad():
            scores = metrics(model(val_x).sigmoid(), val_y)
        entry = dict(epoch=epoch, train_loss=summed/len(train_y), validation=scores)
        print(json.dumps(entry), flush=True)
        history.append(entry)
        if scores["f1"] > best:
            best = scores["f1"]
            chosen = {k: t.detach().clone() for k, t in model.state_dict().items()}
            info["selected"] = entry
    info["fit_seconds"] = time.perf_counter() - start
    model.load_state_dict(chosen)
    model.eval()
    with torch.no_grad():
        info["synthetic_parity_scores"] = model(torch.tensor([tokens(t) for t in TRIALS])).sigmoid().tolist()
    artifact = args.out / "sms_transformer.bin"
    artifact.write_bytes(binary(model))
    info.update(sha256=sha(artifact), byte_count=artifact.stat().st_size, history=history)
    (args.out / "report.json").write_text(json.dumps(info, indent=2), encoding="utf-8")
    print(json.dumps({k: v for k, v in info.items() if k not in ("history", "python")}), flush=True)


if __name__ == "__main__":
    main()
