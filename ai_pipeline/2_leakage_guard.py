"""Dataset guards run before augmentation and again on the final inputs.

No learned TF-IDF: true cosine of character trigram counts including unseen
features in both norms. History/holdouts are never used to fit a predictor.
"""

from collections import Counter, defaultdict
import hashlib
import ipaddress
import random
import re
import unicodedata
from urllib.parse import urlsplit
from pathlib import Path

import cv2
import numpy as np
from publicsuffix2 import PublicSuffixList
from scipy.sparse import csr_matrix
from sklearn.model_selection import GroupShuffleSplit

from common import check_file, digest, encode, keep, read, sha

PSL = PublicSuffixList()
KINDS = ("sms", "qr", "url")
PHASH_DISTANCE = 5


def domain(text):
    try:
        host = urlsplit(text if "://" in text else "//" + text).hostname
        if not host:
            return None
        host = host.rstrip(".").encode("idna").decode("ascii").lower()
        try:
            return str(ipaddress.ip_address(host))
        except ValueError:
            return PSL.get_sld(host, strict=True) or ".".join(host.split(".")[-2:])
    except (ValueError, UnicodeError):
        return None


def normalized(text):
    return " ".join(unicodedata.normalize("NFKC", text).casefold().split())


def hamming_codes(im):
    result = []
    for frame in (im, 255 - im):
        dct = cv2.dct(cv2.resize(frame, (32, 32), interpolation=cv2.INTER_AREA).astype(np.float32))[
            :8, :8
        ]
        result.append(int.from_bytes(np.packbits(dct > np.median(dct)).tobytes(), "big"))
    return tuple(result)


def fingerprint(row):
    k = row["kind"]
    keys = {"group:" + row["group_id"]}
    ph = ()
    if k == "qr":
        p = Path(row["image"])
        raw = p.read_bytes()
        im = cv2.imdecode(np.frombuffer(raw, np.uint8), 0)
        if im is None or im.shape != (128, 128):
            raise ValueError("invalid stored QR")
        keys.add("pixels:" + digest(im.tobytes()))
        ph = hamming_codes(im)
        text = ""
    else:
        text = normalized(row["text"])
        if not text:
            raise ValueError("empty sample")
        raw = row["text"].encode()
        keys.add("normalized:" + digest(text))
        if k == "sms":
            from model_training import ids

            keys.add("tokens:" + digest(encode(ids(row["text"]))))
            for link in re.findall(r"(?:https?://|www\.)\S+", text):
                host = domain(link)
                if host:
                    keys.add("domain:" + host)
        elif k == "url":
            host = domain(text)
            if host:
                keys.add("domain:" + host)
        else:
            raise ValueError("unknown task")
    keys.add("md5:" + hashlib.md5(raw, usedforsecurity=False).hexdigest())
    keys.add("sha:" + digest(raw))
    return keys, ph, text


def _matrix(strings, vocab, create):
    # Include all grams in each norm, even if absent from the probe set.
    starts, cols, values = [0], [], []
    for s in strings:
        s = "^" + s + "$"
        counts = Counter(zip(s, s[1:], s[2:]))
        norm = sum(c * c for c in counts.values()) ** 0.5
        for gram, n in counts.items():
            col = vocab.setdefault(gram, len(vocab)) if create else vocab.get(gram)
            if col is not None:
                cols.append(col)
                values.append(n / norm)
        starts.append(len(cols))
    return csr_matrix((values, cols, starts), shape=(len(strings), len(vocab)), dtype=np.float64)


def similar(probes, reference):
    if not probes or not reference:
        return
    vocab = {}
    x = _matrix(probes, vocab, True)
    for start in range(0, len(reference), 1024):
        y = _matrix(reference[start : start + 1024], vocab, False)
        for i in range(0, len(probes), 512):
            scores = (x[i : i + 512] @ y.T).tocoo()
            keepers = scores.data > 0.90
            yield from zip(
                (scores.row[keepers] + i).tolist(), (scores.col[keepers] + start).tolist()
            )


