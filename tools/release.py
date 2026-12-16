"""Validate tag-driven Android releases and replace matching assets on reruns."""

import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile


APP_ID = "com.jerbe.jianyin"
MAX_APK_BYTES = 1_000_000
VERSION_PATTERN = r"(0|[1-9][0-9]{0,5})\.(0|[1-9][0-9]?)\.(0|[1-9][0-9]?)"


def version_code(version):
    if not re.fullmatch(VERSION_PATTERN, version):
        raise ValueError("Expected X.Y.Z; minor and patch must be between 0 and 99")
    major, minor, patch = map(int, version.split("."))
    code = major * 10000 + minor * 100 + patch
    if not 0 < code <= 2100000000:
        raise ValueError("Version must produce an Android versionCode between 1 and 2100000000")
    return code


def prepare():
    outputs = {}
    if os.environ.get("GITHUB_REF_TYPE") == "tag":
        tag = os.environ["GITHUB_REF_NAME"]
        if not tag.startswith("v"):
            raise ValueError("Release tag must start with v")
        outputs = {"version": tag[1:], "version_code": version_code(tag[1:])}
    if os.environ.get("SIGN_APK") == "true":
        required = ("ANDROID_KEYSTORE_BASE64", "ANDROID_KEYSTORE_PASSWORD",
                    "ANDROID_KEY_ALIAS", "ANDROID_KEY_PASSWORD")
        missing = [name for name in required if not os.environ.get(name)]
        if missing:
            raise ValueError("Missing signing secrets: " + ", ".join(missing))
    with open(os.environ["GITHUB_OUTPUT"], "a") as output:
        for name, value in outputs.items():
            output.write(f"{name}={value}\n")


def check_size(apk):
    size = apk.stat().st_size
    if size > MAX_APK_BYTES:
        raise ValueError(f"{apk.name} is {size:,} bytes, exceeding the {MAX_APK_BYTES:,}-byte limit")
    print(f"{apk.name}: {size:,} / {MAX_APK_BYTES:,} bytes")


def metadata():
    directory = Path("app/build/outputs/apk/release")
    data = json.loads((directory / "output-metadata.json").read_text())
    if data["applicationId"] != APP_ID or len(data["elements"]) != 1:
        raise ValueError("Expected a single universal JianYin APK")
    apk = data["elements"][0]
    version = apk["versionName"]
    if apk["type"] != "SINGLE" or apk["versionCode"] != version_code(version):
        raise ValueError("APK type or versionCode does not match the release version")
    if os.environ.get("GITHUB_REF_TYPE") == "tag" and os.environ["GITHUB_REF_NAME"] != f"v{version}":
        raise ValueError("APK version does not match the triggering tag")
    unsigned = f"JianYin-ime-v{version}-release-unsigned.apk"
    if apk["outputFile"] != unsigned:
        raise ValueError("Unexpected unsigned APK filename")
    check_size(directory / unsigned)
    with open(os.environ["GITHUB_OUTPUT"], "a") as output:
        output.write(f"apk=JianYin-ime-v{version}.apk\nunsigned={unsigned}\n")


def releases():
    pages = json.loads(subprocess.check_output([
        "gh", "api", "--paginate", "--slurp",
        f"repos/{os.environ['GH_REPO']}/releases?per_page=100",
    ], text=True))
    return [release for page in pages for release in page]


def latest_release(history):
    stable = [release for release in history if not release["draft"] and not release["prerelease"]
              and re.fullmatch("v" + VERSION_PATTERN, release["tag_name"])]
    return max(stable, key=lambda release: version_code(release["tag_name"][1:]), default=None)


def check_hash(apk):
    check_size(apk)
    expected = f"{hashlib.sha256(apk.read_bytes()).hexdigest()}  {apk.name}"
    if apk.with_suffix(".apk.sha256").read_text().strip() != expected:
        raise ValueError(f"APK checksum mismatch: {apk.name}")


