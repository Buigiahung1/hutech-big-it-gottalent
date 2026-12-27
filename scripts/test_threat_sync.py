import unittest
import hashlib
import tempfile
from pathlib import Path
from unittest.mock import patch
import threat_sync
from threat_sync import Bloom, MAX_KEYS, make_keys, normalize_host, url_key


class TestThreatSync(unittest.TestCase):
    def test_root_link_also_covers_its_paths_in_any_input_order(self):
        # The Android lookup checks the exact host first, never a parent suffix.
        links = ["https://a.example/login?token=case", "http://A.EXAMPLE/",
                 "https://sub.a.example/login", "https://bit.ly/", "https://bit.ly/Case"]
        expected = {"h:a.example", "u:sub.a.example/login", "u:bit.ly/Case"}
        for order in (links, reversed(links)):
            self.assertEqual(make_keys([], order), expected)

    def test_scope_and_dedup(self):
        keys = make_keys(["A.Example.", "a.example", "bit.ly", "sites.google.com"],
                         ["https://a.example/login", "https://bit.ly/CaseAbC?foo=2#top"])
        self.assertEqual(keys, {"h:a.example", "u:bit.ly/CaseAbC?foo=2"})
        self.assertIsNone(url_key("file:///local"))
        self.assertIsNone(normalize_host("user@host.example"))
        self.assertIsNone(normalize_host("*.example"))

    def test_compatibility(self):
        b = Bloom({"h:a.example", "u:bit.ly/CaseAbC?foo=2"})
        self.assertLess(len(b.data), 500000)
        self.assertTrue(b.contains("h:a.example"))
        self.assertTrue(b.contains("u:bit.ly/CaseAbC?foo=2"))
        self.assertFalse(b.contains("u:bit.ly/CaseABC?foo=2"))
        self.assertEqual(sum(bin(x).count("1") for x in b.data), 14)

    def test_capacity(self):
        with self.assertRaises(ValueError):
            Bloom(set())
        with self.assertRaises(ValueError):
            Bloom(range(MAX_KEYS + 1))

    def test_changed_license_blocks_publication(self):
        with tempfile.TemporaryDirectory() as tmp, \
             patch("sys.argv", ["threat_sync.py", "--out", tmp]), \
             patch("threat_sync.fetch", return_value=b"Unreviewed license") as get:
            previous = Path(tmp, "threat_bloom.bin")
            previous.write_bytes(b"previous")
            with self.assertRaisesRegex(ValueError, "license"):
                threat_sync.main()
            self.assertEqual(get.call_count, 1)
            self.assertEqual(previous.read_bytes(), b"previous")
            self.assertFalse(Path(tmp, "threat_manifest.json").exists())

    def test_only_reviewed_active_lists_can_ship(self):
        notice = (threat_sync.ASSETS / "threat_license.txt").read_bytes().replace(b"\r\n", b"\n")
        db = "https://phish.co.za/latest/"
        checksums = "https://raw.githubusercontent.com/Phishing-Database/checksums/refs/heads/master/"
        license_url = "https://raw.githubusercontent.com/Phishing-Database/Phishing.Database/master/LICENSE"
        fixtures = {license_url: notice}
        domains = "phishing-domains-ACTIVE.txt"
        links = "phishing-links-ACTIVE.txt"
        for name, content in ((domains, b"a.example\n"), (links, b"https://b.example/test\n")):
            fixtures[db + name] = content
            fixtures[checksums + name + ".sha256"] = hashlib.sha256(content).hexdigest().encode()
        with tempfile.TemporaryDirectory() as tmp, \
             patch("sys.argv", ["threat_sync.py", "--out", tmp]), \
             patch("threat_sync.fetch", side_effect=lambda url, limit: fixtures.pop(url)), \
             patch("threat_sync.time.sleep"), patch("builtins.print"):
            # Leave the real minimum-size gate intact.
            with self.assertRaisesRegex(ValueError, "contraction"):
                threat_sync.main()
            self.assertFalse(fixtures)
            self.assertFalse(Path(tmp, "threat_bloom.bin").exists())


if __name__ == "__main__":
    unittest.main()
