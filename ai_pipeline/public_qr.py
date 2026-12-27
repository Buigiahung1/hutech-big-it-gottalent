"""Verified photo subset of the ZXing black-box corpus; never decode or open payloads."""

from collections import Counter
from datetime import datetime, timezone
import os
from pathlib import Path
import re
import tempfile
import urllib.request
import zipfile

import cv2
import numpy as np
from common import ROOT, check_file, digest, encode, keep, read, sha, stage, write

REV = "9ffe6068c4d625d43d137f3dbac864336a472a02"
ARCHIVE = "33fd06c9822dcbe55ffbddb4f9f4c4ee89c1d18b53708f2e4e41c9577c29a8e6"
LICENSE = "3f62881f0566227a24b12e5a754cc79f39aaa94883038e95c94812e1f50af42f"
URL = "https://codeload.github.com/zxing/zxing/zip/" + REV
REPOSITORY = "https://github.com/zxing/zxing/tree/" + REV + "/core/src/test/resources/blackbox"
# Pixel bounds reviewed from the pinned 240x240 T-shirt photographs (x0,y0,x1,y1).
# Correct 3 visibly inaccurate proposals and keep the miss, not as a negative.
REVIEWED = {
    "qrcode-4/17": (43, 40, 202, 205),
    "qrcode-4/13": (49, 38, 195, 184),
    "qrcode-4/24": (50, 46, 176, 183),
    "qrcode-4/26": (51, 48, 201, 199),
}


def fetch(root, offline):
    cfg = read(ROOT / "local.json") if (ROOT / "local.json").exists() else {}
    cache = Path(cfg.get("qr_cache", root / "raw"))
    path = cache / "zxing.zip"
    if not path.is_file():
        if offline:
            raise ValueError("BLOCKED ZXing unavailable offline")
        cache.mkdir(parents=True, exist_ok=True)
        with urllib.request.build_opener(stage(1).NoRedirect()).open(URL, timeout=90) as reply:
            with tempfile.NamedTemporaryFile(dir=cache, delete=False) as f:
                tmp = Path(f.name)
                try:
                    while chunk := reply.read(1024 * 1024):
                        f.write(chunk)
                        if f.tell() > 160 * 1024 * 1024:
                            raise ValueError("ZXing archive size changed")
                    f.close()
                    check_file(tmp, ARCHIVE)
                    os.replace(tmp, path)
                finally:
                    f.close()
                    tmp.unlink(missing_ok=True)
    check_file(path, ARCHIVE)
    keep(
        root / "source.json",
        encode(
            dict(
                url=URL,
                revision=REV,
                sha256=ARCHIVE,
                license_sha256=LICENSE,
                archive=str(path.resolve()),
                downloaded=datetime.fromtimestamp(path.stat().st_mtime, timezone.utc).isoformat(),
            )
        ),
    )
    return path


def selected(ref):
    # Predefined after visual review of the contact sheets, not model performance.
    match = re.fullmatch(r"(qrcode|ean13)-([1-6])/(\d+)", ref)
    if not match:
        return False
    category, series, number = match.groups()
    if category == "ean13":
        return int(series) <= 4
    return (
        series in {"3", "4"}
        or (series in {"1", "5"} and int(number) <= 15)
        or (series == "2" and int(number) in {4, 5, 6, 28})
    )


def collect(root, offline=False):
    root.mkdir(parents=True, exist_ok=True)
    archive = fetch(root, offline)
    detection = cv2.QRCodeDetector()
    rows = []
    counts = Counter()
    prefix = f"zxing-{REV}/core/src/test/resources/blackbox/"
    with zipfile.ZipFile(archive) as z:
        lic = z.read("zxing-" + REV + "/LICENSE")
        if digest(lic) != LICENSE:
            raise ValueError("ZXing license drift")
        keep(root / "LICENSE", lic)
        for file in sorted(z.namelist()):
            if not file.startswith(prefix) or not file.endswith(".png"):
                continue
            ref = file[len(prefix) : -4]
            if not selected(ref):
                continue
            positive = ref.startswith("qrcode-")
            payload = z.read(file[:-4] + ".txt").strip()
            if not payload:
                raise ValueError("missing ZXing expected payload")
            raw = z.read(file)
            gray = cv2.imdecode(np.frombuffer(raw, np.uint8), cv2.IMREAD_GRAYSCALE)
            h, w = gray.shape
            ok, points = detection.detect(gray)
            counts["detected" if ok else "miss"] += 1
            boxes = []
            if positive:
                if ref in REVIEWED:
                    if (h, w) != (240, 240):
                        raise ValueError("reviewed QR dimensions changed")
                    left, top, right, bottom = REVIEWED[ref]
                    how = "reviewed"
                elif ok:
                    x, y = points.reshape(-1, 2).T
                    left, top, right, bottom = (
                        max(0, float(x.min())),
                        max(0, float(y.min())),
                        min(w, float(x.max())),
                        min(h, float(y.max())),
                    )
                    how = "opencv-reviewed"
                else:
                    raise ValueError("BLOCKED positive image requires box review: " + ref)
                counts["positive_missed"] += int(not ok)
                boxes = [
                    [
                        (left + right) / (2 * w),
                        (top + bottom) / (2 * h),
                        (right - left) / w,
                        (bottom - top) / h,
                    ]
                ]
            else:
                # EAN-13 reference + inspected frame, not merely an absent detection.
                how = "verified-ean13-no-qr"
                counts["negative_verified"] += 1
                counts["negative_detector_fp"] += int(ok)
            counts[how] += 1
            clean = cv2.resize(gray, (128, 128), interpolation=cv2.INTER_AREA)
            image = stage(1).image_files(clean, boxes, root / "normalized")
            rows.append(
                dict(
                    kind="qr",
                    ref=ref,
                    source="ZXing/blackbox",
                    license="Apache-2.0",
                    synthetic=False,
                    label=int(positive),
                    boxes=boxes,
                    image=image,
                    group_id="zxing:" + digest(payload),
                    annotation=how,
                    source_sha256=digest(raw),
                    normalized_sha256=sha(Path(image)),
                    yolo_sha256=sha(Path(image).with_suffix(".txt")),
                )
            )
    if len(rows) != 263 or counts["negative_verified"] != 139:
        raise ValueError("unexpected pinned ZXing selection")
    report = dict(
        status="VERIFIED",
        url=REPOSITORY,
        license="Apache-2.0",
        revision=REV,
        sha256=ARCHIVE,
        labels=Counter(x["label"] for x in rows),
        groups=len({x["group_id"] for x in rows}),
        n=len(rows),
        opencv=cv2.__version__,
        **counts,
    )
    keep(root / "rows.json", encode(rows))
    write(root / "report.json", report)
    return rows, report
