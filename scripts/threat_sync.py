"""Compile passive, licensed indicators. Never visit a submitted URL.

Python 3.10+, standard library. Only the two official Phishing.Database
ACTIVE lists are used. See https://github.com/Phishing-Database/Phishing.Database#license
for the MIT notice and the upstream caveat on individual contributor provenance.
"""
import argparse
import gzip
import hashlib
import json
import os
import re
import struct
import tempfile
import time
import urllib.request
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urlsplit

DB = "https://phish.co.za/latest/"
CHECKSUMS = "https://raw.githubusercontent.com/Phishing-Database/checksums/refs/heads/master/"
LICENSE_URL = "https://raw.githubusercontent.com/Phishing-Database/Phishing.Database/master/LICENSE"
ASSETS = Path(__file__).resolve().parents[1] / "zalo-app/src/main/assets"
SIZE = 499200
MAX_KEYS = 440000
PROBES = 7
HOST_LABEL = re.compile(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
# A malicious page on a shared host must never blacklist the whole service.
SHARED = set("""
bit.ly tinyurl.com t.co is.gd cutt.ly shorturl.at rebrand.ly forms.gle
docs.google.com drive.google.com sites.google.com accounts.google.com
storage.googleapis.com google.com goo.gl googleusercontent.com googleapis.com
facebook.com m.facebook.com fb.me messenger.com zalo.me linktr.ee
github.com raw.githubusercontent.com github.io pages.dev workers.dev vercel.app
netlify.app appspot.com blogspot.com wordpress.com weebly.com wixsite.com
onedrive.live.com login.microsoftonline.com microsoft.com forms.office.com
outlook.live.com paypal.com amazonaws.com dropbox.com discord.com
youtube.com youtu.be vnexpress.net vietcombank.com.vn uth.edu.vn
""".split())


def normalize_host(raw):
    if not raw or len(raw) > 254:
        return None
    try:
        host = raw.rstrip(".").encode("idna").decode("ascii").lower()
    except UnicodeError:
        return None
    if len(host) > 253 or "." not in host or not all(HOST_LABEL.fullmatch(s) for s in host.split(".")):
        return None
    return host


def url_key(line):
    if len(line) > 4096 or any(ch.isspace() for ch in line):
        return None
    try:
        u = urlsplit(line)
        host = normalize_host(u.hostname)
    except ValueError:
        return None
    if u.scheme not in ("https", "http") or not host:
        return None
    path = (u.path or "/") + ("?" + u.query if u.query else "")
    if path == "/":
        return None if host.removeprefix("www.") in SHARED else "h:" + host
    return "u:" + host + path


def make_keys(domains, links):
    hosts = {h for d in domains if (h := normalize_host(d)) and h.removeprefix("www.") not in SHARED}
    paths = set()
    for line in links:
        key = url_key(line)
        if not key:
            continue
        if key.startswith("h:"):
            hosts.add(key[2:])
        else:
            paths.add(key)
    # A root URL can appear after its paths. Mirror ThreatBloom.lookup: only
    # the exact same host covers a path, never its parent or a shared suffix.
    return {"h:" + h for h in hosts} | {
        key for key in paths if key[2:].partition("/")[0] not in hosts
    }


def positions(key):
    h1, h2 = struct.unpack_from(">II", hashlib.sha256(key.encode()).digest())
    for i in range(PROBES):
        yield (h1 + i * (h2 | 1)) % (SIZE * 8)


class Bloom:
    def __init__(self, keys):
        if not 0 < len(keys) <= MAX_KEYS:
            raise ValueError("Refusing an empty or over-capacity feed")
        self.data = bytearray(SIZE)
        for key in keys:
            for bit in positions(key):
                self.data[bit >> 3] |= 1 << (bit & 7)

    def contains(self, key):
        return all(self.data[bit >> 3] & (1 << (bit & 7)) for bit in positions(key))


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        raise ValueError("Feed redirects are disabled")


def fetch(url, limit):
    req = urllib.request.Request(url, headers={"Accept-Encoding": "gzip", "User-Agent": "AntiScamUTH-Research/19"})
    with urllib.request.build_opener(NoRedirect()).open(req, timeout=35) as response:
        if response.status != 200 or response.geturl() != url:
            raise ValueError("Unexpected response")
        stream = gzip.GzipFile(fileobj=response) if response.headers.get("Content-Encoding") == "gzip" else response
        data = stream.read(limit + 1)
    if not 0 < len(data) <= limit:
        raise ValueError("Invalid feed size")
    return data


def replace(path, data):
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as f:
        f.write(data)
    try:
        os.replace(f.name, path)
    finally:
        Path(f.name).unlink(missing_ok=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=ASSETS)
    parser.add_argument("--cache", type=Path, help="Keep verified source files outside the APK; reuse only if checksum matches")
    opts = parser.parse_args()
    sources = []
    notice = (ASSETS / "threat_license.txt").read_bytes().replace(b"\r\n", b"\n")
    if not notice.startswith(b"MIT License\n") or fetch(LICENSE_URL, 16384).replace(b"\r\n", b"\n") != notice:
        raise ValueError("Upstream license changed; review before publishing")
    last_download = None

    def load(name):
        nonlocal last_download
        url = DB + name
        expected = fetch(CHECKSUMS + name + ".sha256", 512).decode("ascii").split()[0]
        if not re.fullmatch("[a-f0-9]{64}", expected):
            raise ValueError("Bad upstream checksum")
        cache = opts.cache / name if opts.cache else None
        raw = cache.read_bytes() if cache and cache.is_file() and cache.stat().st_size <= 32000000 else b""
        if hashlib.sha256(raw).hexdigest() != expected:
            # Respect the maintainer's ten-second spacing between list downloads.
            if last_download is not None:
                time.sleep(max(0, last_download + 10 - time.monotonic()))
            raw = fetch(url, 32000000)
            last_download = time.monotonic()
            if hashlib.sha256(raw).hexdigest() != expected:
                raise ValueError("Upstream SHA-256 mismatch; keeping last feed")
            if cache:
                cache.parent.mkdir(exist_ok=True, parents=True)
                replace(cache, raw)
        rows = raw.decode("utf-8-sig").splitlines()
        sources.append(dict(url=url, sha256=expected, rows=len(rows), license="MIT"))
        return rows

    domains = load("phishing-domains-ACTIVE.txt")
    links = load("phishing-links-ACTIVE.txt")
    keys = make_keys(domains, links)
    if len(keys) < 50000:
        raise ValueError("Unexpected feed contraction")
    bloom = Bloom(keys)
    if not all(bloom.contains(key) for key in keys):
        raise RuntimeError("Encoding failed")
    now = int(time.time())
    manifest = dict(version=now, timestamp=datetime.fromtimestamp(now, timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
                    entry_count=len(keys), sha256=hashlib.sha256(bloom.data).hexdigest(), byte_count=SIZE,
                    schema=1, probes=PROBES, host_count=sum(k.startswith("h:") for k in keys),
                    license_url=LICENSE_URL, license_sha256=hashlib.sha256(notice).hexdigest(), sources=sources)
    opts.out.mkdir(exist_ok=True, parents=True)
    encoded = json.dumps(manifest, indent=2).encode("utf-8") + b"\n"
    if opts.out.resolve() != ASSETS:
        replace(opts.out / "threat_license.txt", notice)
    replace(opts.out / "threat_bloom.bin", bloom.data)
    replace(opts.out / "threat_manifest.json", encoded)
    print(encoded.decode())


if __name__ == "__main__":
    main()
