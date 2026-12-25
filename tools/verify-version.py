"""Check actual phone and TV manifest metadata against the single version source."""
import pathlib
import re
import subprocess
import sys

def pubspec_version(path):
    rows = [line for line in pathlib.Path(path).read_text(encoding="utf-8").splitlines()
            if line.startswith("version:")]
    if len(rows) != 1:
        raise ValueError("Exactly one pubspec version required")
    match = re.fullmatch(r"version:\s*([0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?)\+([0-9]+)\s*", rows[0])
    if not match or not 1 <= int(match[2]) <= 2100000000:
        raise ValueError("Invalid Android version in pubspec")
    return match[1], int(match[2])

def manifest_version(output):
    match = re.search(r"^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'", output, re.MULTILINE)
    if not match:
        raise ValueError("Missing package version from aapt")
    return match[1], match[3], int(match[2])

def main():
    if len(sys.argv) != 4:
        raise ValueError("Usage: verify-version.py <aapt> <phone.apk> <tv.apk>")
    name, code = pubspec_version(pathlib.Path(__file__).resolve().parents[1] / "pubspec.yaml")
    for path, package in zip(sys.argv[2:], ["dev.hck.homecinema", "dev.hck.tv"]):
        output = subprocess.run([sys.argv[1], "dump", "badging", path], check=True, text=True, capture_output=True).stdout
        actual = manifest_version(output)
        expected = (package, name, code)
        if actual != expected:
            raise ValueError(f"APK manifest mismatch: expected {expected}, got {actual}")
    print(f"Phone and embedded TV manifest version verified: {name}+{code}")

if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        print(str(error), file=sys.stderr)
        sys.exit(1)
