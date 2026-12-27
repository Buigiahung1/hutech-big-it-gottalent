"""No network, training, Android writes or user data; golden holdouts are not inputs."""

import json
import sys
import tempfile
import unittest
from pathlib import Path

import cv2
import numpy as np
import torch

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT / "ai_pipeline"), str(ROOT / "training")]
import export_models as em
import qr_yolo
import sms_transformer


class ExportTest(unittest.TestCase):
    def test_reject_nontraining_calibration(self):
        for split in ("validation", "golden_test", "test"):
            with self.assertRaises(ValueError):
                em.calibration([dict(kind="qr", split=split, image="not-read.png")])
        with self.assertRaises(ValueError):
            em.calibration([])

    def test_reject_bad_dimensions_and_values(self):
        for x in (np.array([np.nan]), np.array([np.inf])):
            with self.assertRaises(ValueError):
                em.activation(x)

    def test_int8_roundtrip(self):
        with tempfile.TemporaryDirectory() as temp, torch.random.fork_rng():
            root = Path(temp)
            torch.manual_seed(943)
            qr = qr_yolo.make_model().eval()
            sms = sms_transformer.TinyTransformer().eval()
            ids = np.asarray([sms_transformer.tokens(t) for t in sms_transformer.TRIALS])
            rows = []
            images, _ = qr_yolo.generate("export_unit", 8, 943)
            for i, im in enumerate(images):
                path = root / f"{i}.png"
                self.assertTrue(cv2.imwrite(str(path), im))
                rows.append(dict(kind="qr", image=str(path), split="train"))
            net_input = images[:, None].astype("float32") / 255
            with torch.no_grad():
                original_sms = sms(torch.from_numpy(ids)).numpy()
                original_qr = qr(torch.from_numpy(net_input)).numpy()
            em.export(sms, qr, rows, root)
            compiled = em.Exported(root)
            np.testing.assert_allclose(compiled.sms(ids), original_sms, atol=0.05, rtol=0)
            np.testing.assert_allclose(compiled.qr(net_input), original_qr, atol=0.02, rtol=0)
            self.assertEqual(
                json.loads((root / "tokenizer.json").read_text())["format"], "uth-hash-v1"
            )
            with self.assertRaises(ValueError):
                compiled.sms(np.zeros((1, 48), dtype=np.int64))
            with self.assertRaises(ValueError):
                compiled.qr(net_input * 256)
            with self.assertRaises(FileExistsError):
                em.export(sms, qr, rows, root)


if __name__ == "__main__":
    unittest.main()
