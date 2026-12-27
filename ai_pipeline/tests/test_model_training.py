"""Tests use only artificial inputs and existing weights, never a held-out dataset."""

import tempfile
import sys
import unittest
from pathlib import Path

import numpy as np
import torch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import model_training as mt


class TestWarmStart(unittest.TestCase):
    def test_restore_exact_sms_parameters_and_reject_extra_data(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "sms.bin"
            # Deliberately arbitrary bytes would not exercise parameter order.
            data = mt.sms.binary(mt.sms.TinyTransformer())
            path.write_bytes(data)
            self.assertEqual(mt.sms.binary(mt.load_sms(path)), data)
            for bad in (
                data[:-1],
                data + b"x",
                b"BAD!" + data[4:],
                data[:24] + bytes.fromhex("7fc00000") + data[28:],
            ):
                path.write_bytes(bad)
                with self.assertRaises(ValueError):
                    mt.load_sms(path)

    def test_qr_wrong_shapes_never_fall_back_to_random(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "best.pt"
            torch.save({"a": torch.zeros(2)}, path)
            with self.assertRaises((ValueError, RuntimeError)):
                mt.load_qr(path)

    def test_decimals_and_masked_numbers_are_same_feature(self):
        self.assertEqual(mt.ids("Xác minh １２３"), mt.ids("Xac minh •••"))
        self.assertEqual(mt.ids("Xác minh 123"), mt.ids("Xac minh 9"))

    def test_yolo_targets_use_grid_residuals(self):
        target = mt.qr_target([[0.25, 0.625, 0.2, 0.32]])
        np.testing.assert_allclose(target[:, 5, 2], [1, -0.5, -0.5, 0.4, 0.64])
        self.assertEqual(target[0].sum(), 1)
        with self.assertRaises(ValueError):
            mt.qr_target([[0.25, 0.625, 0.2, 0.32], [0.26, 0.63, 0.1, 0.1]])
        with self.assertRaises(ValueError):
            mt.qr_target([[0.5, 0.5, 1.2, 0.4]])

    def test_image_fpr_and_detection_precision_are_not_the_same_metric(self):
        targets = np.stack([mt.qr_target([[0.25, 0.625, 0.2, 0.32]]), mt.qr_target([])])
        outputs = targets.copy()
        outputs[1, 0, 3, 3] = 1
        outputs[1, 0, 5, 5] = 1
        result = mt.qr_metrics(outputs, targets)
        self.assertEqual(result["tp"], 1)
        self.assertEqual(result["fp"], 1)
        self.assertEqual(result["fpr"], 1)
        self.assertEqual(result["detections"]["fp"], 2)
        self.assertAlmostEqual(result["detections"]["precision"], 1 / 3)
        outputs[1, 0, 3, 3] = np.nan
        with self.assertRaises(ValueError):
            mt.qr_metrics(outputs, targets)

    def test_url_only_is_not_sms_supervision(self):
        urls = [dict(kind="url", text="https://example.invalid", label=y) for y in [0, 1]]
        with self.assertRaises(ValueError):
            mt.dataset(urls, "train")

    def test_no_gain_no_promotion(self):
        perfect = mt.counts(10, 0, 0, 10)
        result = {"old": perfect, "int8": perfect}
        self.assertTrue(mt.gate("validation", {"sms": result}))

    def test_worse_fpr_is_rejected_even_with_higher_f1(self):
        old = mt.counts(500, 0, 30, 470)
        new = mt.counts(499, 1, 0, 500)
        self.assertGreater(new["f1"], old["f1"])
        self.assertTrue(mt.gate("validation", {"sms": {"old": old, "int8": new}}))

    def test_compare_breaks_down_sources_and_real_vs_synthetic_without_rescoring(self):
        class Predictor:
            calls = 0

            def sms(self, x):
                self.calls += 1
                return x[:, 0]

        rows = [
            dict(kind="sms", source="one", synthetic=False),
            dict(kind="url", source="one", synthetic=False),
            dict(kind="sms", source="two", synthetic=False),
            dict(kind="sms", source="one", synthetic=True),
        ]
        data = {"sms": (torch.tensor([[1], [-1], [1]]), torch.tensor([1, 1, 0]))}
        deployed = Predictor()
        before = after = {"sms": Predictor()}
        result = mt.compare(data, before, after, deployed, rows)["sms"]["int8"]
        self.assertEqual(deployed.calls, 1)
        self.assertEqual((result["tp"], result["fn"], result["fp"]), (1, 1, 1))
        self.assertEqual(result["by_source"]["real"]["two"]["fn"], 1)
        self.assertIsNone(result["by_source"]["real"]["one"]["fpr"])
        self.assertEqual(result["by_source"]["synthetic"]["one"]["fp"], 1)

    def test_earliest_validation_tie_is_selected_reproducibly(self):
        # Existing rows alone reach the optimizer. A separate sentinel input is
        # allowed in eval() only; no golden data is accepted by this interface.
        class Probe(torch.nn.Module):
            def __init__(self):
                super().__init__()
                self.scale = torch.nn.Parameter(torch.tensor(1.0))

            def forward(self, x):
                if self.training and torch.any(x.abs() > 1):
                    raise AssertionError("validation row used for training")
                return x * self.scale

        train = (torch.tensor([-1.0, 1.0]), torch.tensor([0.0, 1.0]))
        val = (torch.tensor([-2.0, 2.0]), torch.tensor([0.0, 1.0]))
        chosen, losses = [], []
        for _ in range(2):
            torch.manual_seed(mt.SEED)
            net = Probe()
            report = mt.fit("sms", net, train, val)
            self.assertEqual(report["selected"], 1)
            chosen.append(net.scale.item())
            losses.append([row["loss"] for row in report["epochs"]])
        self.assertGreater(chosen[0], 1.0)
        self.assertEqual(chosen[0], chosen[1])
        self.assertEqual(losses[0], losses[1])
