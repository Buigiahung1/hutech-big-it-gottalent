"""Local, immutable files and explicit module loading for the four numbered stages."""

import hashlib
import importlib
import json
import os
from pathlib import Path
import tempfile

ROOT = Path(__file__).resolve().parent
PROJECT = ROOT.parent
PACK = ("scam_nlp.onnx", "tokenizer.json", "qr_yolo.tflite")
STAGES = ("1_auto_data", "2_leakage_guard", "3_continual_train", "4_auto_deploy_android")


def stage(n):
    return importlib.import_module(STAGES[n - 1])


def digest(data):
    return hashlib.sha256(data.encode() if isinstance(data, str) else data).hexdigest()


def sha(path):
    with Path(path).open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def encode(obj):
    return json.dumps(
        obj, sort_keys=True, ensure_ascii=False, allow_nan=False, separators=(",", ":")
    ).encode("utf8")


def read(path):
    return json.loads(Path(path).read_bytes())


def atomic(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as f:
        tmp = Path(f.name)
        try:
            f.write(data)
            f.flush()
            os.fsync(f.fileno())
        except BaseException:
            f.close()
            tmp.unlink(missing_ok=True)
            raise
    try:
        os.replace(tmp, path)
    finally:
        tmp.unlink(missing_ok=True)


def write(path, obj):
    atomic(path, encode(obj))


def keep(path, data):
    if path.is_symlink():
        raise ValueError("refusing symlink in local store")
    if path.exists():
        if sha(path) != digest(data):
            raise ValueError("immutable history/backup differs: " + path.name)
    else:
        atomic(path, data)


def check_file(path, expected):
    if not path.is_file() or path.is_symlink() or sha(path) != expected:
        raise ValueError("missing or altered pinned file: " + path.name)
    return path
