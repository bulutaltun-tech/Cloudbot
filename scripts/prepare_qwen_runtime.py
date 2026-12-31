#!/usr/bin/env python3
"""Fetch only the pinned MIT CPU multimodal resident runtime; UI disabled at launch, no model weights."""
import hashlib
from pathlib import Path
import shutil
import sys
import tarfile
import urllib.request

URL = "https://github.com/ggml-org/llama.cpp/releases/download/b13875/llama-b13875-bin-android-arm64.tar.gz"
SHA = "97b6b3a627514c4d4c10fa4c31c2b1c4d7ae527f659fa332e12cc063f892176e"
PREFIX = "llama-b13875/"
FILES = ["llama-server", "libllama-server-impl.so", "libllama-common.so", "libmtmd.so", "libllama.so", "libggml.so", "libggml-base.so",
         "libggml-cpu-android_armv8.0_1.so", "libggml-cpu-android_armv8.2_1.so",
         "libggml-cpu-android_armv8.2_2.so", "libggml-cpu-android_armv8.6_1.so",
         "libggml-cpu-android_armv9.0_1.so", "libggml-cpu-android_armv9.2_1.so",
         "libggml-cpu-android_armv9.2_2.so"]
def digest(p):
    with p.open("rb") as s:
        return hashlib.file_digest(s, "sha256").hexdigest()
def prepare(root, archive=None):
    root.mkdir(parents=True, exist_ok=True)
    if archive is None:
        archive=root/"runtime.tar.gz"
        if not archive.is_file() or digest(archive)!=SHA:
            part=archive.with_suffix(".part")
            try:
                with urllib.request.urlopen(URL, timeout=90) as r, part.open("wb") as f:
                    shutil.copyfileobj(r,f)
                if digest(part)!=SHA: raise ValueError("Runtime SHA256 mismatch")
                part.replace(archive)
            finally:
                part.unlink(missing_ok=True)
    if digest(archive)!=SHA: raise ValueError("Runtime SHA256 mismatch")
    libs=root/"jniLibs"/"arm64-v8a"; libs.mkdir(parents=True,exist_ok=True)
    assets=root/"assets"/"licenses";assets.mkdir(parents=True,exist_ok=True)
    with tarfile.open(archive,"r:gz") as t:
        for name in FILES+["LICENSE"]:
            entry=t.getmember(PREFIX+name)
            if not entry.isfile(): raise ValueError("Invalid runtime archive member")
            dest=assets/"llama-cpp-MIT.txt" if name=="LICENSE" else libs/("libcloudbot_qwen.so" if name=="llama-server" else name)
            with t.extractfile(entry) as inp,dest.open("wb") as out:
                shutil.copyfileobj(inp,out)
    print("Verified ARM64 Qwen inference runtime installed; no model weights in APK")
if __name__=="__main__":
    prepare(Path(sys.argv[1]), Path(sys.argv[2]) if len(sys.argv)>2 else None)
