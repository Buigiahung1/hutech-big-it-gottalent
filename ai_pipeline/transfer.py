"""Protocol 22: isolated, validation-only transfer. No reading holdout labels for training."""

from urllib.parse import urlsplit
import zipfile, re, random
from collections import Counter
import cv2
import numpy as np
import torch
from common import ROOT, stage, sha, read, write, digest, check_file
import inventory, model_training as mt, real_cycle as rc, export_models as export
from run_all import verify_seals, prior_batches, environment

DATA = ROOT / "data"
RAW = DATA / "public/research22"
OLD = ROOT / "runs/20261226T160414674517Z"
G = stage(2)
SEED = 42017
SOURCES = {
    "book.pdf": (
        "https://archive.org/download/alicesadventures00carr/alicesadventures00carr.pdf",
        "e343185cc7515334e3111d8efbcc254a193d080d5242eaf75ced04c65c0ed259",
    ),
    "tranco.zip": (
        "https://tranco-list.eu/top-1m.csv.zip",
        "b732900830eb2759de500b1b67d31312f9362cf0b2af518d95c6b90558b7b109",
    ),
}


def pages():
    import pypdfium2 as pdf

    detector = cv2.QRCodeDetector()
    rows = []
    with pdf.PdfDocument(str(RAW / "book.pdf")) as doc:
        for n in range(30, 300):
            page = doc[n]
            bitmap = page.render(scale=1, grayscale=True)
            pic = bitmap.to_numpy().copy()
            bitmap.close()
            page.close()
            if pic.std() < 12 or detector.detect(pic)[0]:
                continue
            gray = cv2.resize(pic, (128, 128), interpolation=cv2.INTER_AREA)
            path = stage(1).image_files(gray, [], RAW / "pages")
            rows.append(
                dict(
                    kind="qr",
                    source="archive.org/alicesadventures00carr",
                    license="public domain 1911 scan",
                    page=n + 1,
                    group_id="book:1911",
                    synthetic=False,
                    label=0,
                    boxes=[],
                    image=path,
                    part="train",
                )
            )
    return rows


def host(text):
    return (
        urlsplit(text if "://" in text else "//" + text)
        .hostname.encode("idna")
        .decode()
        .lower()
        .removeprefix("www.")
    )


def ids(text):
    # Host-only char tokens from the inherited table; never apply this encoding to SMS.
    return (3, *[4 + ord(c) for c in host(text)[:47]], *([0] * 47))[:48]


def domains(exclusion, positive):
    with zipfile.ZipFile(RAW / "tranco.zip") as z:
        with z.open("top-1m.csv") as stream:
            names = [next(stream).decode().strip().split(",")[1] for _ in range(100000)]
    random.Random(SEED).shuffle(names)
    blocked = set()
    for name in ("openphish", "phishing_database"):
        meta = read(OLD / "feeds.json")[name]
        raw = check_file(DATA / "feeds" / meta["sha256"], meta["sha256"])
        for s in raw.read_text(encoding="utf-8-sig").splitlines():
            blocked.add(G.domain(s))
    candidates = []
    for domain in names:
        if not re.fullmatch(r"[a-z0-9.-]+", domain) or G.domain(domain) in blocked:
            continue
        candidates.append(
            dict(
                kind="url",
                text=domain,
                source="Tranco",
                license="Tranco research",
                group_id="tranco:" + digest(domain),
                label=0,
                synthetic=False,
                weak_label=True,
            )
        )
        if len(candidates) == 3500:
            break
    eligible = G.clean(candidates, exclusion)
    used = {ids(x["text"]) for x in positive}
    accepted = []
    for r in eligible:
        key = ids(r["text"])
        if key in used:
            continue
        accepted.append(r)
        used.add(key)
        if len(accepted) == 900:
            break
    if len(accepted) != 900:
        raise ValueError("BLOCKED insufficient screened domains")
    return accepted


def host_rows(rows):
    unique = {}
    for r in rows:
        k = ids(r["text"])
        if k in unique and unique[k]["label"] != r["label"]:
            raise ValueError("host label collision")
        unique.setdefault(k, r)
    return list(unique.values())


def tensors(rows):
    return torch.tensor([ids(r["text"]) for r in rows]), torch.tensor(
        [r["label"] for r in rows], dtype=torch.float32
    )


def url_run(tr, va, out):
    net = mt.load_sms(ROOT / "models/backup_v1/sms_transformer.bin")
    baseline = mt.score("sms", net, tensors(va))
    folds = []
    for a, b in rc.windows(tr):
        if set(map(tuple, tensors(a)[0].tolist())) & set(
            map(tuple, tensors(b)[0].tolist())
        ):
            raise ValueError("URL window overlap")
        folds.append(mt.fit("sms", net, tensors(a), tensors(b)))
    final = mt.fit("sms", net, tensors(tr), tensors(va))
    torch.save(net.state_dict(), out / "url-only.pt")
    write(
        out / "host-contract.json",
        dict(
            encoding="lowercase IDNA host, strip www., CLS 3, ord+4, first 47, zero pad",
            length=48,
        ),
    )
    write(
        out / "url.json",
        dict(
            before=baseline,
            after=mt.score("sms", net, tensors(va), va),
            folds=folds,
            final=final,
            scope="proxy labels, separate domain classifier; neither phishing accuracy nor SMS",
            sha256=sha(out / "url-only.pt"),
        ),
    )


