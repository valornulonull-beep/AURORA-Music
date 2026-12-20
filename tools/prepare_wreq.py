"""Prepare the Android wreq wheels for Chaquopy without changing native code.

The upstream wheel contains both wreq/wreq.py (a typing stub) and
wreq/wreq.abi3.so. Give the extension a plain .so name and keep the stub as
.pyi so a loader cannot accidentally execute it. The redirect annotation only
needs StatusCode for typing, so it must not import the partially initialized
package at runtime.
"""
import base64
import csv
import hashlib
import io
import json
from pathlib import Path
import sys
import urllib.request
import zipfile

VERSION = "0.12.3"
PATCHED_VERSION = "0.12.3+aurora1"
WHEELS = {
    "wreq-0.12.3-cp314-abi3-android_24_arm64_v8a.whl":
        "d7fd181a4d2e6585ad60a2b68313a92ff8cc5bdd568feadcc347db073e9c9c64",
    "wreq-0.12.3-cp314-abi3-android_24_x86_64.whl":
        "d2ba084829c551ba012b4d53884b1c789f691125bb25ab0664cb6332fcd71a61",
}


def digest(data):
    return base64.urlsafe_b64encode(hashlib.sha256(data).digest()).rstrip(b"=").decode()


def patch_wheel(raw, destination):
    with zipfile.ZipFile(io.BytesIO(raw)) as source:
        files = {name: source.read(name) for name in source.namelist() if not name.endswith("/")}
    native = "wreq/wreq.abi3.so"
    stub = "wreq/wreq.py"
    redirect = "wreq/redirect.py"
    if native not in files or stub not in files or redirect not in files:
        raise ValueError("Estrutura inesperada do wheel wreq")
    files["wreq/wreq.so"] = files.pop(native)
    files["wreq/wreq.pyi"] = files.pop(stub)
    code = files[redirect].decode("utf-8")
    old = "from typing import Callable, Sequence, final\n\nfrom .header import HeaderMap\nfrom . import StatusCode"
    new = ("from typing import Callable, Sequence, TYPE_CHECKING, final\n\n"
           "from .header import HeaderMap\n\nif TYPE_CHECKING:\n    from .wreq import StatusCode")
    if code.count(old) != 1 or code.count("status: StatusCode") != 1:
        raise ValueError("Importações inesperadas em wreq/redirect.py")
    files[redirect] = code.replace(old, new).replace("status: StatusCode", 'status: "StatusCode"').encode()
    old_info = f"wreq-{VERSION}.dist-info/"
    new_info = f"wreq-{PATCHED_VERSION}.dist-info/"
    files = {(new_info + name[len(old_info):] if name.startswith(old_info) else name): data
             for name, data in files.items()}
    metadata = files[new_info + "METADATA"]
    old_version = f"\nVersion: {VERSION}\n".encode()
    if metadata.count(old_version) != 1:
        raise ValueError("Versão inesperada no metadata do wheel")
    files[new_info + "METADATA"] = metadata.replace(old_version, f"\nVersion: {PATCHED_VERSION}\n".encode(), 1)
    record = new_info + "RECORD"
    files.pop(record)
    rows = io.StringIO(newline="")
    writer = csv.writer(rows, lineterminator="\n")
    for name, data in sorted(files.items()):
        writer.writerow((name, "sha256=" + digest(data), len(data)))
    writer.writerow((record, "", ""))
    files[record] = rows.getvalue().encode()
    destination = Path(destination)
    temporary = destination.with_suffix(".tmp")
    with zipfile.ZipFile(temporary, "w", compression=zipfile.ZIP_DEFLATED) as output:
        for name, data in sorted(files.items()):
            output.writestr(name, data)
    temporary.replace(destination)


def prepare(output_dir):
    output_dir = Path(output_dir)
    output_dir.mkdir(parents=True, exist_ok=True)
    with urllib.request.urlopen(f"https://pypi.org/pypi/wreq/{VERSION}/json", timeout=60) as response:
        releases = {item["filename"]: item for item in json.load(response)["urls"]}
    for filename, expected_hash in WHEELS.items():
        item = releases[filename]
        with urllib.request.urlopen(item["url"], timeout=120) as response:
            raw = response.read()
        if hashlib.sha256(raw).hexdigest() != expected_hash:
            raise ValueError(f"Checksum inesperado para {filename}")
        destination = output_dir / filename.replace(f"-{VERSION}-", f"-{PATCHED_VERSION}-", 1)
        patch_wheel(raw, destination)
        print("Preparado", destination.name)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("Uso: prepare_wreq.py DIRETORIO_DE_SAIDA")
    prepare(sys.argv[1])
