"""Prepare local Android dependencies without redistributing native archives."""
import hashlib
import os
from pathlib import Path
import tempfile
from urllib.request import urlopen

LIBS = Path(__file__).resolve().parents[1] / "zalo-app/libs"
ARTIFACTS = {
    "zxing-core-3.5.3.jar": (
        "https://repo.maven.apache.org/maven2/com/google/zxing/core/3.5.3/core-3.5.3.jar",
        "8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82",
    ),
    "tesseract4android-4.9.0.aar": (
        "https://jitpack.io/cz/adaptech/tesseract4android/tesseract4android/4.9.0/tesseract4android-4.9.0.aar",
        "bce5d6413a1a5ae3d7240033fbbc851ba3217d0a08d9769400e17a077f42cb2a",
    ),
}


def prepare(name, url, expected):
    target = LIBS / name
    if target.exists():
        with target.open("rb") as src:
            if hashlib.file_digest(src, "sha256").hexdigest() != expected:
                raise ValueError(f"Local SHA-256 mismatch, not overwriting: {target}")
    else:
        with tempfile.TemporaryDirectory(dir=LIBS) as temp:
            staged = Path(temp) / name
            digest = hashlib.sha256()
            with urlopen(url, timeout=60) as src, staged.open("xb") as dst:
                if not src.url.startswith("https://"):
                    raise ValueError("HTTPS required")
                while chunk := src.read(65536):
                    if dst.tell() + len(chunk) > 32 * 1024 * 1024:
                        raise ValueError("Unexpected archive size")
                    digest.update(chunk)
                    dst.write(chunk)
            if digest.hexdigest() != expected:
                raise ValueError(f"Downloaded SHA-256 mismatch: {name}")
            os.link(staged, target)  # atomic, never replace an existing file
    print(f"{name} SHA-256 OK: {expected}")


if __name__ == "__main__":
    LIBS.mkdir(parents=True, exist_ok=True)
    for artifact, (source, checksum) in ARTIFACTS.items():
        prepare(artifact, source, checksum)
