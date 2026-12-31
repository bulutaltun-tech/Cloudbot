#!/usr/bin/env python3
"""CloudBot binary delta v1. Reuse byte-identical ZIP entry payloads, not repacked APKs."""
import argparse
import hashlib
import json
import os
import struct
import zipfile
from pathlib import Path

MAGIC = b"CBDLT001"
CHUNK = 1024 * 1024
LIMIT = 1024 * 1024 * 1024
SIGNER = "0a5d5f521c32dc7b991b37d3d2cd111e8454c71a4bcb4ff65977f81370c905e6"


def digest(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(CHUNK), b""):
            h.update(b)
    return h.digest()


def exact(f, n):
    b = f.read(n)
    if len(b) != n:
        raise ValueError("Truncated delta or source")
    return b


def data_offset(f, entry):
    f.seek(entry.header_offset)
    header = exact(f, 30)
    if header[:4] != b"PK\x03\x04":
        raise ValueError("Invalid ZIP local header")
    name_len, extra_len = struct.unpack_from("<HH", header, 26)
    return entry.header_offset + 30 + name_len + extra_len


def identical(a, ao, b, bo, length):
    a.seek(ao)
    b.seek(bo)
    while length:
        n = min(CHUNK, length)
        if exact(a, n) != exact(b, n):
            return False
        length -= n
    return True


def create(base, target, patch):
    bs, ts = os.path.getsize(base), os.path.getsize(target)
    if not 0 < bs <= LIMIT or not 0 < ts <= LIMIT:
        raise ValueError("APK exceeds format limits")
    spans = []
    with zipfile.ZipFile(base) as bz, zipfile.ZipFile(target) as tz, open(base, "rb") as a, open(target, "rb") as b:
        old = {x.filename: x for x in bz.infolist()}
        for entry in tz.infolist():
            prev = old.get(entry.filename)
            if not prev or not entry.compress_size:
                continue
            if (entry.CRC, entry.compress_size, entry.file_size, entry.compress_type) != (
                    prev.CRC, prev.compress_size, prev.file_size, prev.compress_type):
                continue
            ao, bo, n = data_offset(a, prev), data_offset(b, entry), entry.compress_size
            if ao + n > bs or bo + n > ts:
                raise ValueError("ZIP payload outside APK")
            if identical(a, ao, b, bo, n):
                spans.append((bo, ao, n))
        spans.sort()
        with open(patch, "wb") as out:
            out.write(MAGIC + digest(base) + digest(target) + struct.pack(">QQ", bs, ts))
            pos = 0
            def literals(end):
                nonlocal pos
                b.seek(pos)
                while pos < end:
                    n = min(CHUNK, end - pos)
                    out.write(b"\x02" + struct.pack(">I", n) + exact(b, n))
                    pos += n
            for bo, ao, n in spans:
                if bo < pos:
                    raise ValueError("Overlapping ZIP payloads")
                literals(bo)
                out.write(b"\x01" + struct.pack(">QI", ao, n))
                pos += n
            literals(ts)
            out.write(b"\x00")


def apply(base, patch, target):
    with open(base, "rb") as a, open(patch, "rb") as p:
        if exact(p, 8) != MAGIC:
            raise ValueError("Unknown delta format")
        bh, th = exact(p, 32), exact(p, 32)
        bs, ts = struct.unpack(">QQ", exact(p, 16))
        if not 0 < bs <= LIMIT or not 0 < ts <= LIMIT or os.path.getsize(base) != bs or digest(base) != bh:
            raise ValueError("Wrong base APK")
        written = 0
        h = hashlib.sha256()
        with open(target, "wb") as out:
            while True:
                op = exact(p, 1)
                if op == b"\x00":
                    break
                if op == b"\x01":
                    off, length = struct.unpack(">QI", exact(p, 12))
                    if off > bs or length > bs - off:
                        raise ValueError("Copy out of range")
                    a.seek(off)
                    source = a
                elif op == b"\x02":
                    length = struct.unpack(">I", exact(p, 4))[0]
                    source = p
                else:
                    raise ValueError("Unknown operation")
                if not 0 < length <= ts - written:
                    raise ValueError("Output overflow")
                written += length
                while length:
                    n = min(CHUNK, length)
                    block = exact(source, n)
                    out.write(block)
                    h.update(block)
                    length -= n
        if written != ts or h.digest() != th or p.read(1):
            raise ValueError("Output hash, size or end marker mismatch")


def manifest(build, target, directory):
    rows = []
    for patch in sorted(Path(directory).glob("CloudBot-*.delta")):
        parts = patch.stem.split("-")
        old, new = int(parts[1]), int(parts[2])
        if not 0 < old < build or new != build:
            raise ValueError("Invalid patch filename")
        with patch.open("rb") as f:
            if exact(f, 8) != MAGIC:
                raise ValueError("Invalid patch")
            bh, th = exact(f, 32).hex(), exact(f, 32).hex()
            bs, ts = struct.unpack(">QQ", exact(f, 16))
        if th != digest(target).hex() or ts != os.path.getsize(target):
            raise ValueError("Wrong target metadata")
        rows.append(dict(fromBuild=old, baseSha256=bh, baseSize=bs, name=patch.name,
                         sha256=digest(patch).hex(), size=patch.stat().st_size))
    data = dict(schema=1, build=build, packageName="com.bulut.cloudbot", signerSha256=SIGNER,
                apk=dict(name="CloudBot.apk", sha256=digest(target).hex(), size=os.path.getsize(target)),
                deltas=rows)
    Path(directory, "CloudBot-update.json").write_text(json.dumps(data, indent=2)+"\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("command", choices=["create", "apply", "manifest"])
    parser.add_argument("a")
    parser.add_argument("b")
    parser.add_argument("c")
    args = parser.parse_args()
    if args.command == "create":
        create(args.a, args.b, args.c)
    elif args.command == "apply":
        apply(args.a, args.b, args.c)
    else:
        manifest(int(args.a), args.b, args.c)