def qr_run(tr, va, out):
    path = check_file(
        OLD / "best.pt",
        "db398f5ecaa7dc09dad065a9b4daef6acaa2c7455493917f9ad0921bbd9fca08",
    )
    net = mt.load_qr(path)
    val = mt.dataset(va, "validation", ["qr"])["qr"]
    train = mt.dataset(tr, "train", ["qr"])["qr"]
    before = mt.score("qr", net, val)
    fit = mt.fit("qr", net, train, val)
    torch.save(net.state_dict(), out / "best.pt")
    measure_qr(net, tr, val, before, fit, out)


def measure_qr(net, tr, val, before, fit, out):
    target = out / "qr_yolo.tflite"
    with torch.no_grad():
        export._tflite(net, export.calibration(tr), target)
    from ai_edge_litert.interpreter import Interpreter

    interpreter = Interpreter(model_path=str(target), num_threads=1)
    interpreter.allocate_tensors()
    (i,) = interpreter.get_input_details()
    (o,) = interpreter.get_output_details()
    si, zi = i["quantization"]
    so, zo = o["quantization"]
    predictions = []
    for image in val[0].numpy():
        interpreter.set_tensor(
            i["index"],
            np.clip(np.rint(image[..., None] / si) + zi, -128, 127).astype(np.int8),
        )
        interpreter.invoke()
        predictions.append(
            (interpreter.get_tensor(o["index"])[0].astype(float) - zo) * so
        )
    pred = np.stack(predictions).transpose(0, 3, 1, 2)
    curve = [
        dict(threshold=t / 100, **mt.qr_metrics(pred, val[1].numpy(), t / 100))
        for t in range(1, 100)
    ]
    feasible = [r for r in curve if r["fpr"] <= 0.03 and r["tp"] > 0]
    selected = max(
        feasible,
        key=lambda r: (r["detections"]["f1"], r["recall"], -r["fpr"]),
        default=None,
    )
    write(out / "thresholds.json", curve)
    write(
        out / "qr.json",
        dict(
            before=before,
            fit=fit,
            int8_at_060=curve[59],
            selected=selected,
            sha256=sha(target),
            scope="validation only; no independent new holdout",
        ),
    )


def experiment(out, offline):
    torch.set_num_threads(2)
    torch.manual_seed(SEED)
    torch.use_deterministic_algorithms(True)
    cv2.setNumThreads(1)
    for name, (_, h) in SOURCES.items():
        check_file(RAW / name, h)
    write(out / "sources.json", SOURCES)
    write(out / "environment.json", environment())
    verify_seals(ROOT)
    old, _ = inventory.history_rows(DATA / "history/original")
    past, _ = prior_batches(DATA / "history/batches", G)
    gold = G.golden(DATA / "golden_test")
    index = G.Lookup(old + past + gold)
    a, b = [read(OLD / (k + ".json")) for k in ("train", "validation")]
    extra = G.clean(pages(), index)[:180]
    if len(extra) < 150:
        raise ValueError("BLOCKED insufficient negatives")
    # Same development partitions as before, never re-partition seen examples.
    clean = domains(index, [r for r in a + b if r["kind"] == "url"])
    neg, valneg = G._divide(clean, 0.15, SEED)
    tr = host_rows([r for r in a if r["kind"] == "url"] + neg)
    va = host_rows([r for r in b if r["kind"] == "url"] + valneg)
    if {ids(r["text"]) for r in tr} & {ids(r["text"]) for r in va}:
        raise ValueError("host overlap")
    qt = [r for r in a if r["kind"] == "qr"] + extra
    qv = [r for r in b if r["kind"] == "qr"]
    rc.require_real(qt + qv + tr + va)
    G.disjoint(qt + tr, qv + va, gold)
    write(
        out / "plan.json",
        dict(
            extra=len(extra),
            domains=len(clean),
            train=Counter(r["label"] for r in tr),
            validation=Counter(r["label"] for r in va),
            seed=SEED,
            thresholds="0.01..0.99 step .01; max detection F1 at image FPR <=.03, TP>0",
            publish=False,
            reason="No independent fresh test; domain tokenizer incompatible with SMS",
        ),
    )
    write(out / "train.json", qt + tr)
    write(out / "validation.json", qv + va)
    from run_all import disallow_reuse

    disallow_reuse(out, DATA / "history/batches", G, qt + tr, qv + va)
    verify_seals(ROOT)
    qr_run(qt, qv, out)
    url_run(tr, va, out)
    print("Research only. No new independent Golden. Production assets unchanged.")
    return 2