class Lookup:
    def __init__(self, rows):
        self.keys = set()
        self.images = []
        self.text = []
        for row in rows:
            # A component can absorb a group whose only original was then
            # deduplicated. Exclude its other members even in later runs.
            self.keys.update("group:" + g for g in row.get("aliases", ()))
            keys, ph, text = fingerprint(row)
            self.keys.update(keys)
            if ph:
                self.images.extend(ph)
            if text:
                self.text.append(text)

    def hits(self, rows):
        bad = set()
        probes = []
        ix = []
        for i, row in enumerate(rows):
            keys, ph, text = fingerprint(row)
            if (
                keys & self.keys
                or any("group:" + g in self.keys for g in row.get("aliases", ()))
                or any((a ^ b).bit_count() <= PHASH_DISTANCE for a in ph for b in self.images)
            ):
                bad.add(i)
            elif text:
                probes.append(text)
                ix.append(i)
        if probes:
            for i, _ in similar(probes, self.text):
                bad.add(ix[i])
        return bad


def clean(rows, history):
    """Block entire contaminated connected components, not just matching rows."""
    if not rows:
        return []
    parent = list(range(len(rows)))

    def root(i):
        while parent[i] != i:
            parent[i] = parent[parent[i]]
            i = parent[i]
        return i

    def join(i, j):
        a, b = root(i), root(j)
        parent[max(a, b)] = min(a, b)

    index, images, strings, ix = {}, [], [], []
    drop = set()
    conflicts = set()
    for i, row in enumerate(rows):
        if row["kind"] == "url" and not domain(row["text"]):
            raise ValueError("invalid URL")
        keys, ph, text = fingerprint(row)
        for key in keys:
            j = index.setdefault(key, i)
            join(i, j)
            if i != j and key.startswith(("normalized:", "md5:", "sha:", "pixels:", "tokens:")):
                if rows[j]["label"] != row["label"] or rows[j].get("boxes") != row.get("boxes"):
                    conflicts.add(i)
                drop.add(i)
        if ph:
            for j, prev in images:
                if any((a ^ b).bit_count() <= PHASH_DISTANCE for a in ph for b in prev):
                    join(i, j)
                    drop.add(i)
                    if rows[j]["label"] != row["label"]:
                        conflicts.add(i)
            images.append((i, ph))
        elif text:
            strings.append(text)
            ix.append(i)
    for a, b in similar(strings, strings):
        if a > b:
            join(ix[a], ix[b])
            drop.add(ix[a])
            if rows[ix[a]]["label"] != rows[ix[b]]["label"]:
                conflicts.add(ix[a])
    prior = history if isinstance(history, Lookup) else Lookup(history)
    invalid = {root(i) for i in prior.hits(rows)}
    if any(root(i) not in invalid for i in conflicts):
        raise ValueError("conflicting duplicate labels; quarantine and review batch")
    # Keep all original group aliases in exclusion keys even when merged.
    aliases = defaultdict(set)
    for i, r in enumerate(rows):
        aliases[root(i)].add(r["group_id"])
    return [
        dict(r, group_id=rows[root(i)]["group_id"], aliases=sorted(aliases[root(i)]))
        for i, r in enumerate(rows)
        if root(i) not in invalid and i not in drop
    ]


def disjoint(train, val, gold):
    for name, left, right in (
        ("train/validation", train, val),
        ("train/golden", train, gold),
        ("validation/golden", val, gold),
    ):
        if left and right and Lookup(left).hits(right):
            raise ValueError("INVALID hash, feature, domain, group or near-overlap " + name)
    if any(r.get("synthetic") or r.get("replay") or r.get("augmented") for r in val + gold):
        raise ValueError("INVALID synthetic or replay outside train")


def signatures(rows):
    result = []
    for r in rows:
        content = dict(r)
        if r["kind"] == "qr":
            # Identify image bytes and annotations, never a transient run directory.
            content["image"] = sha(Path(r["image"]))
        result.append(
            dict(
                group_id=r["group_id"],
                kind=r["kind"],
                row=digest(encode(content)),
                hashes=sorted(fingerprint(r)[0]),
                image=content.get("image"),
            )
        )
    return result


def golden(folder):
    all_rows = []
    for k in KINDS:
        dest = folder / k
        seal = folder.parent / ("golden-" + k + ".sha256")
        if not dest.exists() and not seal.exists():
            continue
        if not seal.is_file() or not (dest / "rows.json").is_file():
            raise ValueError("INVALID incomplete golden lock")
        manifest = read(check_file(dest / "manifest.json", seal.read_text("ascii")))
        rows = read(check_file(dest / "rows.json", manifest["sha256"]))
        if manifest["inputs"] != signatures(rows) or any(r["kind"] != k for r in rows):
            raise ValueError("INVALID changed golden input")
        all_rows.extend(rows)
    return all_rows


