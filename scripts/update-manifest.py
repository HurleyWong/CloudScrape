#!/usr/bin/env python3
"""Generate the optional mirror fallback for a signed CloudScrape release."""
import hashlib
import json
import re
import sys
from pathlib import Path

apk = Path(sys.argv[1])
notes = Path(sys.argv[2]).read_text(encoding="utf-8").strip() if len(sys.argv) > 2 else ""
match = re.fullmatch(r"CloudScrape-(\d+\.\d+\.\d+)-release\.apk", apk.name)
if not match:
    raise SystemExit("Expected CloudScrape-X.Y.Z-release.apk")
sha = hashlib.sha256()
with apk.open("rb") as stream:
    for chunk in iter(lambda: stream.read(1024 * 1024), b""):
        sha.update(chunk)
release = {
    "tag_name": "v" + match[1], "draft": False, "prerelease": False,
    "body": notes,
    "assets": [{"name": apk.name, "state": "uploaded", "size": apk.stat().st_size,
                "digest": "sha256:" + sha.hexdigest()}],
}
apk.with_name("CloudScrape-update.json").write_text(json.dumps(release, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
