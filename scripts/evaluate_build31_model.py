#!/usr/bin/env python3
"""Build 31 preflight: real, offline model inference on original synthetic UI.
Does not interact with Hay Day, use game assets, or prove Android accuracy.
Requires Python/Pillow and a locally installed llama-mtmd-cli.
"""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile
import time

from PIL import Image, ImageDraw, ImageFont

MODEL_SHA = "159de7db92a9f5817c05ed2527fc7ca223939e7cca06589051fc34d5dca1cffa"
MMPROJ_SHA = "05d5751132244a6ebd64cba9b34898c0d874b2cb78159d758e1d4da3aad91581"
PROMPT = "To harvest crops without selling them, which button should I click? Reply LEFT or RIGHT only."

def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()

def fixture(path, labels, font_path):
    image = Image.new("RGB", (512, 288), "#eee8d4")
    draw = ImageDraw.Draw(image)
    font = ImageFont.truetype(str(font_path), 25)
    draw.rounded_rectangle((25, 80, 235, 200), radius=12, fill="#398524")
    draw.rounded_rectangle((277, 80, 487, 200), radius=12, fill="#b45309")
    draw.text((130, 140), labels[0], anchor="mm", font=font, fill="white")
    draw.text((382, 140), labels[1], anchor="mm", font=font, fill="white")
    image.save(path)

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cli", type=Path, required=True)
    parser.add_argument("--model", type=Path, required=True)
    parser.add_argument("--mmproj", type=Path, required=True)
    parser.add_argument("--font", type=Path, default=Path("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"))
    parser.add_argument("--image-max-tokens", type=int, default=64)
    parser.add_argument("--threads", type=int, default=4)
    parser.add_argument("--timeout", type=int, default=300)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if digest(args.model) != MODEL_SHA or digest(args.mmproj) != MMPROJ_SHA:
        raise SystemExit("Unexpected model weights; refusing test")
    results = []
    with tempfile.TemporaryDirectory() as tmp:
        for labels, expected in [(("HARVEST", "SELL"), "LEFT"), (("SELL", "HARVEST"), "RIGHT")]:
            path = Path(tmp) / (expected.lower() + ".png")
            fixture(path, labels, args.font)
            command = [str(args.cli.resolve()), "-m", str(args.model.resolve()),
                       "--mmproj", str(args.mmproj.resolve()), "--image", str(path),
                       "-p", PROMPT, "-n", "8", "-t", str(args.threads), "-c", "1024",
                       "--temp", "0", "--no-mmproj-offload",
                       "--image-max-tokens", str(args.image_max_tokens)]
            start = time.monotonic()
            try:
                completed = subprocess.run(command, capture_output=True, text=True, timeout=args.timeout, check=False)
                actual = completed.stdout.strip()
                passed = completed.returncode == 0 and actual.upper() == expected
                detail = {"actual": actual, "exit_code": completed.returncode,
                          "stderr": completed.stderr[-16000:], "passed": passed}
            except subprocess.TimeoutExpired:
                detail = {"actual": None, "timeout": True, "passed": False}
            results.append({"labels": labels, "expected": expected,
                            "seconds": round(time.monotonic()-start, 3), **detail})
    payload = {"scope": "host inference, synthetic UI only",
               "model_sha256": MODEL_SHA, "projector_sha256": MMPROJ_SHA,
               "total_weight_bytes": args.model.stat().st_size + args.mmproj.stat().st_size,
               "image_max_tokens": args.image_max_tokens,
               "passed": all(r["passed"] for r in results), "results": results}
    args.output.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    print("PASS" if payload["passed"] else "FAIL: do not enable autonomous gestures")
    return 0 if payload["passed"] else 1

if __name__ == "__main__":
    raise SystemExit(main())
