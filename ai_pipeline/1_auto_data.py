"""Research-only passive feeds. Never resolve, visit or embed a listed destination."""

import csv
import heapq
import json
import math
import os
import re
import time
import urllib.request
from datetime import datetime, timezone
from urllib.parse import urlsplit

import cv2
import numpy as np
from PIL import Image
from common import ROOT, digest, encode, keep, read, write, check_file

OPEN = "https://raw.githubusercontent.com/openphish/public_feed/refs/heads/main/feed.txt"
HAUS = "https://urlhaus-api.abuse.ch/v2/files/exports/{key}/recent.csv"
DB = "Phishing-Database/Phishing.Database"
DB_HEAD = f"https://api.github.com/repos/{DB}/commits/master"
CHUNK = "phishing-links-ACTIVE/phishing-links-ACTIVE1.txt"
DB_RAW = f"https://raw.githubusercontent.com/{DB}/"
ENV_PATHS = (ROOT / ".env", ROOT.parent / ".env")
INTERVAL = {"openphish": 43200, "urlhaus": 300, "phishing_database": 3600}
MAX_INPUTS = 600  # deterministic per-provider bound on downstream all-pairs work
TERMS = {
    "openphish": "https://openphish.com/terms.html",
    "urlhaus": "https://urlhaus.abuse.ch/api/",
    "phishing_database": f"https://github.com/{DB}/blob/master/LICENSE",
}


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def auth_key():
    """Prefer process environment. Read one scalar only; never shell-expand .env."""
    value = os.environ.get("URLHAUS_AUTH_KEY", "").strip()
    if value:
        return value if re.fullmatch(r"[a-zA-Z0-9_-]{8,160}", value) else ""
    for path in ENV_PATHS:
        if not path.is_file() or path.is_symlink():
            continue
        try:
            with path.open("rb") as f:
                data = f.read(65537)
            if len(data) > 65536:
                continue
            for line in data.decode("utf-8-sig").splitlines():
                match = re.fullmatch(
                    r"""\s*(?:export\s+)?URLHAUS_AUTH_KEY\s*=\s*(['"]?)([a-zA-Z0-9_-]{8,160})\1\s*(?:#.*)?""",
                    line,
                )
                if match:
                    return match.group(2)
        except (UnicodeError, OSError):
            continue
    return ""


def active_feeds():
    return ("openphish", "urlhaus" if auth_key() else "phishing_database")


def _get(url, limit):
    req = urllib.request.Request(url, headers={"User-Agent": "UTH-Academic-Research/1"})
    with urllib.request.build_opener(NoRedirect()).open(req, timeout=25) as response:
        if response.status != 200 or response.geturl() != url:
            raise ValueError("unexpected response")
        data = response.read(limit + 1)
    if len(data) > limit:
        raise ValueError("oversized upstream file")
    return data


def _github(folder):
    # Ignore untrusted paths in repo metadata. Only fixed, HTTPS GitHub endpoints
    # and a 40-hex immutable revision may be used as download destinations.
    head = json.loads(_get(DB_HEAD, 2 * 1024**2))
    revision = head["sha"]
    if not re.fullmatch("[0-9a-f]{40}", revision):
        raise ValueError("invalid commit id")
    published = datetime.fromisoformat(head["commit"]["committer"]["date"])
    owner = DB_RAW + revision + "/"
    license_data = _get(owner + "LICENSE", 16 * 1024)
    if not license_data.startswith(b"MIT License") or b"Mitchell Krog" not in license_data:
        raise ValueError("review updated upstream license")
    keep(folder / (digest(license_data) + ".LICENSE.txt"), license_data)
    return owner + CHUNK, dict(
        commit=revision,
        published=published.isoformat(),
        license="MIT",
        license_sha256=digest(license_data),
        license_url=owner + "LICENSE",
        selection="active list chunk 1; lowest URL SHA-256 values",
    )


def _cached(name, folder, last):
    if last.get("status") != "VERIFIED" or last.get("terms") != TERMS[name]:
        raise ValueError("cache provider mismatch")
    if name == "phishing_database":
        commit = last.get("commit", "")
        license_sha = last.get("license_sha256", "")
        if not re.fullmatch("[0-9a-f]{40}", commit) or not re.fullmatch(
            "[0-9a-f]{64}", license_sha
        ):
            raise ValueError("invalid feed receipt")
        expected = DB_RAW + commit + "/" + CHUNK
        check_file(folder / (license_sha + ".LICENSE.txt"), license_sha)
        receipt = digest(encode(last))
        check_file(folder / "receipts" / (receipt + ".json"), receipt)
    else:
        expected = OPEN if name == "openphish" else HAUS
    if last.get("url") != expected or not re.fullmatch("[0-9a-f]{64}", last.get("sha256", "")):
        raise ValueError("invalid feed cache key")
    path = check_file(folder / last["sha256"], last["sha256"])
    if path.stat().st_size > 32 * 1024**2:
        raise ValueError("oversized feed cache")
    return path.read_bytes(), dict(last, cached=True)


