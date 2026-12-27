"""Verify the actual packaged Android asset, not only its source directory."""
import argparse
import hashlib
from pathlib import Path
import zipfile

parser = argparse.ArgumentParser()
parser.add_argument('apk', type=Path)
parser.add_argument('assets', type=Path)
args = parser.parse_args()
with zipfile.ZipFile(args.apk) as apk:
    expected = list(args.assets.iterdir())
    for source in expected:
        if not source.is_file():
            continue
        data = apk.read('assets/' + source.name)
        if hashlib.sha256(data).digest() != hashlib.sha256(source.read_bytes()).digest():
            raise SystemExit('Packaged asset differs: ' + source.name)
    model = apk.read('assets/sms_research.model')
    if not model.startswith(b'\x1f\x8b'):
        raise SystemExit('SMS asset must retain its gzip header')
print(f'PASS: {len(expected)} packaged assets match source hashes; SMS gzip header retained')
