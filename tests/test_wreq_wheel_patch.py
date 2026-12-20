import csv, hashlib, io, tempfile, unittest, zipfile
from pathlib import Path
from tools.patch_wreq_wheel import PATCHED_VERSION, patch_redirect, patch_wheel

REDIRECT = """from typing import Callable, Sequence, final

from .header import HeaderMap
from . import StatusCode

class Attempt:
    status: StatusCode
"""

class WreqWheelPatchTests(unittest.TestCase):
    def test_runtime_import_is_type_checking_only(self):
        patched = patch_redirect(REDIRECT.encode()).decode()
        self.assertIn("TYPE_CHECKING", patched)
        self.assertIn('status: "StatusCode"', patched)
        self.assertNotIn("from . import StatusCode", patched)

    def test_patch_is_idempotent(self):
        first = patch_redirect(REDIRECT.encode())
        self.assertEqual(patch_redirect(first), first)

    def test_unexpected_source_fails_closed(self):
        with self.assertRaises(ValueError):
            patch_redirect(b"# not the expected wreq source")

    def test_wheel_version_and_record_are_rewritten(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            original = root / "wreq-0.12.3-cp314-abi3-android_24_arm64_v8a.whl"
            dist = "wreq-0.12.3.dist-info"
            with zipfile.ZipFile(original, "w") as wheel:
                wheel.writestr("wreq/__init__.py", "from .wreq import *\n")
                wheel.writestr("wreq/redirect.py", REDIRECT)
                wheel.writestr(dist + "/METADATA", "Name: wreq\nVersion: 0.12.3\n")
                wheel.writestr(dist + "/WHEEL", "Wheel-Version: 1.0\n")
                wheel.writestr(dist + "/RECORD", "")
            output = patch_wheel(original, root / "out")
            self.assertIn("+aurora1", output.name)
            with zipfile.ZipFile(output) as wheel:
                metadata = next(n for n in wheel.namelist() if n.endswith(".dist-info/METADATA"))
                record = next(n for n in wheel.namelist() if n.endswith(".dist-info/RECORD"))
                self.assertIn("Version: " + PATCHED_VERSION, wheel.read(metadata).decode())
                self.assertIn('status: "StatusCode"', wheel.read("wreq/redirect.py").decode())
                for name, checksum, size in csv.reader(io.StringIO(wheel.read(record).decode())):
                    if name == record:
                        continue
                    data = wheel.read(name)
                    expected = "sha256=" + __import__("base64").urlsafe_b64encode(hashlib.sha256(data).digest()).decode().rstrip("=")
                    self.assertEqual(checksum, expected)
                    self.assertEqual(size, str(len(data)))

if __name__ == "__main__":
    unittest.main(verbosity=2)
