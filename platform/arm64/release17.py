#!/usr/bin/env python3
"""Check the AOSP release metadata independently of the downloaded GSI."""
import base64
import hashlib
from urllib.request import urlopen

TAG = "android-17.0.0_r2"
BUILD_ID = "CP4A.261205.010"
PATCH = "2026-12-05"
SOURCES = (
    ("platform/build", "core/build_id.mk",
     "5f6cf9906fd9bf303857b5e61ce531cc9507229242e814944404bc24c8b1718c",
     f"BUILD_ID={BUILD_ID}"),
    ("platform/build/release", "flag_values/cp4a/RELEASE_PLATFORM_SECURITY_PATCH.textproto",
     "12aba1296db23dff378fac46e3da555b73a08892c86acad9bad3eab73f491488",
     f'string_value: "{PATCH}"'),
)


def main():
    for repo, path, expected_hash, field in SOURCES:
        source = f"https://android.googlesource.com/{repo}/+/refs/tags/{TAG}/{path}"
        with urlopen(source + "?format=TEXT", timeout=30) as response:
            data = base64.b64decode(response.read(4096), validate=True)
        if hashlib.sha256(data).hexdigest() != expected_hash:
            raise ValueError(f"Unexpected SHA-256 for {source}")
        if field not in (line.strip() for line in data.decode("utf-8").splitlines()):
            raise ValueError(f"Missing {field} in {source}")
        print(f"{source}\nSHA-256 {expected_hash}")
    print(f"AOSP {TAG} build {BUILD_ID} platform security patch {PATCH}")
    print("Source metadata only. Verify the image and vendor patch levels separately.")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError) as error:
        raise SystemExit(f"AOSP release check failed: {error}") from error
