"""All-real training and group-expanding validation; no image/text generation."""

from collections import Counter, defaultdict
from pathlib import Path
import random
import numpy as np
from common import stage, sha, write, digest

TASKS = ("sms", "qr")
SEED = 42017


def require_real(rows):
    for row in rows:
        if (
            row.get("synthetic") is not False
            or row.get("augmented")
            or not row.get("source")
            or not row.get("license")
            or row.get("kind") not in (*TASKS, "url")
        ):
            raise ValueError(
                "INVALID generated, unsourced or unlicensed record in real-only pipeline"
            )
        if row["kind"] == "qr":
            p = Path(row["image"])
            annotation = p.with_suffix(".txt")
            if ("normalized_sha256" in row and row["normalized_sha256"] != sha(p)) or (
                "yolo_sha256" in row and row["yolo_sha256"] != sha(annotation)
            ):
                raise ValueError("INVALID QR image or label changed")
            lines = annotation.read_text("ascii").splitlines()
            if bool(row["boxes"]) != bool(row["label"]) or len(lines) != len(row["boxes"]):
                raise ValueError("INVALID conflicting QR labels")
            for line, box in zip(lines, row["boxes"], strict=True):
                c, *coords = line.split()
                if (
                    c != "0"
                    or len(coords) != 4
                    or not np.allclose(list(map(float, coords)), box, rtol=0, atol=1e-8)
                ):
                    raise ValueError("INVALID YOLO sidecar")


def acquire(data, out, offline):
    import public_sms, public_qr

    fetched, report = stage(1).feeds(data / "feeds", offline)
    write(out / "feeds.json", report)
    for kind, module in (("sms", public_sms), ("qr", public_qr)):
        try:
            rows, receipt = module.collect(data / "public" / kind, offline)
        except (OSError, TimeoutError) as exc:
            rows, receipt = [], dict(status="BLOCKED", n=0, reason=type(exc).__name__)
        except ValueError as exc:
            if not str(exc).startswith("BLOCKED"):
                raise
            rows, receipt = [], dict(status="BLOCKED", n=0, reason=str(exc))
        fetched.extend(rows)
        report[kind] = receipt
    write(out / "acquisition.json", report)
    for provider, receipt in report.items():
        print(provider, receipt["status"], receipt["n"], receipt.get("reason", ""), flush=True)
    fetched.extend(stage(1).incoming(data / "incoming", data / "images"))
    require_real(fetched)
    return fetched


def filter_seen(raw, index, out):
    guard = stage(2)
    # Remove exact known SMS at the group level before building the sparse cosine
    # probes. Near-matches, hashes, token collisions and domains are checked next.
    exact = {
        r["group_id"]
        for r in raw
        if r["kind"] == "sms" and "normalized:" + digest(guard.normalized(r["text"])) in index.keys
    }
    fresh = guard.clean([r for r in raw if r["group_id"] not in exact], index)
    write(
        out / "exclusions.json",
        dict(
            exact_historical_sms_groups=len(exact),
            acquired=Counter(r["source"] for r in raw),
            retained=Counter(r["source"] for r in fresh),
        ),
    )
    import public_sms

    if any(r["source"] == public_sms.REPO and r.get("revision") == public_sms.REV for r in fresh):
        raise ValueError("INVALID known prior corpus was not fully excluded")
    return fresh


