"""Commit a verified 3-file pack, with recovery after interrupted publication."""

import uuid
from common import PACK, atomic, check_file, encode, keep, read, sha, write


def hashes(assets):
    if any((assets / name).is_symlink() for name in PACK):
        raise ValueError("symlink in target assets")
    return {n: sha(assets / n) for n in PACK if (assets / n).exists()}


def recover(assets, state):
    journal = state / "pending.json"
    if not journal.exists():
        return
    tx = read(journal)
    if (
        tx["assets"] != str(assets.resolve())
        or uuid.UUID(hex=tx["id"]).hex != tx["id"]
        or set(tx["next"]) != set(PACK)
        or not set(tx["before"]).issubset(PACK)
    ):
        raise ValueError("transaction belongs to another Android project")
    previous = tx["before"]
    backup = state / "backups" / tx["id"]
    if read(backup / "manifest.json") != tx:
        raise ValueError("inconsistent pending transaction")
    for name in PACK:
        p = assets / name
        current = sha(p) if p.exists() else None
        if current == previous.get(name):
            continue
        if current != tx["next"][name] or p.is_symlink():
            raise ValueError("refusing to overwrite externally modified asset")
        if name in previous:
            atomic(p, check_file(backup / name, previous[name]).read_bytes())
        else:
            p.unlink()  # only our newly-created file, exact SHA checked above
    if hashes(assets) != previous:
        raise ValueError("rollback incomplete")
    active = state / "active.json"
    if tx["prior"] is None:
        active.unlink(missing_ok=True)
    else:
        write(active, tx["prior"])
    journal.unlink()


def publish(candidate, assets, state, before, expected):
    recover(assets, state)
    if set(expected) != set(PACK) or hashes(assets) != before:
        raise ValueError("missing artifact or Android assets changed concurrently")
    if before and set(before) != set(PACK):
        raise ValueError("partial previous pack: refusing to overwrite")
    uid = uuid.uuid4().hex
    backup = state / "backups" / uid
    for name in PACK:
        check_file(candidate / name, expected[name])
        if name in before:
            keep(backup / name, check_file(assets / name, before[name]).read_bytes())
    record = state / "active.json"
    tx = dict(
        assets=str(assets.resolve()),
        id=uid,
        before=before,
        next=expected,
        prior=read(record) if record.is_file() else None,
    )
    keep(backup / "manifest.json", encode(tx))
    write(state / "pending.json", tx)
    try:
        for name in PACK:
            atomic(assets / name, check_file(candidate / name, expected[name]).read_bytes())
        if hashes(assets) != expected:
            raise ValueError("post-copy checksum mismatch")
        write(
            record,
            dict(
                run=candidate.name,
                sha256=expected,
                backup=uid,
                evaluation=sha(candidate / "evaluation.json")
                if (candidate / "evaluation.json").exists()
                else None,
            ),
        )
        (state / "pending.json").unlink()
    except BaseException:
        recover(assets, state)
        raise


def promote(candidate, assets, state, before, report):
    if report.get("approved") is not True or report.get("reasons") != []:
        raise ValueError("rejected candidate")
    import model_training as mt
    from export_models import Exported

    if (
        report != read(candidate / "evaluation.json")
        or report["run"] != candidate.name
        or report["sha256"] != mt.hashes(candidate)
    ):
        raise ValueError("evaluation or artifact mismatch")
    for split in ("validation", "golden"):
        scores = report[split]
        if set(scores) != {"sms", "qr"} or mt.gate(split, scores):
            raise ValueError("quality gate failed")
    Exported(candidate)
    apk = read(candidate / "apk.json")
    check_file(candidate / "app-debug.apk", apk["apk_sha256"])
    if apk["assets"] != {name: report["sha256"][name] for name in PACK}:
        raise ValueError("model pack differs from verified APK")
    publish(candidate, assets, state, before, {name: report["sha256"][name] for name in PACK})


if __name__ == "__main__":
    raise SystemExit("Use python run_all.py: this module does not publish arbitrary checkpoints.")
