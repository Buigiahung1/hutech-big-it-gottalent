"""Only recorded, licensed observations. No generated SMS, images, logits or models."""

from pathlib import Path
import tempfile
import unittest
from common import ROOT, stage, read
import public_qr
import public_sms
import real_cycle


class RealOnly(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.qr, cls.report = public_qr.collect(ROOT / "data/public/qr", offline=True)
        cls.sms, cls.sreport = public_sms.collect(ROOT / "data/public/sms", offline=True)

    def test_verified_natural_inputs(self):
        real_cycle.require_real(self.qr + self.sms)
        self.assertEqual({0, 1}, {x["label"] for x in self.qr})
        self.assertEqual({0, 1}, {x["label"] for x in self.sms})
        self.assertTrue(all(r["source"] and r["license"] for r in self.qr + self.sms))
        self.assertTrue(
            all(
                (Path(x["image"]).with_suffix(".txt").stat().st_size > 0)
                == bool(x["boxes"])
                == bool(x["label"])
                for x in self.qr
            )
        )

    def test_existing_generated_assets_are_never_eligible(self):
        prior = read(ROOT / "runs/20261226T152737694997Z/train.json")
        for key in ("augmented", "replay"):
            with self.assertRaises(ValueError):
                real_cycle.require_real([next(r for r in prior if r.get(key))])

    def test_detector_miss_not_negative(self):
        omitted = next(x for x in self.qr if x["ref"] == "qrcode-4/17")
        self.assertTrue(omitted["boxes"])
        self.assertEqual(omitted["annotation"], "reviewed")
        self.assertGreater(self.report["detected"], 0)
        self.assertGreater(self.report["negative_verified"], 0)

    def test_same_identity_stays_grouped(self):
        guard = stage(2)
        rows = guard.clean(self.qr, [])
        with tempfile.TemporaryDirectory() as d:
            hold = Path(d) / "golden_test"
            tr, val, te = guard.split(rows, hold, 42017)
            guard.disjoint(tr, val, te)
            for part in (tr, val, te):
                self.assertEqual({0, 1}, {r["label"] for r in part})
            self.assertEqual(guard.golden(hold), te)
            with self.assertRaises(ValueError):
                guard.disjoint(tr, val, te + [tr[0]])
        folds = real_cycle.windows(tr)
        self.assertEqual(len(folds), 3)
        prior = set()
        for train, valid in folds:
            a, b = ({r["group_id"] for r in part} for part in (train, valid))
            self.assertFalse(a & b)
            self.assertTrue(prior <= a)
            prior = a | b

    def test_hf_is_excluded_even_when_file_hash_differs(self):
        import inventory

        old, replay = inventory.history_rows(ROOT / "data/history/original")
        real_cycle.require_real(replay)
        self.assertEqual(1415, len(replay))
        self.assertTrue(all(r["part"] == "train" and r["kind"] == "sms" for r in replay))
        historic = [r for r in old if r["kind"] == "sms"]
        self.assertFalse(
            stage(2).clean([r for r in self.sms if r["revision"] == public_sms.REV], historic)
        )

    def test_audited_revision_and_line_endings(self):
        from common import sha

        path = ROOT / "data/public/sms/raw/full_dataset.csv"
        prior = ROOT / "data/history/original/verification/vn-source.csv"
        self.assertNotEqual(sha(path), sha(prior))
        self.assertEqual(
            path.read_bytes().replace(b"\r\n", b"\n"), prior.read_bytes().replace(b"\r\n", b"\n")
        )
        self.assertEqual(self.sreport["normalized_sha256"], public_sms.line_digest(prior))

    def test_release_gate_fails_closed_on_the_recorded_run(self):
        import android_build
        from run_all import find_assets

        snapshots = [
            p for p in (ROOT / "runs").glob("*/evaluation.json") if read(p)["approved"] is False
        ]
        for p in snapshots:
            with self.assertRaises(ValueError):
                android_build.build(p.parent, find_assets(), read(p), True)
            with self.assertRaises(ValueError):
                stage(4).promote(p.parent, find_assets(), ROOT / "models", {}, read(p))

    def test_verified_current_baseline_apk_metadata(self):
        # Read-only compatibility check of an actual build, not a promotion.
        import android_build
        import io
        from common import sha
        from pathlib import Path

        prior = ROOT.parents[1] / "qa20"
        files = list((prior / "androidml").glob("installed-1DB*.apk"))
        if not files:
            raise unittest.SkipTest("prior real Android artifact absent")
        pack = prior / "export/pack"
        with io.StringIO() as log:
            report = android_build.verify(
                files[0],
                {n: sha(pack / n) for n in android_build.PACK},
                Path(read(ROOT / "local.json")["sdk"]) / "build-tools/35.0.0",
                log,
            )
        self.assertEqual(report["apk_sha256"], sha(files[0]))
