"""Stage a locally signed Android release; no private keys are uploaded."""
import argparse
import base64
import gzip
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess

REPO = "Draper002/SimDisguise"
APPLICATION = "io.github.draper002.simdisguise.mobile"
CERT = "9c3b5c013e729af1947054d02098d0619cddc10da604d628165ec3f02dc9f58e"
ROOT = Path(__file__).resolve().parents[1]


def run(*args, data=None):
    return subprocess.check_output(args, input=data, cwd=ROOT).decode().strip()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("notes", type=Path)
    args = parser.parse_args()
    apk = args.apk.resolve()
    notes = args.notes.read_text(encoding="utf8").strip()
    if not notes:
        raise SystemExit("Release notes are required")
    if run("git", "status", "--porcelain", "--untracked-files=no"):
        raise SystemExit("Commit the source changes before preparing the release")
    head = run("git", "rev-parse", "HEAD")
    if head != run("gh", "api", f"repos/{REPO}/commits/main", "--jq", ".sha"):
        raise SystemExit("Build the current main commit before publishing")
    sdk = Path(os.environ["ANDROID_HOME"]) / "build-tools" / "35.0.0"
    certs = run(sdk / "apksigner", "verify", "--print-certs", apk)
    if "Signer #1 certificate SHA-256 digest: " + CERT not in certs.splitlines():
        raise SystemExit("Unexpected signing certificate")
    badging = run(sdk / "aapt", "dump", "badging", apk)
    version = re.search(r'versionName = "(\d+\.\d+\.\d+)"', (ROOT / "app/build.gradle.kts").read_text())[1]
    if not badging.startswith(f"package: name='{APPLICATION}' ") or f"versionName='{version}'" not in badging.splitlines()[0]:
        raise SystemExit("APK identity and source version must match")
    if "application-debuggable" in badging:
        raise SystemExit("Refusing a debuggable build")
    raw = apk.read_bytes()
    packed = gzip.compress(raw, mtime=0)
    chunks = []
    step = 1536 * 1024
    for offset in range(0, len(packed), step):
        chunk = packed[offset:offset + step]
        body = json.dumps({"content": base64.b64encode(chunk).decode(), "encoding": "base64"}).encode()
        oid = run("gh", "api", "--method", "POST", f"repos/{REPO}/git/blobs",
                  "--input", "-", "--jq", ".sha", data=body)
        if oid != run("git", "hash-object", "--stdin", data=chunk):
            raise SystemExit("Blob verification failed")
        chunks.append(oid)
    manifest = dict(version=version, source=head, packageName=APPLICATION, certificate=CERT,
                    chunks=chunks, sha256=hashlib.sha256(raw).hexdigest(), notes=notes)
    (ROOT / "distribution/release.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf8")
    print(f"Verified {version}. Commit only distribution/release.json to main to publish.")


if __name__ == "__main__":
    main()
