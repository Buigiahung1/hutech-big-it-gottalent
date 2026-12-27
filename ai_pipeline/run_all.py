"""Run from ai_pipeline: python run_all.py. No phone interaction, no training from scratch."""

import argparse
from collections import Counter
from contextlib import contextmanager, redirect_stdout, redirect_stderr
from datetime import datetime, timezone
import importlib.metadata
import os
from pathlib import Path
import re
import subprocess
import sys
import time

from common import (
    ROOT,
    PROJECT,
    PACK,
    check_file,
    digest,
    encode,
    keep,
    read,
    sha,
    stage,
    write,
)

ANDROID_ASSETS_DIR = os.getenv("ANDROID_ASSETS_DIR", "")  # optional absolute folder
SEED = 42017


def find_assets(project=PROJECT):
    override = ANDROID_ASSETS_DIR if project == PROJECT else ""
    settings = project / "settings.gradle.kts"
    if override:
        candidates = [Path(override).expanduser().resolve()]
    else:
        mapped = re.findall(
            r'project\(":app"\)\.projectDir\s*=\s*file\("([^"]+)"\)',
            settings.read_text(encoding="utf8") if settings.exists() else "",
        )
        candidates = [
            (project / m / "src/main/assets").resolve()
            for m in (mapped or ["app", "zalo-app"])
        ]
    valid = [
        p
        for p in candidates
        if p.parts[-3:] == ("src", "main", "assets")
        and (p.parents[2] / "build.gradle.kts").is_file()
        and p.is_dir()
        and p.is_relative_to(project.resolve())
    ]
    if len(valid) != 1:
        raise ValueError(
            "BLOCKED set ANDROID_ASSETS_DIR to one Android module's src/main/assets"
        )
    return valid[0]


@contextmanager
def lock(path):
    # OS locks, automatically released on crash. Never reuse a partial training run.
    with path.open("a+b") as f:
        if not f.tell():
            f.write(b"1")
            f.flush()
        f.seek(0)
        if os.name == "nt":
            import msvcrt

            msvcrt.locking(f.fileno(), msvcrt.LK_NBLCK, 1)
        else:
            import fcntl

            fcntl.flock(f, fcntl.LOCK_EX | fcntl.LOCK_NB)
        yield


def describe(rows):
    return dict(
        count=len(rows),
        groups=len({r["group_id"] for r in rows}),
        types=Counter(r["kind"] for r in rows),
        labels=Counter(f"{r['kind']}:{r['label']}" for r in rows if "label" in r),
        synthetic=sum(bool(r.get("synthetic")) for r in rows),
        replay=sum(bool(r.get("replay")) for r in rows),
    )


def environment():
    return dict(
        python=sys.version,
        platform=sys.platform,
        seed=SEED,
        command=sys.argv,
        packages={
            n: importlib.metadata.version(n)
            for n in (
                "torch",
                "numpy",
                "onnx",
                "onnxruntime",
                "ai-edge-litert",
                "flatbuffers",
                "opencv-python-headless",
                "scikit-learn",
                "scipy",
                "Pillow",
                "datasets",
                "huggingface-hub",
                "pyarrow",
                "publicsuffix2",
            )
        },
        scripts={p.name: sha(p) for p in ROOT.glob("*.py")},
        pins=sha(ROOT / "origin.json"),
    )


def previous(base, state, assets, backup):
    deploy = stage(4)
    deploy.recover(assets, state)
    before = deploy.hashes(assets)
    active = state / "active.json"
    parent = backup
    if active.exists():
        record = read(active)
        parent = base / "runs" / record["run"]
        if (
            parent.resolve().parent != (base / "runs").resolve()
            or before != record["sha256"]
        ):
            raise ValueError("INVALID deployed assets drift")
        report = read(check_file(parent / "evaluation.json", record["evaluation"]))
        if not report["approved"] or any(
            report["sha256"][k] != before.get(k) for k in PACK
        ):
            raise ValueError("INVALID active model record")
        for n in (*PACK, "sms_transformer.bin", "best.pt"):
            check_file(parent / n, report["sha256"][n])
    elif before:
        raise ValueError(
            "BLOCKED existing pack has no verified training lineage; preserved"
        )
    return parent / "sms_transformer.bin", parent / "best.pt", before


