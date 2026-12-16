import hashlib
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import release


def published(tag):
    return {"tag_name": tag, "draft": False, "prerelease": False}


class ReleaseChecksTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        previous = Path.cwd()
        os.chdir(directory.name)
        self.addCleanup(os.chdir, previous)
        env = patch.dict(os.environ, {
            "GITHUB_OUTPUT": str(Path(directory.name) / "outputs"),
            "GITHUB_REF_TYPE": "tag", "GITHUB_REF_NAME": "v0.1.2",
            "SIGN_APK": "false", "GH_REPO": "test/jianyin", "APK": "JianYin-ime-v0.1.2.apk",
            "ANDROID_SIGNING_CERT_SHA256": "",
        })
        env.start()
        self.addCleanup(env.stop)
        Path("dist").mkdir()
        self.apk = Path("dist") / os.environ["APK"]
        self.apk.write_bytes(b"APK fixture")
        self.apk.with_suffix(".apk.sha256").write_text(
            f"{hashlib.sha256(self.apk.read_bytes()).hexdigest()}  {self.apk.name}\n")

    def test_new_tag_drives_version_without_source_change(self):
        os.environ["GITHUB_REF_NAME"] = "v1.2.3"
        release.prepare()
        self.assertEqual(Path(os.environ["GITHUB_OUTPUT"]).read_text(), "version=1.2.3\nversion_code=10203\n")

    def test_reject_invalid_or_overflowing_tags_before_build(self):
        for tag in ["v0.01.2", "v0.1.100", "v0.1.2-rc1", "v210000.0.1", "v0.0.0", "1.2.3"]:
            with self.subTest(tag=tag):
                os.environ["GITHUB_REF_NAME"] = tag
                with self.assertRaises(ValueError):
                    release.prepare()

    def test_pull_request_needs_no_signing_secrets(self):
        os.environ["GITHUB_REF_TYPE"] = "branch"
        release.prepare()
        self.assertEqual(Path(os.environ["GITHUB_OUTPUT"]).read_text(), "")

    def test_signed_build_requires_secrets_early(self):
        os.environ["SIGN_APK"] = "true"
        os.environ["ANDROID_KEYSTORE_BASE64"] = ""
        with self.assertRaisesRegex(ValueError, "Missing signing secrets"):
            release.prepare()
        self.assertFalse(Path(os.environ["GITHUB_OUTPUT"]).exists())

    def test_metadata_must_match_triggering_tag_and_version_code(self):
        path = Path("app/build/outputs/apk/release/output-metadata.json")
        path.parent.mkdir(parents=True)
        apk = {"type": "SINGLE", "versionName": "0.1.2", "versionCode": 102,
               "outputFile": "JianYin-ime-v0.1.2-release-unsigned.apk"}
        unsigned = path.parent / apk["outputFile"]
        unsigned.write_bytes(b"unsigned")
        path.write_text(json.dumps({"applicationId": release.APP_ID, "elements": [apk]}))
        release.metadata()
        self.assertIn("apk=JianYin-ime-v0.1.2.apk", Path(os.environ["GITHUB_OUTPUT"]).read_text())
        with patch.object(release, "MAX_APK_BYTES", 7):
            with self.assertRaisesRegex(ValueError, "byte limit"):
                release.metadata()
        os.environ["GITHUB_REF_NAME"] = "v0.1.3"
        with self.assertRaisesRegex(ValueError, "triggering tag"):
            release.metadata()
        os.environ["GITHUB_REF_NAME"] = "v0.1.2"
        apk["versionCode"] = 101
        path.write_text(json.dumps({"applicationId": release.APP_ID, "elements": [apk]}))
        with self.assertRaisesRegex(ValueError, "versionCode"):
            release.metadata()

    def test_signed_apk_size_limit(self):
        with self.apk.open("wb") as output:
            output.truncate(1_000_000)
        release.check_size(self.apk)
        with self.apk.open("ab") as output:
            output.write(b"x")
        for check in (release.upgrade, release.publish):
            with self.assertRaisesRegex(ValueError, "byte limit"):
                check()

    def test_corrupt_artifact_is_rejected(self):
        self.apk.write_bytes(b"tampered")
        with self.assertRaisesRegex(ValueError, "checksum mismatch"):
            release.check_hash(self.apk)

    def test_baseline_uses_highest_stable_version(self):
        history = [published("v0.1.1"), published("v0.1.3"), published("v0.1.2"),
                   {**published("v0.1.4"), "draft": True},
                   {**published("v0.1.5"), "prerelease": True}]
        self.assertEqual(release.latest_release(history)["tag_name"], "v0.1.3")

    @patch.object(release, "download_release")
    @patch.object(release, "apk_details")
    @patch.object(release, "releases", return_value=[published("v0.1.1")])
    def test_upgrade_requires_same_certificate_and_increasing_code(self, history, details, download):
        details.side_effect = [(102, "0.1.2", "a"), (101, "0.1.1", "a")]
        release.upgrade()
        details.side_effect = [(102, "0.1.2", "b"), (101, "0.1.1", "a")]
        with self.assertRaisesRegex(ValueError, "signing certificate differs"):
            release.upgrade()
        details.side_effect = [(102, "0.1.2", "a"), (103, "0.1.1", "a")]
        with self.assertRaisesRegex(ValueError, "increase versionCode"):
            release.upgrade()

    @patch.object(release, "apk_details", return_value=(102, "0.1.2", "a"))
    def test_optional_certificate_pin_applies_to_first_release(self, details):
        os.environ["ANDROID_SIGNING_CERT_SHA256"] = "b"
        with self.assertRaisesRegex(ValueError, "ANDROID_SIGNING_CERT_SHA256"):
            release.upgrade()

    @patch.object(release, "download_release")
    @patch.object(release, "apk_details", side_effect=[(102, "0.1.2", "a"), (102, "0.1.2", "a")])
    @patch.object(release, "releases", return_value=[published("v0.1.3"), published("v0.1.2")])
    def test_old_release_can_be_rerun_after_a_newer_release(self, history, details, download):
        release.upgrade()
        self.assertEqual(download.call_args.args[0], "v0.1.2")

    @patch.object(release, "download_release")
    @patch.object(release, "apk_details", side_effect=[(102, "0.1.2", "a"), (102, "0.1.2", "b")])
    @patch.object(release, "releases", return_value=[published("v0.1.2")])
    def test_overwrite_still_requires_same_signing_certificate(self, history, details, download):
        with self.assertRaisesRegex(ValueError, "signing certificate differs"):
            release.upgrade()

    @patch.object(release.subprocess, "run")
    def test_upgrade_baseline_does_not_require_old_checksum_asset(self, command):
        with tempfile.TemporaryDirectory() as directory:
            self.assertEqual(release.download_release("v0.1.1", directory),
                             Path(directory) / "JianYin-ime-v0.1.1.apk")
        args = command.call_args.args[0]
        self.assertEqual(args.count("--pattern"), 1)
        self.assertIn("JianYin-ime-v0.1.1.apk", args)

    @patch.object(release.subprocess, "run")
    @patch.object(release, "releases", return_value=[])
    def test_first_release_uploads_only_verified_apk_and_checksum(self, history, command):
        release.publish()
        args = command.call_args.args[0]
        self.assertEqual(args[:6], ["gh", "release", "create", "v0.1.2", str(self.apk), str(self.apk) + ".sha256"])
        self.assertIn("--verify-tag", args)

    @patch.object(release.subprocess, "run")
    @patch.object(release, "download_release")
    @patch.object(release, "releases", return_value=[published("v0.1.2")])
    def test_rerun_overwrites_existing_apk_and_checksum(self, history, download, command):
        release.publish()
        download.assert_not_called()
        command.assert_called_once_with([
            "gh", "release", "upload", "v0.1.2", str(self.apk), str(self.apk) + ".sha256",
            "--repo", "test/jianyin", "--clobber",
        ], check=True)

    @patch.object(release.subprocess, "run")
    @patch.object(release, "releases", return_value=[published("v0.1.2")])
    def test_overwrite_rejects_corrupt_new_artifact(self, history, command):
        self.apk.write_bytes(b"tampered")
        with self.assertRaisesRegex(ValueError, "checksum mismatch"):
            release.publish()
        command.assert_not_called()

    @patch.object(release.subprocess, "run")
    @patch.object(release, "releases", return_value=[{**published("v0.1.2"), "draft": True}])
    def test_overwrite_does_not_publish_a_draft(self, history, command):
        with self.assertRaisesRegex(ValueError, "unpublished or prerelease"):
            release.publish()
        command.assert_not_called()

    @patch.object(release.subprocess, "run")
    @patch.object(release, "releases", return_value=[published("v0.1.3")])
    def test_publish_rechecks_version_after_concurrent_builds(self, history, command):
        with self.assertRaisesRegex(ValueError, "older version"):
            release.publish()
        command.assert_not_called()


if __name__ == "__main__":
    unittest.main()
