"""Offline GitHub release preparation tests using synthetic aapt2 and verifier output."""
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import prepare_github_update as release


class GithubUpdateTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.tag = "v1.2.3"
        self.name = "EatRecord-1.2.3.apk"
        self.primary = self.root / "server/update.json"
        self.guest = self.root / "server/guest-update.json"
        self.source = self.root / "AndroidManifest.xml"
        self.history = self.root / "src/com/eatrecord/app/ReleaseNotes.java"
        self.apk = self.root / "dist" / self.name
        self.target = self.root / "build/github-release/v1.2.3/update.json"
        for path in (self.primary, self.history, self.apk):
            path.parent.mkdir(parents=True)
        self.source.write_text('<manifest xmlns:android="http://schemas.android.com/apk/res/android" '
                               'package="com.eatrecord.app" android:versionCode="42" android:versionName="1.2.3"/>')
        self.history.write_text('  {"1.2.3", "Changes"}')
        self.apk.write_bytes(b"fixture")
        self.badging = "package: name='com.eatrecord.app' versionCode='42' versionName='1.2.3'\n"
        self.fields = dict(versionCode=42, versionName="1.2.3", notes=["• 更新"],
                           apkUrl="https://github.com/CYNIC-CREEP/Eat_record/releases/download/v1.2.3/" + self.name,
                           apkSize=7, sha256="a" * 64)
        self.primary.write_text(json.dumps(dict(self.fields, apkPath="/primary")))
        self.guest.write_text(json.dumps(dict(self.fields, apkPath="/guest")))

    def prepare(self, check=False):
        output = [self.badging, json.dumps(dict(bytes=7, sha256="a" * 64))]
        with patch.object(subprocess, "check_output", side_effect=output):
            return release.prepare(self.root, self.tag, "aapt2", check)

    def test_generate_and_recheck(self):
        originals = [p.read_bytes() for p in (self.primary, self.guest)]
        with self.assertRaises(FileNotFoundError):
            self.prepare(check=True)
        self.assertFalse(self.target.exists())
        self.assertEqual(self.prepare(), self.target)
        self.assertEqual(json.loads(self.target.read_text(encoding="utf-8")), dict(self.fields, apkName=self.name))
        self.assertEqual(self.prepare(check=True), self.target)
        self.assertEqual([p.read_bytes() for p in (self.primary, self.guest)], originals)
        self.target.write_bytes(b"{}")
        for check in (True, False):
            with self.assertRaises(ValueError):
                self.prepare(check)
            self.assertEqual(self.target.read_bytes(), b"{}")

    def test_beta_wrong_tag_or_stale_history(self):
        self.tag = "v1.2.4"
        with self.assertRaisesRegex(ValueError, "tag"):
            self.prepare()
        self.tag = "v1.2.3"
        self.history.write_text('{"1.2.2", "Old"}')
        with self.assertRaisesRegex(ValueError, "ReleaseNotes"):
            self.prepare()
        manifest = self.source.read_text()
        for invalid in ("1.2.3-beta.1", "1.02.3", "1.2.1234567890"):
            self.source.write_text(manifest.replace("1.2.3", invalid))
            with self.assertRaisesRegex(ValueError, "stable"):
                self.prepare()

    def test_oversized_notes(self):
        payload = json.dumps(dict(self.fields, notes=["字" * 90000]))
        for channel in (self.primary, self.guest):
            channel.write_text(payload)
        with self.assertRaisesRegex(ValueError, "client size limit"):
            self.prepare()
        self.assertFalse(self.target.exists())

    def test_wrong_or_debuggable_apk(self):
        valid = self.badging
        for bad in (valid.replace("42", "41"), valid.replace("1.2.3", "1.2.3-beta.1"),
                    valid.replace("eatrecord", "other"), valid + "application-debuggable\n"):
            self.badging = bad
            with self.assertRaisesRegex(ValueError, "APK"):
                self.prepare()
        self.assertFalse(self.target.exists())

    def test_stale_or_invalid_channel_data(self):
        for key, value in (("versionCode", 42.0), ("versionName", "1.2.2"), ("apkUrl", "https://example.org/a.apk"),
                           ("apkSize", 8), ("sha256", "b" * 64), ("notes", []), ("notes", [" "]), ("notes", ["old"])):
            with self.subTest(key=key, value=value):
                self.guest.write_text(json.dumps({**self.fields, key: value}))
                with self.assertRaises(ValueError):
                    self.prepare()
        self.assertFalse(self.target.exists())


if __name__ == "__main__":
    unittest.main()