def fetch(name, folder, offline=False):
    if name not in TERMS:
        raise ValueError("unknown feed")
    cache = folder / (name + ".json")
    last = read(cache) if cache.exists() else None
    period = INTERVAL[name]
    if last and (offline or 0 <= time.time() - last["timestamp"] < period):
        return _cached(name, folder, last)
    if offline:
        return None, dict(status="BLOCKED", reason="offline, no cache")
    key = auth_key() if name == "urlhaus" else ""
    if name == "urlhaus" and not key:
        return None, dict(status="BLOCKED", reason="missing URLHAUS_AUTH_KEY")
    metadata = {}
    try:
        if name == "phishing_database":
            url, metadata = _github(folder)
        else:
            url = OPEN if name == "openphish" else HAUS.format(key=key)
        raw = _get(url, 32 * 1024**2)
        if (key and key.encode() in raw) or not parse(name, raw):
            raise ValueError("invalid feed")
    except Exception as exc:
        # urllib errors can contain credentials. No URL, text or exception body in logs.
        return None, dict(status="BLOCKED", reason=type(exc).__name__)
    now = datetime.now(timezone.utc)
    entry = dict(
        status="VERIFIED",
        url=HAUS if name == "urlhaus" else url,
        terms=TERMS[name],
        scope="local noncommercial research only",
        downloaded=now.isoformat(),
        timestamp=now.timestamp(),
        sha256=digest(raw),
        **metadata,
    )
    keep(folder / entry["sha256"], raw)
    # Separate receipts because identical bytes can recur in newer commits.
    keep(folder / "receipts" / (digest(encode(entry)) + ".json"), encode(entry))
    write(cache, entry)
    return raw, entry


def parse(name, raw):
    if name not in TERMS:
        raise ValueError("unknown feed")
    lines = raw.decode("utf-8-sig").splitlines()
    if name == "urlhaus":
        # URLhaus: id, dateadded, url, url_status, last_online, threat, ...
        urls = (
            r[2]
            for r in csv.reader(line for line in lines if not line.startswith("#"))
            if len(r) >= 6 and r[0].isdigit() and r[5] == "malware_download"
        )
    else:
        urls = iter(lines)
    result = {}
    for url in urls:
        if len(url) > 4096 or any(c.isspace() or ord(c) < 32 or ord(c) == 127 for c in url):
            continue
        try:
            x = urlsplit(url)
            if x.scheme not in ("http", "https") or not x.hostname or x.username or x.password:
                continue
            x.hostname.encode("idna")
        except (UnicodeError, ValueError):
            continue
        result[url] = None
    selected = (
        result if len(result) <= MAX_INPUTS else heapq.nsmallest(MAX_INPUTS, result, key=digest)
    )
    return [
        dict(
            kind="url",
            text=url,
            label=1,
            synthetic=False,
            source=name,
            threat="malware_distribution" if name == "urlhaus" else "phishing",
            group_id="feed:" + digest(url),
            license=TERMS[name],
        )
        for url in selected
    ]


def feeds(folder, offline=False):
    items, info = [], {}
    providers = list(active_feeds())
    for name in providers:
        raw, entry = fetch(name, folder, offline)
        if name == "urlhaus" and raw is None:
            providers.append("phishing_database")
        rows = parse(name, raw) if raw else []
        items.extend(rows)
        info[name] = dict(
            entry,
            n=len(rows),
            raw_lines=len(raw.splitlines()) if raw else 0,
            max_inputs=MAX_INPUTS,
            labels={"1": len(rows)},
            task="malware_distribution" if name == "urlhaus" else "phishing",
        )
    return items, info


def validate_boxes(boxes):
    if not isinstance(boxes, list) or len(boxes) > 3:
        raise ValueError("QR needs 0..3 labeled boxes")
    cells = set()
    for box in boxes:
        if len(box) != 4 or any(type(v) not in (float, int) or not math.isfinite(v) for v in box):
            raise ValueError("bad normalized label")
        x, y, w, h = box
        cell = int(8 * x), int(8 * y)
        if (
            not (0 < w <= 1 and 0 < h <= 1 and w / 2 <= x <= 1 - w / 2 and h / 2 <= y <= 1 - h / 2)
            or cell in cells
        ):
            raise ValueError("invalid/overlapping grid labels")
        cells.add(cell)


def image_files(im, boxes, folder):
    validate_boxes(boxes)
    ok, buf = cv2.imencode(".png", im)
    if not ok:
        raise ValueError("PNG encoding failed")
    file = folder / (digest(im.tobytes()) + ".png")
    keep(file, buf.tobytes())
    keep(
        file.with_suffix(".txt"),
        "".join("0 " + " ".join(format(v, ".10g") for v in box) + "\n" for box in boxes).encode(),
    )
    return str(file.resolve())


