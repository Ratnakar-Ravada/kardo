#!/usr/bin/env python3
"""Reject Internet permission in built, merged Kardo manifests. Python stdlib only."""

import argparse
from pathlib import Path
import sys
import xml.etree.ElementTree as ET


ANDROID_NAME = "{http://schemas.android.com/apk/res/android}name"


def verify_manifest(path: Path) -> None:
    try:
        manifest = ET.parse(path).getroot()
    except (OSError, ET.ParseError) as error:
        raise ValueError("Cannot read the merged Android manifest.") from error
    if manifest.tag != "manifest" or manifest.get("package") != "app.kardo":
        raise ValueError("Expected a merged manifest for app.kardo.")
    if manifest.find("application") is None:
        raise ValueError("The merged manifest has no application.")
    for element in manifest.iter():
        # Cover uses-permission, uses-permission-sdk-23, and future SDK variants.
        tag = element.tag.rsplit("}", 1)[-1]
        if tag.startswith("uses-permission") and element.get(ANDROID_NAME) == "android.permission.INTERNET":
            raise ValueError("Offline app must not request android.permission.INTERNET.")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path, nargs="+", help="Explicit path(s) to merged build manifests")
    arguments = parser.parse_args()
    for path in arguments.manifest:
        try:
            verify_manifest(path)
        except ValueError as error:
            print(f"Offline manifest check failed for {path}: {error}", file=sys.stderr)
            return 1
    print(f"Verified {len(arguments.manifest)} merged Kardo manifest(s): no Internet permission.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
