"""Feed controls, using only genuine cached indicators for content tests."""

import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from common import ROOT, stage

intel = stage(1)


class PassiveIntel(unittest.TestCase):
    def test_missing_key_selects_two_public_feeds(self):
        with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ, {}, clear=True):
            with patch.object(intel, "ENV_PATHS", (Path(tmp) / ".env",)):
                self.assertEqual(intel.active_feeds(), ("openphish", "phishing_database"))

    def test_dotenv_is_data_not_a_script(self):
        with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ, {}, clear=True):
            path = Path(tmp) / ".env"
            marker = Path(tmp) / "must-not-exist"
            path.write_text(f"not_python=touch {marker}\nURLHAUS_AUTH_KEY=$(touch {marker})\n")
            with patch.object(intel, "ENV_PATHS", (path,)):
                self.assertFalse(intel.auth_key())
                self.assertFalse(marker.exists())
                value = os.urandom(16).hex()
                path.write_text(f'URLHAUS_AUTH_KEY="{value}" # private\n')
                self.assertEqual(intel.auth_key(), value)
                with patch.object(intel, "_get", side_effect=OSError(value)):
                    raw, info = intel.fetch("urlhaus", Path(tmp))
                self.assertIsNone(raw)
                self.assertNotIn(value, json.dumps(info))
                self.assertFalse((Path(tmp) / "urlhaus.json").exists())

    def test_offline_is_network_free_and_tamper_evident(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(intel, "_get") as transport:
            raw, status = intel.fetch("phishing_database", Path(tmp), True)
            self.assertIsNone(raw)
            self.assertEqual(status["status"], "BLOCKED")
            (Path(tmp) / "phishing_database.json").write_text('{"sha256":"../.env"}')
            with self.assertRaises(ValueError):
                intel.fetch("phishing_database", Path(tmp), True)
            transport.assert_not_called()

    def test_cached_blocklist_has_no_malware_or_synthetic_label(self):
        root = ROOT / "data/feeds"
        raw, _ = intel.fetch("openphish", root, True)
        if not raw:
            self.fail("The existing research cache is required for this integration test")
        rows = intel.parse("openphish", raw)
        self.assertTrue(rows)
        self.assertTrue(
            all(
                r["kind"] == "url"
                and r["label"] == 1
                and r["synthetic"] is False
                and r["threat"] == "phishing"
                for r in rows
            )
        )
        with self.assertRaises(ValueError):
            intel.parse("other", raw)

    def test_cached_feed_bound_to_provider(self):
        folder = ROOT / "data/feeds"
        entry = json.loads((folder / "openphish.json").read_bytes())
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            (path / "phishing_database.json").write_text(json.dumps(entry))
            (path / entry["sha256"]).write_bytes((folder / entry["sha256"]).read_bytes())
            with self.assertRaises(ValueError):
                intel.fetch("phishing_database", path, offline=True)

    def test_passive_snapshot_no_network(self):
        with (
            patch.object(intel, "auth_key", return_value=""),
            patch.object(intel, "_get") as transport,
        ):
            rows, info = intel.feeds(ROOT / "data/feeds", offline=True)
        transport.assert_not_called()
        self.assertEqual(set(info), {"openphish", "phishing_database"})
        for name, entry in info.items():
            self.assertEqual(entry["status"], "VERIFIED")
            self.assertGreater(entry["n"], 0)
            self.assertLessEqual(entry["n"], intel.MAX_INPUTS)
            self.assertEqual(entry["n"], sum(1 for r in rows if r["source"] == name))
        self.assertTrue(all(r["threat"] == "phishing" and not r["synthetic"] for r in rows))