def incoming(folder, images):
    """Read only an explicit, consented manifest; never crawl user pictures or messages."""
    file = folder / "samples.jsonl"
    if not file.exists():
        return []
    result = []
    for no, line in enumerate(file.read_text(encoding="utf-8-sig").splitlines(), 1):
        if not line.strip():
            continue
        try:
            row = json.loads(line)
            if (
                row.get("authorized") is not True
                or row.get("synthetic") is not False
                or row.get("anonymized") is not True
                or row.get("verified_label") is not True
            ):
                raise ValueError(
                    "require permission, natural source, anonymization and verified labels"
                )
            if any(
                not isinstance(row[k], str) or not row[k].strip() or len(row[k]) > 256
                for k in ("group_id", "license", "source")
            ):
                raise ValueError("metadata required")
            r = {k: row[k] for k in ("kind", "license", "source", "synthetic")}
            r["group_id"] = "external:" + digest(row["group_id"].strip())
            if r["kind"] == "sms":
                if (
                    row["task"] != "spam"
                    or type(row["label"]) is not int
                    or row["label"] not in (0, 1)
                ):
                    raise ValueError("not a spam/ham annotation")
                text = row["text"]
                if (
                    not isinstance(text, str)
                    or not text.strip()
                    or len(text.encode("utf-16-le")) > 8192
                ):
                    raise ValueError("invalid text")
                r.update(text=text, label=row["label"])
            elif r["kind"] == "qr":
                p = (folder / row["image"]).resolve()
                if not p.is_relative_to(folder.resolve()) or p.suffix.lower() not in (
                    ".jpg",
                    ".jpeg",
                    ".png",
                ):
                    raise ValueError("bad local path")
                if p.stat().st_size > 10 * 1024**2:
                    raise ValueError("image too big")
                with Image.open(p, formats=["JPEG", "PNG"]) as im:
                    if im.width * im.height > 12_000_000 or im.getexif().get(274, 1) != 1:
                        raise ValueError("image dimensions/orientation")
                    gray = cv2.resize(
                        np.asarray(im.convert("L")), (128, 128), interpolation=cv2.INTER_AREA
                    )
                boxes = row["boxes"]
                r.update(
                    image=image_files(gray, boxes, images), boxes=boxes, label=int(bool(boxes))
                )
            else:
                raise ValueError("unsupported label")
            result.append(r)
        except (KeyError, ValueError, TypeError, AttributeError, OSError, OverflowError):
            raise ValueError(
                f"invalid incoming record {no}; check schema, consent and label"
            ) from None
    return result


def augment(train, folder):
    """Legacy fixture helper only. Never called from the real-only workflow."""
    import qrcode

    generated = []
    for row in train:
        if row.get("part", "train") != "train" or row.get("replay") or row.get("synthetic"):
            continue
        common = dict(
            group_id=row["group_id"],
            source=row["source"],
            synthetic=True,
            augmented=True,
            part="train",
            license=row.get("license", "fixture"),
        )
        if row["kind"] == "qr":
            img = cv2.imread(row["image"], 0)
            if img is None:
                raise ValueError("missing training image")
            changed = cv2.GaussianBlur(img, (3, 3), 0.65)
            generated.append(
                dict(
                    common,
                    kind="qr",
                    image=image_files(changed, row["boxes"], folder),
                    boxes=row["boxes"],
                    label=row["label"],
                )
            )
            continue
        origin = digest(row["text"])
        common["parent"] = origin
        if row["kind"] == "url":
            # Preserve only a non-reversible local correlation ID. No host, path, token or brand.
            text = "https://demo.invalid/antoan/" + origin[:16]
            rng = np.random.default_rng(int(origin[:12], 16))
            code = qrcode.QRCode(box_size=3, border=4)
            code.add_data(text)
            code.make(fit=True)
            pixels = np.asarray(code.make_image().convert("L"))
            w = int(rng.integers(44, 96))
            x, y = rng.integers(0, 129 - w, size=2).tolist()
            scene = rng.integers(205, 256, (128, 128), dtype=np.uint8)
            for _ in range(8):
                ax, ay = rng.integers(0, 110, size=2).tolist()
                cv2.rectangle(scene, (ax, ay), (ax + 37, ay + 3), int(rng.integers(20, 180)), -1)
            scene[y : y + w, x : x + w] = cv2.resize(
                pixels, (w, w), interpolation=cv2.INTER_NEAREST
            )
            boxes = [[(x + w / 2) / 128, (y + w / 2) / 128, w / 128, w / 128]]
            generated.append(
                dict(
                    common, kind="qr", label=1, boxes=boxes, image=image_files(scene, boxes, folder)
                )
            )
            # A template variant is a robustness fixture, not an observed malware URL.
            variants = [text.replace("antoan", t) for t in ("@nt0@n", "a.n.t.o.a.n")]
        else:
            text = row["text"]
            # Do not generate routable links, numbers or new messages from a feed.
            if re.search(r"(?:https?://|www\.|[\w-]+\.[a-z]{2,}|@)", text, re.I):
                continue
            variants = [
                text.translate(str.maketrans("oOaA", "00@@")),
                re.sub(r"\b[a-zA-Z]{4,}\b", lambda m: ".".join(m[0]), text, count=1),
            ]
        for v in sorted(set(variants) - {text}):
            if len(v.encode("utf-16-le")) <= 8192:
                generated.append(
                    dict(
                        common,
                        kind=row["kind"],
                        label=row["label"],
                        text=v,
                        task="stress" if row["kind"] == "url" else "spam",
                    )
                )
    return generated
