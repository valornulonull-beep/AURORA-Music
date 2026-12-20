"""Offline checks for the Android wheel preparation."""
import base64
import csv
import hashlib
import importlib.util
import io
from pathlib import Path
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("prepare_wreq", ROOT / "tools/prepare_wreq.py")
prepare_wreq = importlib.util.module_from_spec(spec)
spec.loader.exec_module(prepare_wreq)


class WheelPreparationTests(unittest.TestCase):
    def test_preserves_native_binary_and_rebuilds_record(self):
        source = io.BytesIO()
        with zipfile.ZipFile(source, "w") as z:
            z.writestr("wreq/wreq.abi3.so", b"native binary")
            z.writestr("wreq/wreq.py", "class StatusCode: ...\n")
            z.writestr("wreq/redirect.py", "from typing import Callable, Sequence, final\n\nfrom .header import HeaderMap\nfrom . import StatusCode\nclass Attempt:\n    status: StatusCode\n")
            z.writestr("wreq-0.12.3.dist-info/METADATA", "Name: wreq\nVersion: 0.12.3\n")
            z.writestr("wreq-0.12.3.dist-info/RECORD", "")
        with tempfile.TemporaryDirectory() as directory:
            destination = Path(directory) / "patched.whl"
            prepare_wreq.patch_wheel(source.getvalue(), destination)
            with zipfile.ZipFile(destination) as z:
                self.assertEqual(z.read("wreq/wreq.so"), b"native binary")
                self.assertNotIn("wreq/wreq.py", z.namelist())
                self.assertIn("wreq/wreq.pyi", z.namelist())
                redirect = z.read("wreq/redirect.py").decode()
                self.assertNotIn("from . import StatusCode", redirect)
                self.assertIn('status: "StatusCode"', redirect)
                record = "wreq-0.12.3+aurora1.dist-info/RECORD"
                for name, digest, size in csv.reader(io.StringIO(z.read(record).decode())):
                    if name == record:
                        continue
                    data = z.read(name)
                    expected = base64.urlsafe_b64encode(hashlib.sha256(data).digest()).rstrip(b"=").decode()
                    self.assertEqual(digest, "sha256=" + expected)
                    self.assertEqual(int(size), len(data))

    def test_rejects_unexpected_package_layout(self):
        source = io.BytesIO()
        with zipfile.ZipFile(source, "w") as z:
            z.writestr("unexpected", "data")
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaises(ValueError):
                prepare_wreq.patch_wheel(source.getvalue(), Path(directory) / "out.whl")


if __name__ == "__main__":
    unittest.main()
