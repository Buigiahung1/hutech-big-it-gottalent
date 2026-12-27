"""Validation-only continuation. Never promote a host encoder as an SMS model."""

import torch
import numpy as np
from common import ROOT, read, write, sha, check_file
import transfer as t
import model_training as mt
from run_all import prior_batches, verify_seals, environment

BASE = ROOT / "runs/20261226T162304572534Z"


def url(train, val, out):
    net = mt.load_sms(ROOT / "models/backup_v1/sms_transformer.bin")
    ck = check_file(
        BASE / "url-only.pt",
        "bd886491529d679a6a53b56ba223e013d7a7ad7304b32170fc73922ba33f5f0e",
    )
    net.load_state_dict(torch.load(ck, weights_only=True, map_location="cpu"))
    x, y = t.tensors(train)
    vx, vy = t.tensors(val)
    assert not set(map(tuple, x.tolist())) & set(map(tuple, vx.tolist()))
    before = mt.score("sms", net, (vx, vy))
    # Remove inherited spam prior and scale without discarding encoder weights.
    with torch.no_grad():
        logits = net.eval()(x)
        scale = logits.std().clamp_min(1)
        net.out.weight.div_(scale)
        net.out.bias.sub_(logits.mean()).div_(scale)
    opt = torch.optim.AdamW(
        [
            {"params": net.out.parameters(), "lr": 0.006},
            {
                "params": [
                    p for n, p in net.named_parameters() if not n.startswith("out.")
                ],
                "lr": 0.0005,
            },
        ]
    )
    trace = []
    for epoch in range(12):
        net.train()
        losses = []
        for batch in torch.randperm(len(x)).split(48):
            opt.zero_grad()
            loss = mt.objective("sms", net(x[batch]), y[batch])
            loss.backward()
            torch.nn.utils.clip_grad_norm_(net.parameters(), 1, error_if_nonfinite=True)
            opt.step()
            losses.append(loss.item())
        trace.append(float(np.mean(losses)))
    net.eval()
    with torch.no_grad():
        scores = net(vx).numpy()
    curve = [
        dict(logit=float(c), **mt.measure("sms", scores - c, vy.numpy()))
        for c in np.unique(scores)
    ]
    best = max(
        (r for r in curve if r["fpr"] <= 0.03), key=lambda r: r["f1"], default=None
    )
    torch.save(net.state_dict(), out / "url-only.pt")
    write(
        out / "url.json",
        dict(
            before=before,
            after=mt.score("sms", net, (vx, vy), val),
            selected=best,
            loss=trace,
            sha256=sha(out / "url-only.pt"),
            scope="Tranco proxy labels only",
        ),
    )


def qr(train, val, out):
    net = mt.load_qr(
        check_file(
            BASE / "best.pt",
            "39c593051f54eb875be0201e06ea33e3f174c824727de452d354e5de23e2e926",
        )
    )
    x, y = mt.dataset(train, "train", ["qr"])["qr"]
    validation = mt.dataset(val, "validation", ["qr"])["qr"]
    before = mt.score("qr", net, validation)
    with torch.no_grad():
        peaks = torch.cat([net(b)[:, 0].flatten(1).amax(1) for b in x.split(32)])
        hard = torch.where((y[:, 0].sum((1, 2)) == 0) & (peaks >= 0))[0]
    # Repeat only actual training images. Calibration still uses unique images.
    idx = torch.cat([torch.arange(len(y)), hard.repeat(3)])
    fit = mt.fit("qr", net, (x[idx], y[idx]), validation)
    fit["hard_negative_count"] = len(hard)
    torch.save(net.state_dict(), out / "best.pt")
    t.measure_qr(net, train, validation, before, fit, out)


def experiment(out):
    torch.set_num_threads(2)
    torch.manual_seed(42017)
    torch.use_deterministic_algorithms(True)
    verify_seals(ROOT)
    prior_batches(t.DATA / "history/batches", t.G)
    a, b = [read(BASE / (s + ".json")) for s in ("train", "validation")]
    t.rc.require_real(a + b)
    t.G.disjoint(a, b, t.G.golden(t.DATA / "golden_test"))
    write(out / "environment.json", environment())
    for task, fn in (("qr", qr), ("url", url)):
        fn(
            [r for r in a if r["kind"] == task],
            [r for r in b if r["kind"] == task],
            out,
        )
    print("Validation only; no fresh test. No deployment.")
    return 2
