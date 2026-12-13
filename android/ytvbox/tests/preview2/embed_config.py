"""Inject operator-provided configuration into an unsigned APK copy; no networking.

Sign and align the output using Android SDK tools before installing.
The source APK and configuration archive are never modified.
"""
import argparse
import json
from pathlib import Path
import zipfile

NAMES = ("index.json", "vod.json", "tv8.json", "warehouse.txt", "live.txt")
ROOT = "assets/__tvx_builtin__/"

def embed(apk, archive, output):
    if apk.resolve() == output.resolve() or archive.resolve() == output.resolve():
        raise ValueError("Output must differ from the inputs")
    with zipfile.ZipFile(archive) as sources:
        if sources.testzip() is not None:
            raise ValueError("Corrupted configuration archive")
        data = {}
        for name in NAMES:
            key = "TVX/" + name
            matches = [info for info in sources.infolist() if info.filename == key]
            if len(matches) != 1 or not 0 < matches[0].file_size <= 16 * 1024 * 1024:
                raise ValueError("Missing, duplicate or oversized configuration: " + name)
            data[name] = sources.read(matches[0])
        index = json.loads(data["index.json"].decode("utf-8-sig"))
        if not isinstance(index.get("urls"), list) or not index["urls"]:
            raise ValueError("Invalid embedded directory")
    with zipfile.ZipFile(apk) as original, zipfile.ZipFile(output, "w") as packaged:
        for entry in original.infolist():
            name = entry.filename
            upper = name.upper()
            # Drop only old APK signing files. A new signature is required.
            if name.startswith(ROOT) or (upper.startswith("META-INF/") and
                    (upper == "META-INF/MANIFEST.MF" or upper.endswith((".SF", ".RSA", ".DSA", ".EC")))):
                continue
            packaged.writestr(entry, original.read(entry))
        for name, payload in data.items():
            packaged.writestr(ROOT + name, payload, compress_type=zipfile.ZIP_DEFLATED)
    with zipfile.ZipFile(output) as verified:
        if verified.testzip() is not None:
            raise ValueError("Corrupted output APK")
        for name, payload in data.items():
            if verified.read(ROOT + name) != payload:
                raise ValueError("Embedded payload mismatch: " + name)
    print("EMBEDDED_SOURCE_BYTES_OK")

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", type=Path)
    parser.add_argument("archive", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    embed(args.apk, args.archive, args.output)
