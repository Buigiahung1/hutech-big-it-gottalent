"""Vietnamese, consented, de-identified native SMS. Do not trust file hash as novelty."""

from collections import Counter
from datetime import datetime, timezone
import os
import re
from pathlib import Path

from common import check_file, digest, keep, sha, write, read, encode

REPO = "trannguyenthaituan/vietnamese_sms_dataset"
REV = "a90e2bd7e8df2376939658075ba8094dcee488ad"
SHA = "8a29d50a6335c8938b8beef0a3daf57d276e880244394da453bc656f5a4c7847"
URL = f"https://huggingface.co/datasets/{REPO}/resolve/{REV}/full_dataset.csv"


def line_digest(path):
    return digest(path.read_bytes().replace(b"\r\n", b"\n"))


def update(root, offline, load_dataset, hf_hub_download):
    """Track the same publisher, never auto-admit arbitrary HF repositories.

    Pin the resolved revision before reading files. Only the publisher's train
    file can supply new records. Changes in the consent or label contract stop
    ingestion; a different filename or a new byte digest alone proves nothing.
    """
    from huggingface_hub import HfApi

    head = root / "latest.json"
    if offline:
        if not head.is_file():
            return [], dict(status="offline-pinned", revision=REV)
        entry = read(head)
    else:
        info = HfApi(token=False).dataset_info(REPO, files_metadata=True, timeout=15)
        if (
            info.gated
            or info.private
            or info.card_data.license != "cc-by-4.0"
            or not re.fullmatch("[0-9a-f]{40}", info.sha)
        ):
            return [], dict(status="BLOCKED changed access or license")
        if info.sha == REV:
            entry = dict(status="current-pinned", revision=REV)
            write(head, entry)
            return [], entry
        files = {f.rfilename: f for f in info.siblings}
        if any(
            k not in files or not (0 < files[k].size <= 16 * 1024**2)
            for k in ("README.md", "train.csv")
        ):
            return [], dict(status="BLOCKED metadata/size", revision=info.sha)
        folder = root / "revisions" / info.sha
        for name in ("README.md", "train.csv"):
            remote = Path(
                hf_hub_download(
                    repo_id=REPO,
                    repo_type="dataset",
                    filename=name,
                    revision=info.sha,
                    token=False,
                    cache_dir=str(root / "hub"),
                )
            )
            if remote.stat().st_size != files[name].size:
                raise ValueError("changed HF snapshot size")
            keep(folder / name, remote.read_bytes())
        entry = dict(
            status="downloaded",
            revision=info.sha,
            license="CC-BY-4.0",
            sha256=sha(folder / "train.csv"),
            card=sha(folder / "README.md"),
            downloaded=datetime.now(timezone.utc).isoformat(),
        )
        if not (folder / "receipt.json").exists():
            keep(folder / "receipt.json", encode(entry))
        recorded = read(folder / "receipt.json")
        if any(entry[k] != recorded[k] for k in ("sha256", "card", "license", "revision")):
            raise ValueError("changed HF revision")
        entry = recorded
    rev = entry["revision"]
    if rev == REV:
        return [], entry
    if not re.fullmatch("[0-9a-f]{40}", rev):
        raise ValueError("invalid HF revision")
    folder = root / "revisions" / rev
    if read(folder / "receipt.json") != entry:
        raise ValueError("HF update receipt mismatch")
    card = check_file(folder / "README.md", entry["card"]).read_text(encoding="utf8").lower()
    if not all(
        s in card
        for s in (
            "cc-by-4.0",
            "not ai-generated",
            "not translated",
            "informed consent",
            "anonymization",
            "0` = legitimate",
            "1` = spam/scam",
        )
    ):
        return [], dict(entry, status="BLOCKED provenance contract changed")
    src = check_file(folder / "train.csv", entry["sha256"])
    ds = load_dataset(
        "csv",
        data_files={"train": str(src)},
        split="train",
        token=False,
        cache_dir=str(root / "parsed"),
    )
    result = []
    for r in ds:
        text = r.get("message")
        if (
            r.get("label") not in (0, 1)
            or not isinstance(text, str)
            or not text.strip()
            or len(text.encode("utf-16-le")) > 8192
            or re.search(r"(?:\d[ .-]?){9}|\S+@\S+\.\S+", text)
        ):
            return [], dict(entry, status="BLOCKED review schema or privacy")
        template = re.sub(r"\d+", "#", " ".join(text.casefold().split()))
        result.append(
            dict(
                kind="sms",
                task="spam",
                source=REPO,
                license="CC-BY-4.0",
                synthetic=False,
                revision=rev,
                text=text,
                label=int(r["label"]),
                group_id="hf-template:" + digest(template),
            )
        )
    write(head, entry)
    return result, entry


def collect(root, offline=False):
    os.environ.setdefault("HF_HOME", str(root / "cache"))
    os.environ["HF_HUB_DISABLE_IMPLICIT_TOKEN"] = "1"
    os.environ["HF_HUB_DISABLE_TELEMETRY"] = "1"
    os.environ["HF_DATASETS_DISABLE_PROGRESS_BARS"] = "1"
    from datasets import load_dataset
    from huggingface_hub import hf_hub_download

    src = root / "raw" / "full_dataset.csv"
    if not src.exists():
        if offline:
            raise ValueError("BLOCKED no verified HF CSV in offline store")
        remote = Path(
            hf_hub_download(
                repo_id=REPO,
                repo_type="dataset",
                filename="full_dataset.csv",
                revision=REV,
                token=False,
                cache_dir=str(root / "hub"),
            )
        )
        if sha(remote) != SHA:
            raise ValueError("HF dataset digest mismatch")
        keep(src, remote.read_bytes())
    check_file(src, SHA)
    # Hugging Face's CSV reader is used on an immutable local artifact only.
    ds = load_dataset(
        "csv",
        data_files={"full": str(src)},
        split="full",
        token=False,
        cache_dir=str(root / "parsed"),
    )
    rows = []
    for r in ds:
        s = r["message"]
        if r["label"] not in (0, 1) or not isinstance(s, str) or not s.strip():
            raise ValueError("unexpected source schema")
        rows.append(
            dict(
                kind="sms",
                task="spam",
                synthetic=False,
                source=REPO,
                license="CC-BY-4.0",
                label=r["label"],
                text=s,
                group_id="hf:" + digest(str(r["message_id"])),
                revision=REV,
            )
        )
    if len(rows) != 2991:
        raise ValueError("unexpected number of messages")
    try:
        added, latest = update(root, offline, load_dataset, hf_hub_download)
    except (OSError, TimeoutError) as e:
        added, latest = [], dict(status="BLOCKED", reason=type(e).__name__)
    rows.extend(added)
    report = dict(
        status="VERIFIED",
        source=REPO,
        revision=REV,
        url=URL,
        license="CC-BY-4.0",
        license_url="https://creativecommons.org/licenses/by/4.0/",
        sha256=sha(src),
        normalized_sha256=line_digest(src),
        latest=latest,
        update_candidates=len(added),
        authors="Tran Nguyen Thai Tuan et al.",
        n=len(rows),
        labels=Counter(r["label"] for r in rows),
        downloaded=datetime.fromtimestamp(src.stat().st_mtime, timezone.utc).isoformat(),
        scope="Baseline mirror is audit-only; newer verified train revisions still require historical exclusion.",
    )
    write(root / "report.json", report)
    return rows, report
