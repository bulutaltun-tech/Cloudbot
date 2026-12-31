import os
import tempfile
import unittest
import zipfile
from pathlib import Path
from delta import create, apply, manifest

class DeltaTests(unittest.TestCase):
    def test_zip_payload_reuse(self):
        with tempfile.TemporaryDirectory() as d:
            base, target, patch, out = [Path(d)/n for n in ("base.apk","target.apk","CloudBot-5-6.delta","out.apk")]
            shared = os.urandom(2*1024*1024)
            for path, changed in ((base,b"old"),(target,b"new data with shifted offsets")):
                with zipfile.ZipFile(path,"w",zipfile.ZIP_DEFLATED) as z:
                    z.writestr("classes.dex",changed)
                    z.writestr("lib/arm64-v8a/libexample.so",shared)
            create(base,target,patch)
            self.assertLess(patch.stat().st_size,target.stat().st_size//10)
            apply(base,patch,out)
            self.assertEqual(target.read_bytes(),out.read_bytes())
            manifest(6,target,d)
            self.assertTrue((Path(d)/"CloudBot-update.json").is_file())
            with patch.open("ab") as f:
                f.write(b"x")
            with self.assertRaises(ValueError):
                apply(base,patch,out)

if __name__ == "__main__":
    unittest.main()
