import hashlib
import os
from pathlib import Path
import struct
import tempfile
import unittest
import zlib

from audit_visual_catalog import inspect_catalog, ref_key

DB = Path(os.environ.get("CLOUDBOT_AUDIT_DB", Path(__file__).resolve().parents[1] /
                        "app/src/main/assets/knowledge/farm_catalog_v12.sqlite"))


def png(width=16, height=16):
    # Original solid diagnostic color; no game assets.
    def chunk(kind, body):
        return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body))
    return (b"\x89PNG\r\n\x1a\n" +
            chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)) +
            chunk(b"IDAT", zlib.compress((b"\0" + b"\x00\x80\x00" * width) * height)) +
            chunk(b"IEND", b""))


class AuditTest(unittest.TestCase):
    def test_real_catalog_and_stable_keys(self):
        report = inspect_catalog(DB)
        self.assertEqual(report["catalog_sha256"], "6d9fa3f37daed8a0ea886cfa08a5a46a6492a8e6859267a2a7ca9067baa0d18d")
        self.assertEqual(report["catalog_id_count"], 762)
        self.assertEqual(report["ids_with_existing_slots"], 672)
        self.assertEqual(report["ids_without_existing_slots"], 90)
        self.assertEqual(report["existing_slot_count"], 1507)
        self.assertEqual(report["local_slot_status"], {"not_inspected": 1507})
        self.assertEqual(ref_key("catalog_products", "wheat:before"),
                         hashlib.sha256(b"catalog_products\0wheat:before").hexdigest())
        self.assertEqual(report["verified_recognition_count"], 0)

    def test_missing_duplicate_corrupt_and_dimension(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            before = ref_key("catalog_products", "wheat:before")
            after = ref_key("catalog_products", "wheat:after")
            (root / (before + ".png")).write_bytes(png())
            (root / (after + ".png")).write_bytes(png())
            report = inspect_catalog(DB, root)
            self.assertEqual(report["local_slot_status"], {"file_present_unverified": 2, "missing": 1505})
            self.assertEqual(set(next(iter(report["duplicate_file_hashes"].values()))), {before, after})
            self.assertEqual(report["verified_rights_count"], 0)
            (root / (before + ".png")).write_bytes(b"not a PNG")
            (root / (after + ".png")).write_bytes(png(1, 1))
            report = inspect_catalog(DB, root)
            self.assertEqual(report["local_slot_status"],
                             {"invalid_dimensions": 1, "invalid_file_header": 1, "missing": 1505})


if __name__ == "__main__":
    unittest.main()