def _divide(rows, size, seed):
    if len({r["group_id"] for r in rows}) < 2:
        raise ValueError("BLOCKED not enough independent groups")
    # A plain split can put *zero* positive QR groups in validation. Use only
    # group labels (never model outcomes) to stratify when groups are pure.
    labels = defaultdict(set)
    for r in rows:
        labels[r["group_id"]].add((r["kind"], r["label"]))
    if all(len(v) == 1 for v in labels.values()) and len({r["kind"] for r in rows}) == 1:
        from sklearn.model_selection import StratifiedShuffleSplit

        ids = sorted(labels)
        y = [next(iter(labels[g]))[1] for g in ids]
        count = int(np.ceil(len(ids) * size))
        if len(set(y)) == 2 and min(Counter(y).values()) >= 2 and min(count, len(ids) - count) >= 2:
            splitter = StratifiedShuffleSplit(n_splits=1, test_size=size, random_state=seed)
            _, ix = next(splitter.split(ids, y))
            selected = {ids[i] for i in ix}
            return (
                [r for r in rows if r["group_id"] not in selected],
                [r for r in rows if r["group_id"] in selected],
            )
    splitter = GroupShuffleSplit(n_splits=1, test_size=size, random_state=seed)
    train, held = next(splitter.split(rows, groups=[r["group_id"] for r in rows]))
    return [rows[i] for i in train], [rows[i] for i in held]


def split(rows, folder, seed):
    locked = golden(folder)
    previous = {r["kind"] for r in locked}
    fresh = [r for r in rows if r["kind"] not in previous]
    new = []
    if fresh:
        _, new = _divide(fresh, 0.20, seed)
    test_ids = {r["group_id"] for r in new}
    if any(r["kind"] in previous and r["group_id"] in test_ids for r in rows):
        raise ValueError("INVALID mixed previously locked task group")
    remain = [r for r in rows if r["group_id"] not in test_ids]
    tr, va = _divide(remain, 0.15, seed + 1) if remain else ([], [])
    disjoint(tr, va, locked + new)
    for k in {r["kind"] for r in fresh}:
        for part in [tr, va, new]:
            labels = {r["label"] for r in part if r["kind"] == k}
            if not labels or (k != "url" and labels != {0, 1}):
                raise ValueError("BLOCKED insufficient label coverage for fixed split: " + k)
    for k in sorted({r["kind"] for r in new}):
        dest = folder / k
        records = []
        for item in new:
            if item["kind"] != k:
                continue
            r = dict(item)
            if k == "qr":
                src = Path(r["image"])
                img = dest / "images" / (sha(src) + ".png")
                keep(img, src.read_bytes())
                keep(img.with_suffix(".txt"), src.with_suffix(".txt").read_bytes())
                r["image"] = str(img.resolve())
            records.append(r)
        keep(dest / "rows.json", encode(records))
        manifest = encode(
            dict(
                seed=seed, fraction=0.2, sha256=sha(dest / "rows.json"), inputs=signatures(records)
            )
        )
        keep(dest / "manifest.json", manifest)
        keep(folder.parent / ("golden-" + k + ".sha256"), digest(manifest).encode())
    return (
        [dict(r, part="train") for r in tr],
        [dict(r, part="validation") for r in va],
        golden(folder),
    )


def replay(train, prior, val, gold, seed, *, real_only=False):
    # 1 old per 3 new = 25% of the resulting training examples per task.
    extra = []
    rng = random.Random(seed)
    protected = Lookup(val + gold)
    for kind in ("sms", "qr"):
        count = round(sum(r["kind"] == kind for r in train) / 3)
        if not count:
            continue
        rows = [r for r in prior if r["kind"] == kind and r.get("part") == "train"]
        if real_only:
            rows = [r for r in rows if r.get("synthetic") is False and not r.get("augmented")]
        hits = protected.hits(rows)
        choices = [r for i, r in enumerate(rows) if i not in hits]
        if real_only:
            count = min(count, len(choices))
        if len(choices) < count:
            raise ValueError("BLOCKED insufficient unique replay pool: " + kind)
        extra.extend(dict(r, replay=True) for r in rng.sample(choices, count))
    return extra
