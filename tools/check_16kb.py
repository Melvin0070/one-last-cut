#!/usr/bin/env python3
"""Fail if a 64-bit native library in an APK would not load on a 16 KB page kernel.

Usage: tools/check_16kb.py app.apk [more.apk ...]

Checks the ELF load segments. The zip offsets are zipalign's job: zipalign -c -P 16 4 app.apk
"""
import struct
import sys
import zipfile

PAGE = 16 * 1024
PT_LOAD = 1
EM_QDSP6 = 164


def load_alignments(elf: bytes) -> list[int]:
    if elf[:4] != b"\x7fELF" or elf[4] != 2 or elf[5] != 1:
        raise ValueError("not a little-endian 64-bit ELF file")
    phoff = struct.unpack_from("<Q", elf, 32)[0]
    phentsize, phnum = struct.unpack_from("<HH", elf, 54)
    headers = (phoff + i * phentsize for i in range(phnum))
    return [struct.unpack_from("<Q", elf, at + 48)[0] for at in headers
            if struct.unpack_from("<I", elf, at)[0] == PT_LOAD]


def is_hexagon_image(elf: bytes) -> bool:
    """Qualcomm's NPU skel libraries are 32-bit code for the DSP; the app only hands their path to the driver."""
    return elf[:4] == b"\x7fELF" and elf[4] == 1 and struct.unpack_from("<H", elf, 18)[0] == EM_QDSP6


def main(apks: list[str]) -> int:
    bad = 0
    for path in apks:
        with zipfile.ZipFile(path) as apk:
            names = [n for n in apk.namelist() if n.endswith(".so")]
            print(f"{path}: {len(names)} native libraries")
            for name in names:
                if not name.startswith("lib/arm64-v8a/"):
                    print(f"  FAIL {name}: only arm64-v8a is shipped")
                    bad += 1
                    continue
                elf = apk.read(name)
                if is_hexagon_image(elf):
                    print(f"  skip {name}: Hexagon DSP image, never mapped by the Android linker")
                    continue
                alignments = load_alignments(elf)
                ok = bool(alignments) and all(a >= PAGE and a % PAGE == 0 for a in alignments)
                print(f"  {'ok  ' if ok else 'FAIL'} {name}: load alignment {sorted(set(alignments))}")
                bad += not ok
    return 1 if bad else 0


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    sys.exit(main(sys.argv[1:]))
