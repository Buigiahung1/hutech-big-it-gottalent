"""Opt-in --self-test exercise of both real parent networks in a temporary directory.

All inputs are synthetic; no historical test, user files, network or product assets
are touched. Production admission rejects synthetic holdouts before training.
"""

import csv
from pathlib import Path
import tempfile
import unittest

import numpy as np
from common import ROOT, PACK, check_file, read, sha, stage
import model_training as mt


class Cycle(unittest.TestCase):
    def test_warm_start_step_export_runtime_and_isolated_copy(self):
        base = ROOT / "models/backup_v1"
        pins = read(ROOT / "origin.json")
        sms = check_file(
            base / "sms_transformer.bin",
            pins["project/zalo-app/src/main/res/raw/sms_transformer.bin"],
        )
        qr = check_file(base / "best.pt", pins["qa12/yolo/best.pt"])
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            out = root / "runs/demo"
            out.mkdir(parents=True)

            def fixtures(part):
                rows = []
                images, labels = mt.qr.generate(f"test-{part}", 12, 980197 + part)
                for i, (image, truth) in enumerate(zip(images, labels, strict=True)):
                    boxes = []
                    for y, x in np.argwhere(truth[0]):
                        _, ox, oy, w, h = map(float, truth[:, y, x])
                        boxes.append(
                            [(int(x) + 0.5 + ox) / 8, (int(y) + 0.5 + oy) / 8, w / 2, h / 2]
                        )
                    path = stage(1).image_files(image, boxes, root / "frames")
                    meta = dict(synthetic=True, group_id=f"test-{part}-{i}", source="unit")
                    rows.append(
                        dict(meta, kind="qr", image=path, boxes=boxes, label=int(bool(boxes)))
                    )
                    msg = f"qa{'abc'[part]} {chr(97 + i)} " + (
                        "quang cao khuyen mai" if i % 2 else "lich hoc"
                    )
                    rows.append(dict(meta, kind="sms", text=msg, label=i % 2))
                return rows

            train, val, held = map(fixtures, range(3))
            with self.assertRaises(ValueError):
                stage(2).disjoint(train, val, held)
            info = mt.train(sms, qr, train, val, out)
            for checkpoint in (sms, qr):
                self.assertNotEqual(sha(checkpoint), info["sha256"][checkpoint.name])
            evaluation = mt.evaluate(sms, qr, held, out)
            self.assertFalse(evaluation["approved"])
            self.assertTrue(any("requires real" in reason for reason in evaluation["reasons"]))
            with (root / "metrics_log.csv").open(encoding="utf8") as f:
                self.assertEqual(12, len(list(csv.DictReader(f))))
            with self.assertRaises(FileExistsError):
                mt.evaluate(sms, qr, held, out)
            destination = root / "dummy-module/src/main/assets"
            destination.mkdir(parents=True)
            deploy = stage(4)
            with self.assertRaises(ValueError):
                deploy.promote(out, destination, root / "models", {}, evaluation)
            self.assertFalse(deploy.hashes(destination))
            # Integration of low-level file transaction only; never feed a mocked
            # approval or a synthetic result into the product release gate.
            expected = {n: sha(out / n) for n in PACK}
            deploy.publish(out, destination, root / "sandbox", {}, expected)
            self.assertEqual(deploy.hashes(destination), expected)
            mt.export_models.Exported(destination)