def download_release(tag, directory):
    name = f"JianYin-ime-{tag}.apk"
    subprocess.run(["gh", "release", "download", tag, "--repo", os.environ["GH_REPO"],
                    "--pattern", name, "--dir", str(directory)], check=True)
    return Path(directory) / name


def apk_details(apk):
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools/34.0.0"
    badging = subprocess.check_output([str(tools / "aapt"), "dump", "badging", str(apk)], text=True)
    package = re.search(r"^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'", badging)
    if not package or package[1] != APP_ID:
        raise ValueError("Unexpected APK application ID")
    signature = subprocess.check_output([
        "java", "-jar", str(tools / "lib/apksigner.jar"), "verify", "--print-certs", str(apk)
    ], text=True)
    certificates = re.findall(r"^Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-fA-F]+)$", signature, re.M)
    if len(certificates) != 1:
        raise ValueError("Expected one APK signing certificate")
    return int(package[2]), package[3], certificates[0].lower()


def upgrade():
    apk = Path("dist") / os.environ["APK"]
    check_hash(apk)
    code, version, certificate = apk_details(apk)
    if code != version_code(version) or apk.name != f"JianYin-ime-v{version}.apk":
        raise ValueError("Signed APK metadata does not match its release version")
    pinned = os.environ.get("ANDROID_SIGNING_CERT_SHA256", "").replace(":", "").strip().lower()
    if pinned and pinned != certificate:
        raise ValueError("APK signing certificate does not match ANDROID_SIGNING_CERT_SHA256")
    history = releases()
    previous = next((item for item in history if item["tag_name"] == f"v{version}"
                     and not item["draft"] and not item["prerelease"]), latest_release(history))
    if previous:
        tag = previous["tag_name"]
        with tempfile.TemporaryDirectory() as directory:
            old_code, old_version, old_certificate = apk_details(download_release(tag, directory))
        if f"v{old_version}" != tag:
            raise ValueError("Published APK version does not match its release tag")
        if certificate != old_certificate:
            raise ValueError("APK signing certificate differs from the published release")
        if (tag == f"v{version}" and code != old_code) or (tag != f"v{version}" and code <= old_code):
            raise ValueError("New releases must increase versionCode; reruns must preserve it")
    print(f"Upgrade checks passed; signing certificate SHA-256: {certificate}")


def publish():
    tag = os.environ["GITHUB_REF_NAME"]
    version_code(tag.removeprefix("v"))
    apk = Path("dist") / os.environ["APK"]
    if apk.name != f"JianYin-ime-{tag}.apk":
        raise ValueError("Release artifact does not match the triggering tag")
    check_hash(apk)
    history = releases()
    existing = next((release for release in history if release["tag_name"] == tag), None)
    if existing:
        if existing["draft"] or existing["prerelease"]:
            raise ValueError("An unpublished or prerelease version already exists for this tag")
        subprocess.run([
            "gh", "release", "upload", tag, str(apk), str(apk) + ".sha256", "--repo", os.environ["GH_REPO"],
            "--clobber",
        ], check=True)
        print(f"Release {tag} APK and checksum assets replaced")
        return
    previous = latest_release(history)
    if previous and version_code(tag[1:]) <= version_code(previous["tag_name"][1:]):
        raise ValueError("Refusing to publish an older version after a newer release")
    subprocess.run([
        "gh", "release", "create", tag, str(apk), str(apk) + ".sha256", "--repo", os.environ["GH_REPO"],
        "--verify-tag", "--title", f"简隐输入法 {tag}", "--generate-notes",
    ], check=True)


if __name__ == "__main__":
    actions = {"prepare": prepare, "metadata": metadata, "upgrade": upgrade, "publish": publish}
    try:
        actions[sys.argv[1]]()
    except (ValueError, KeyError, IndexError, OSError, subprocess.CalledProcessError) as error:
        print(f"::error::Release check failed: {error}", file=sys.stderr)
        sys.exit(1)