def prior_batches(folder, guard):
    past = []
    replay = []
    for receipt in sorted(folder.glob("*.json")):
        entry = read(receipt)
        root = folder.parent.parent.parent / "runs" / receipt.stem
        for name in ("train", "validation"):
            rows = read(check_file(root / (name + ".json"), entry[name]))
            if digest(encode(guard.signatures(rows))) != entry[name + "_inputs"]:
                raise ValueError("INVALID prior batch image drift")
            past.extend(rows)
            if name == "train" and (root / "training.json").is_file():
                replay.extend(
                    r for r in rows if not r.get("synthetic") and not r.get("replay")
                )
    return past, replay


def verify_seals(base):
    # A second anchor outside data/ detects accidental removal of an entire
    # holdout directory AND its local checksum. Never recreate a lost holdout.
    anchors = base / "models" / "ledger"
    data = base / "data"
    for receipt in anchors.glob("*.json"):
        record = read(receipt)
        for rel, expected in record.items():
            if not (data / rel).resolve().is_relative_to(data.resolve()):
                raise ValueError("INVALID history path")
            check_file(data / rel, expected)
    for file in [
        *data.glob("golden-*.sha256"),
        *(data / "history/batches").glob("*.json"),
    ]:
        rel = file.relative_to(data).as_posix()
        keep(anchors / (digest(rel) + ".json"), encode({rel: sha(file)}))


def disallow_reuse(out, folder, guard, train, val):
    # Mark before invoking the optimizer. Even an interrupted run cannot leak into a later test.
    receipt = {}
    for name, rows in (("train", train), ("validation", val)):
        receipt[name] = sha(out / (name + ".json"))
        receipt[name + "_inputs"] = digest(encode(guard.signatures(rows)))
    keep(folder / (out.name + ".json"), encode(receipt))


def run(base, out, offline=False):
    import inventory

    assets = find_assets()
    state = base / "models"
    data = base / "data"
    data.joinpath("incoming").mkdir(parents=True, exist_ok=True)
    found = inventory.scan(PROJECT.parent, out)
    stage(4).recover(assets, state)
    backup, original = inventory.bootstrap(PROJECT.parent, assets, base, found)
    verify_seals(base)
    sms, qr, before = previous(base, state, assets, backup)
    print("VERIFIED pinned checkpoints", sha(sms), sha(qr), flush=True)
    write(out / "environment.json", environment())
    from model_training import ensure_csv

    ensure_csv(base / "metrics_log.csv")
    import real_cycle

    guard = stage(2)
    raw = real_cycle.acquire(data, out, offline)
    if not raw:
        raise ValueError("BLOCKED no fresh observations")
    old, pool = inventory.history_rows(original)
    prior, learned = prior_batches(data / "history/batches", guard)
    locked = guard.golden(data / "golden_test")
    print(
        "VERIFIED history",
        len(old),
        "prior",
        len(prior),
        "locked",
        len(locked),
        flush=True,
    )
    index = guard.Lookup(old + prior + locked)
    fresh = real_cycle.filter_seen(raw, index, out)
    write(
        out / "filter.json",
        dict(
            original=describe(raw),
            retained=describe(fresh),
            excluded=len(raw) - len(fresh),
            history=describe(pool),
        ),
    )
    if not fresh:
        raise ValueError("BLOCKED all observations already seen or similar")
    print("VERIFIED fresh originals", describe(fresh), flush=True)
    train, val, gold, tasks, blocked = real_cycle.prepare(
        fresh, data, out, pool + learned
    )
    verify_seals(base)
    report = dict(
        train=describe(train),
        validation=describe(val),
        golden=describe(gold),
        blocked=blocked,
        intersections=0,
        seed=SEED,
        cosine_threshold=0.90,
        phash_distance=guard.PHASH_DISTANCE,
    )
    write(out / "split.json", report)
    print("VERIFIED disjoint", report, flush=True)
    for name, rows in (("train", train), ("validation", val)):
        keep(out / (name + ".json"), encode(rows))
    freeze = {
        k: digest(encode(guard.signatures(rows)))
        for k, rows in (("train", train), ("validation", val), ("golden", gold))
    }
    keep(out / "freeze.json", encode(freeze))
    if not tasks:
        raise ValueError("BLOCKED no eligible new training groups: " + str(blocked))
    for records in (train, val, gold):
        for kind in tasks:
            if {
                r["label"] for r in records if r["kind"] == kind and not r.get("replay")
            } != {0, 1}:
                raise ValueError("INVALID missing real class for " + kind)

    def verify():
        verify_seals(base)
        current = guard.golden(data / "golden_test")
        real_cycle.require_real(train + val + current)
        for k, rows in (("train", train), ("validation", val), ("golden", current)):
            if digest(encode(guard.signatures(rows))) != freeze[k]:
                raise ValueError("INVALID sample drift after freeze")
        guard.disjoint(train, val, current)
        return current

    verify()
    trainer = stage(3)
    disallow_reuse(out, data / "history/batches", guard, train, val)
    verify_seals(base)
    # Fit and select on train/validation only. No test data passed to train/export.
    trainer.train(sms, qr, train, val, out, tasks=tasks, rolling=real_cycle.fit_windows)
    evaluation = trainer.evaluate(sms, qr, verify(), out)
    if not evaluation["approved"]:
        print("REJECTED: preserving previous model", evaluation["reasons"])
        return 2 if len(tasks) < 2 else 3
    verify()
    from android_build import build

    verified_apk = build(out, assets, evaluation, offline)
    verify()
    check_file(out / "app-debug.apk", verified_apk["apk_sha256"])
    stage(4).promote(out, assets, state, before, evaluation)
    print("VERIFIED app-debug.apk", verified_apk["apk_sha256"])
    print("VERIFIED promoted", evaluation["sha256"])
    return 0