def windows(rows):
    """3 nested windows on independent groups; no fake timestamps.

    Acquisition is a single snapshot without trustworthy event time. Order groups
    deterministically within each class. Evaluate on the immediately following
    groups, never on previous optimizer inputs. Replay never enters validation.
    """
    require_real(rows)
    groups = defaultdict(list)
    for row in rows:
        if not row.get("replay"):
            groups[row["group_id"]].append(row)
    strata = defaultdict(list)
    for group, items in groups.items():
        positive = sum(r["label"] for r in items)
        strata[int(positive * 2 >= len(items))].append(group)
    if set(strata) != {0, 1} or min(map(len, strata.values())) < 4:
        raise ValueError("BLOCKED need >=4 training groups per class for three windows")
    rng = random.Random(SEED)
    parts = [set() for _ in range(4)]
    for label in (0, 1):
        order = sorted(strata[label])
        rng.shuffle(order)
        for i, block in enumerate(np.array_split(order, 4)):
            parts[i].update(block.tolist())
    folds = []
    for step in range(1, 4):
        seen = set.union(*parts[:step])
        train = [r for r in rows if r.get("replay") or r["group_id"] in seen]
        val = [r for r in rows if not r.get("replay") and r["group_id"] in parts[step]]
        stage(2).disjoint(train, val, [])
        if any({r["label"] for r in cohort} != {0, 1} for cohort in (train, val)):
            raise ValueError("BLOCKED insufficient label coverage for rolling validation")
        folds.append((train, val))
    return folds


def fit_windows(task, net, train_rows, validation, out):
    import torch
    import model_training as mt

    rows = [r for r in train_rows if r["kind"] == task]
    require_real(rows)
    folds = windows(rows)
    directory = out / "folds" / task
    directory.mkdir(parents=True, exist_ok=False)
    log = []
    for i, (train, val) in enumerate(folds, 1):
        pair = mt.dataset(train, "train", [task])[task]
        following = mt.dataset(val, "validation", [task])[task]
        chosen = mt.fit(task, net, pair, following)
        dest = directory / f"fold-{i}.pt"
        torch.save(net.state_dict(), dest)
        record = dict(
            fold=i,
            train=len(train),
            validation=len(val),
            train_groups=sorted({r["group_id"] for r in train}),
            validation_groups=sorted({r["group_id"] for r in val}),
            checkpoint=sha(dest),
            selection=chosen,
        )
        write(directory / f"fold-{i}.json", record)
        log.append(record)
    # The development validation cohort is separate from all rolling folds.
    final = mt.fit(task, net, mt.dataset(rows, "train", [task])[task], validation)
    return dict(
        order="deterministic stratified group order, not chronological", folds=log, final=final
    )


def prepare(rows, data, out, replay_pool):
    """One independent split per task. A missing modality cannot pollute the other."""
    guard = stage(2)
    train, val = [], []
    blocked = {}
    inventory = defaultdict(set)
    for r in rows:
        inventory[r["group_id"]].add(r["kind"])
    mixed = {g for g, kinds in inventory.items() if len(kinds) > 1}
    for kind in (*TASKS, "url"):
        cohort = [r for r in rows if r["kind"] == kind and r["group_id"] not in mixed]
        if not cohort:
            blocked[kind] = "no independent rows after historical exclusions"
            continue
        try:
            a, b, _ = guard.split(cohort, data / "golden_test", SEED)
            if kind in TASKS:
                windows(a)
                if {r["label"] for r in b} != {0, 1}:
                    raise ValueError("BLOCKED no independent validation coverage")
        except ValueError as exc:
            if not str(exc).startswith("BLOCKED"):
                raise
            blocked[kind] = str(exc)
            continue
        train.extend(a)
        val.extend(b)
    gold = guard.golden(data / "golden_test")
    tasks = [k for k in TASKS if k not in blocked]
    replay = guard.replay(train, replay_pool, val, gold, SEED, real_only=True)
    train.extend(replay)
    require_real(train + val + gold)
    guard.disjoint(train, val, gold)
    write(
        out / "plan.json",
        dict(
            tasks=tasks,
            blocked=blocked,
            quarantined_cross_task_groups=len(mixed),
            replay=Counter(r["kind"] for r in replay),
            synthetic=0,
            augmentation=False,
            seed=SEED,
            folds=3,
            ordering="grouped, not temporal",
            group_overlap=0,
        ),
    )
    return train, val, gold, tasks, blocked
