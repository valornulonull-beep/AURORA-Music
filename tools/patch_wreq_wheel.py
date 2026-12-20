#!/usr/bin/env python3
"""Patch wreq 0.12.3's circular type import for AURORA/Chaquopy."""
from __future__ import annotations
import argparse, base64, csv, hashlib, io, re, sys, zipfile
from pathlib import Path

SOURCE_VERSION = "0.12.3"
PATCHED_VERSION = "0.12.3+aurora1"
REDIRECT_PATH = "wreq/redirect.py"

def patch_redirect(data: bytes) -> bytes:
    source = data.decode("utf-8")
    old_typing = "from typing import Callable, Sequence, final"
    new_typing = "from typing import Callable, Sequence, final, TYPE_CHECKING"
    old_import = "from . import StatusCode"
    new_import = "if TYPE_CHECKING:\n    from .wreq import StatusCode"
    old_annotation = "status: StatusCode"
    new_annotation = 'status: "StatusCode"'
    if new_import in source and new_annotation in source and old_import not in source:
        return data
    for label, token in (("typing", old_typing), ("import", old_import), ("annotation", old_annotation)):
        if token not in source:
            raise ValueError("wreq/redirect.py inesperado; patch cancelado: " + label)
    source = source.replace(old_typing, new_typing, 1)
    source = source.replace(old_import, new_import, 1)
    source = source.replace(old_annotation, new_annotation, 1)
    if old_import in source:
        raise ValueError("A importação circular permaneceu após o patch")
    return source.encode("utf-8")

def digest(data: bytes) -> str:
    return "sha256=" + base64.urlsafe_b64encode(hashlib.sha256(data).digest()).decode().rstrip("=")

def patch_wheel(source_path: Path, output_dir: Path) -> Path:
    if not source_path.is_file() or source_path.suffix != ".whl":
        raise ValueError("Informe um arquivo .whl existente")
    output_dir.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(source_path) as src:
        names = src.namelist()
        if any(n.endswith(("RECORD.jws", "RECORD.p7s")) for n in names):
            raise ValueError("Wheel assinado: a alteração invalidaria a assinatura")
        metadata_paths = [n for n in names if n.endswith(".dist-info/METADATA")]
        if len(metadata_paths) != 1:
            raise ValueError("Wheel deve conter exatamente um METADATA")
        meta_path = metadata_paths[0]
        dist_info = meta_path.rsplit("/", 1)[0]
        metadata = src.read(meta_path).decode("utf-8")
        if not re.search(r"(?im)^Name:\s*wreq\s*$", metadata):
            raise ValueError("O wheel não é o pacote wreq")
        version = re.search(r"(?im)^Version:\s*(\S+)\s*$", metadata)
        if not version or version.group(1) not in (SOURCE_VERSION, PATCHED_VERSION):
            raise ValueError("Versão do wreq inesperada")
        if REDIRECT_PATH not in names:
            raise ValueError("Wheel não contém wreq/redirect.py")
        redirect = patch_redirect(src.read(REDIRECT_PATH))
        if version.group(1) == PATCHED_VERSION and redirect == src.read(REDIRECT_PATH):
            out = output_dir / source_path.name
            if out.resolve() != source_path.resolve():
                out.write_bytes(source_path.read_bytes())
            return out
        metadata = re.sub(r"(?im)^Version:\s*0\.12\.3\s*$", "Version: " + PATCHED_VERSION, metadata, count=1)
        new_dist = dist_info.replace("wreq-0.12.3.dist-info", "wreq-0.12.3+aurora1.dist-info")
        if new_dist == dist_info:
            raise ValueError("Nome do diretório dist-info inesperado: " + dist_info)
        files = {}
        for name in names:
            if name.endswith("/") or name.endswith(".dist-info/RECORD"):
                continue
            renamed = name.replace(dist_info + "/", new_dist + "/", 1) if name.startswith(dist_info + "/") else name
            if name == REDIRECT_PATH:
                files[renamed] = redirect
            elif name == meta_path:
                files[renamed] = metadata.encode("utf-8")
            else:
                files[renamed] = src.read(name)
    record_path = new_dist + "/RECORD"
    record = io.StringIO(newline="")
    writer = csv.writer(record, lineterminator="\n")
    for name, data in sorted(files.items()):
        writer.writerow((name, digest(data), str(len(data))))
    writer.writerow((record_path, "", ""))
    files[record_path] = record.getvalue().encode("utf-8")
    out_name = re.sub(r"^wreq-0\.12\.3(?=-)", "wreq-" + PATCHED_VERSION, source_path.name, count=1)
    if out_name == source_path.name:
        raise ValueError("Nome do wheel não corresponde a wreq 0.12.3")
    output_path = output_dir / out_name
    with zipfile.ZipFile(output_path, "w", compression=zipfile.ZIP_DEFLATED) as dst:
        for name, data in sorted(files.items()):
            dst.writestr(name, data)
    with zipfile.ZipFile(output_path) as check:
        metas = [n for n in check.namelist() if n.endswith(".dist-info/METADATA")]
        records = [n for n in check.namelist() if n.endswith(".dist-info/RECORD")]
        if len(metas) != 1 or len(records) != 1:
            raise ValueError("Wheel corrigido falhou na validação estrutural")
        if "Version: " + PATCHED_VERSION not in check.read(metas[0]).decode("utf-8"):
            raise ValueError("Versão corrigida ausente do METADATA")
        for member, checksum, size in csv.reader(io.StringIO(check.read(records[0]).decode("utf-8"))):
            if member == records[0]:
                continue
            data = check.read(member)
            if checksum != digest(data) or size != str(len(data)):
                raise ValueError("RECORD inválido: " + member)
    return output_path

def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", required=True, type=Path)
    parser.add_argument("--output-dir", required=True, type=Path)
    args = parser.parse_args()
    try:
        result = patch_wheel(args.input, args.output_dir)
    except (OSError, ValueError, UnicodeError, zipfile.BadZipFile) as exc:
        print("ERRO:", exc, file=sys.stderr)
        return 1
    print("Wheel corrigido:", result)
    print("SHA-256:", hashlib.sha256(result.read_bytes()).hexdigest())
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