class Tee:
    def __init__(self, stream, log):
        self.stream, self.log = stream, log

    def write(self, s):
        self.log.write(s)
        self.log.flush()
        return self.stream.write(s)

    def flush(self):
        self.stream.flush()
        self.log.flush()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--refine",
        action="store_true",
        help="fixed validation only: URL adaptation and QR hard negatives",
    )
    parser.add_argument(
        "--url-qr",
        action="store_true",
        help="isolated URL transfer + QR validation, no SMS replacement",
    )
    parser.add_argument(
        "--offline", action="store_true", help="only use existing local feed caches"
    )
    parser.add_argument(
        "--self-test",
        action="store_true",
        help="real-only checks on cached sources; no fitting or Android writes",
    )
    args = parser.parse_args()
    for key in ("OMP_NUM_THREADS", "MKL_NUM_THREADS", "OPENBLAS_NUM_THREADS"):
        os.environ.setdefault(key, "2")
    local = ROOT / "local.json"
    if local.exists():
        config = read(local)
        python = Path(config["python"])
        if python.resolve() != Path(sys.executable).resolve():
            if os.environ.get("UTH_PIPELINE_CHILD"):
                raise RuntimeError("interpreter mismatch")
            return subprocess.call(
                [str(python), "-B", str(ROOT / "run_all.py"), *sys.argv[1:]],
                env=dict(os.environ, UTH_PIPELINE_CHILD="1", PYTHONUTF8="1"),
            )
        for path in config["packages"]:
            if not Path(path).is_dir():
                raise FileNotFoundError("local dependencies unavailable; see README")
            sys.path.append(path)
    if args.self_test:
        import unittest

        suite = unittest.TestSuite()
        for pattern in ("test_real.py", "test_intel.py"):
            suite.addTests(
                unittest.defaultTestLoader.discover(
                    str(ROOT / "tests"), pattern=pattern
                )
            )
        return (
            0 if unittest.TextTestRunner(verbosity=2).run(suite).wasSuccessful() else 1
        )
    with lock(ROOT / ".lock"):
        out = ROOT / "runs" / datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")
        out.mkdir(parents=True, exist_ok=False)
        started = time.monotonic()
        code = 1
        with (
            (out / "run.log").open("x", encoding="utf8") as log,
            redirect_stdout(Tee(sys.stdout, log)),
            redirect_stderr(Tee(sys.stderr, log)),
        ):
            print("run:", out)
            try:
                if args.refine:
                    from refine import experiment

                    code = experiment(out)
                elif args.url_qr:
                    from transfer import experiment

                    code = experiment(out, args.offline)
                else:
                    code = run(ROOT, out, args.offline)
            except ValueError as e:
                code = 2 if str(e).startswith("BLOCKED") else 1
                print("STOP", e)
            except Exception as e:
                import traceback

                print("FAILED", type(e).__name__)
                traceback.print_tb(e.__traceback__)
            finally:
                write(
                    out / "exit.json",
                    dict(code=code, elapsed_seconds=time.monotonic() - started),
                )
                print("exit:", code)
        return code


if __name__ == "__main__":
    raise SystemExit(main())
