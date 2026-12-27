import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import cv2
from common import digest, stage, PACK, read, write
from run_all import find_assets

guard = stage(2)
data = stage(1)
deploy = stage(4)


def sms(n, group=None):
    return dict(
        kind="sms",
        text="Kiểm tra " + digest(str(n))[:22],
        label=n % 2,
        group_id=group or str(n),
        synthetic=False,
        source="unit",
    )


class Pipeline(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        # The external golden seal lives one level above its holdout directory.
        self.d = Path(tmp.name) / "isolated"
        self.d.mkdir()

    def test_history_and_transitive_groups(self):
        a = dict(sms(1), text="đơn hàng đã được giao tới địa chỉ bạn đăng ký hôm qua")
        b = dict(a, group_id="other", text=a["text"] + "!")
        self.assertEqual(guard.clean([b], [a]), [])
        self.assertEqual(guard.clean([dict(a, text="different")], [a]), [])
        self.assertEqual(len(guard.clean([a, b], [])), 1)
        with self.assertRaises(ValueError):
            guard.disjoint([a], [b], [])
        with self.assertRaises(ValueError):
            guard.disjoint([a], [], [dict(a, group_id="other")])

    def test_domain(self):
        a = dict(kind="url", text="https://a.test-example.com.vn/one", group_id="1", label=1)
        b = dict(a, text="https://shop.test-example.com.vn/different", group_id="2")
        self.assertFalse(guard.clean([b], [a]))

    def test_alias_survives_merge_into_history(self):
        old = guard.clean([sms(4), dict(sms(4), group_id="merged")], [])
        self.assertFalse(guard.clean([sms(9, "merged")], old))

    def test_changed_labels_in_holdout_or_missing_receipt(self):
        folder = self.d / "gold"
        guard.split([sms(i) for i in range(120)], folder, 123)
        (folder / "sms" / "manifest.json").write_text("{}")
        with self.assertRaises(ValueError):
            guard.golden(folder)

    def test_same_sms_input_despite_digit_substitution(self):
        a = dict(sms(1), text="Hẹn 12 giờ")
        b = dict(sms(2), text="Hen ７ gio")
        with self.assertRaises(ValueError):
            guard.disjoint([a], [b], [])

    def test_replay_is_train_only(self):
        old = [dict(sms(i), part="train") for i in range(10)]
        old += [dict(sms(i), part="validation") for i in range(10, 50)]
        current = [sms(i) for i in range(100, 130)]
        picked = guard.replay(current, old, [], [], 123)
        self.assertEqual(10, len(picked))
        self.assertTrue(all(r["replay"] and r["part"] == "train" for r in picked))
        self.assertEqual(10, len({r["group_id"] for r in picked}))

    def test_feed_classes_and_key_privacy(self):
        item = data.parse(
            "urlhaus", b"1,2026-01-01,https://fixture.invalid/a,online,,malware_download"
        )[0]
        self.assertEqual("malware_distribution", item["threat"])
        self.assertEqual("url", item["kind"])
        with (
            patch.dict(data.os.environ, {"URLHAUS_AUTH_KEY": "not_a_real_credential"}),
            patch.object(
                data.urllib.request, "build_opener", side_effect=ValueError("not_a_real_credential")
            ),
        ):
            raw, info = data.fetch("urlhaus", self.d)
            self.assertIsNone(raw)
            self.assertNotIn("not_a_real_credential", str(info))

    def test_unauthorized_and_unsafe_local_inputs(self):
        for record in [
            dict(kind="sms", text="test", label=1),
            dict(
                authorized=True,
                verified_label=True,
                anonymized=True,
                synthetic=False,
                group_id="group",
                license="test",
                source="test",
                kind="qr",
                image="../outside.png",
                boxes=[],
            ),
        ]:
            (self.d / "samples.jsonl").write_text(json.dumps(record))
            with self.assertRaises(ValueError):
                data.incoming(self.d, self.d / "staging")

    def test_partial_or_changed_asset_set_is_not_replaced(self):
        assets = self.d / "assets"
        assets.mkdir()
        (assets / PACK[0]).write_bytes(b"old")
        before = deploy.hashes(assets)
        with self.assertRaises(ValueError):
            deploy.publish(self.d, assets, self.d / "state", before, {k: "1" for k in PACK})
        self.assertEqual(before, deploy.hashes(assets))

    def test_repeated_golden_lock_deletion_is_detected(self):
        from run_all import verify_seals

        data_root = self.d / "data"
        folder = data_root / "golden_test"
        guard.split([sms(i) for i in range(120)], folder, 123)
        verify_seals(self.d)
        (data_root / "golden-sms.sha256").rename(self.d / "missing")
        (folder / "sms").rename(self.d / "removed")
        with self.assertRaises(ValueError):
            verify_seals(self.d)

    def test_recover_power_loss(self):
        state = self.d / "state"
        assets = self.d / "assets"
        assets.mkdir()
        candidate = self.d / "candidate"
        candidate.mkdir()
        for name in PACK:
            (candidate / name).write_bytes(b"p")
        current = {name: digest(b"p") for name in PACK}
        deploy.publish(candidate, assets, state, {}, current)
        tx = read(next((state / "backups").glob("*/manifest.json")))
        write(state / "pending.json", tx)
        deploy.recover(assets, state)
        self.assertEqual(deploy.hashes(assets), {})
        self.assertFalse((state / "active.json").exists())

    def test_freeze_hash_ignores_temporary_location(self):
        a = dict(kind="url", text="https://demo.invalid", label=1, group_id="same", source="unit")
        q1 = next(x for x in data.augment([a], self.d / "first") if x["kind"] == "qr")
        q2 = next(x for x in data.augment([a], self.d / "second") if x["kind"] == "qr")
        self.assertEqual(guard.signatures([q1]), guard.signatures([q2]))

    def test_guard_rejects_untrusted_deploy_before_asset_change(self):
        dest = self.d / "assets"
        dest.mkdir()
        candidate = self.d / "candidate"
        candidate.mkdir()
        for name in PACK:
            (candidate / name).write_bytes(b"tamper")
        with self.assertRaises(ValueError):
            deploy.publish(
                candidate, dest, self.d / "state", {}, {name: digest(b"p") for name in PACK}
            )
        self.assertFalse(deploy.hashes(dest))

    def test_split_and_locked_golden(self):
        rows = [sms(i) for i in range(120)]
        tr, va, gold = guard.split(rows, self.d, 123)
        self.assertEqual(len(gold), 24)
        self.assertIn(len(va), [14, 15])
        guard.disjoint(tr, va, gold)
        tr2, va2, gold2 = guard.split([sms(i) for i in range(200, 300)], self.d, 123)
        self.assertEqual(gold, gold2)
        self.assertEqual(len(tr2) + len(va2), 100)
        (self.d / "sms" / "rows.json").write_text("[]")
        with self.assertRaises(ValueError):
            guard.golden(self.d)

    def test_images(self):
        a = dict(kind="url", text="https://demo.invalid", label=1, group_id="same", source="unit")
        rows = data.augment([a], self.d)
        self.assertTrue(rows)
        self.assertTrue(all(x["synthetic"] and x["group_id"] == "same" for x in rows))
        qr = next(x for x in rows if x["kind"] == "qr")
        self.assertTrue(Path(qr["image"]).with_suffix(".txt").read_text().startswith("0 "))
        img = cv2.imread(qr["image"], 0)
        cv2.imwrite(str(self.d / "other.png"), 255 - img)
        with self.assertRaises(ValueError):
            guard.disjoint(
                [qr], [], [dict(qr, image=str(self.d / "other.png"), group_id="another")]
            )

    def test_untrusted_images_and_labels(self):
        for b in ([-0.1, 0.5, 0.1, 0.2], [0.3, 0.2, 1, 1], [0.5, 0.5, float("nan"), 0.2]):
            with self.assertRaises(ValueError):
                data.validate_boxes([b])
        with self.assertRaises(ValueError):
            data.validate_boxes([[0.5, 0.5, 0.2, 0.1], [0.51, 0.51, 0.2, 0.1]])

    def test_rollback(self):
        assets = self.d / "assets"
        assets.mkdir()
        candidate = self.d / "candidate"
        candidate.mkdir()
        for file in PACK:
            (assets / file).write_bytes(b"original")
            (candidate / file).write_bytes(b"new")
        before = {n: digest(b"original") for n in PACK}
        expected = {n: digest(b"new") for n in PACK}
        import os

        move = os.replace

        def fault(src, dst):
            if Path(dst).name == PACK[1] and Path(src).read_bytes() == b"new":
                raise OSError("simulated failure")
            return move(src, dst)

        with patch.object(os, "replace", side_effect=fault):
            with self.assertRaises(OSError):
                deploy.publish(candidate, assets, self.d / "state", before, expected)
        self.assertEqual(deploy.hashes(assets), before)
        deploy.publish(candidate, assets, self.d / "state", before, expected)
        self.assertEqual(deploy.hashes(assets), expected)

    def test_release_refuses_unapproved(self):
        with self.assertRaises(ValueError):
            deploy.promote(self.d, self.d, self.d, {}, {"approved": False})

    def test_find_gradle_alias(self):
        (self.d / "settings.gradle.kts").write_text('project(":app").projectDir = file("zalo-app")')
        a = self.d / "zalo-app/src/main/assets"
        a.mkdir(parents=True)
        (self.d / "zalo-app/build.gradle.kts").touch()
        self.assertEqual(find_assets(self.d), a)
