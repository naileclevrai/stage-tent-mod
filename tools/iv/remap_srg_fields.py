"""Rewrite SRG member names in a production mod jar to official names.

The dev game uses official names. Mods dropped in run/mods keep f_123_ / m_123_
names, and Mixin shadows are not rewritten by the refmap. Only exact UTF-8
constant-pool entries are renamed, so descriptors and refmap strings stay intact.
"""
import re
import struct
import sys
import zipfile
from pathlib import Path

MEMBER = re.compile(rb"[fm]_\d+_")


def load_names(srg_path: Path) -> dict[bytes, bytes]:
    names: dict[bytes, bytes] = {}
    for line in srg_path.read_text(encoding="utf-8").splitlines():
        kind = line[:4]
        if kind not in ("FD: ", "MD: "):
            continue
        parts = line.split(" ")
        left = parts[1]
        right = parts[3] if kind == "MD: " else parts[2]
        src = left.rsplit("/", 1)[1].encode("ascii")
        dst = right.rsplit("/", 1)[1].encode("ascii")
        if not MEMBER.fullmatch(src):
            continue
        prev = names.get(src)
        if prev is not None and prev != dst:
            raise SystemExit(f"ambiguous member {src!r}: {prev!r} vs {dst!r}")
        names[src] = dst
    return names


def utf8_entries(data: bytearray) -> list[tuple[int, int, bytes]]:
    if data[:4] != b"\xca\xfe\xba\xbe":
        return []
    count = struct.unpack_from(">H", data, 8)[0]
    pos = 10
    found = []
    index = 1
    while index < count:
        tag = data[pos]
        if tag == 1:
            length = struct.unpack_from(">H", data, pos + 1)[0]
            raw = bytes(data[pos + 3 : pos + 3 + length])
            found.append((pos, length, raw))
            pos += 3 + length
        elif tag in (7, 8, 16, 19, 20):
            pos += 3
        elif tag in (15,):
            pos += 4
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            pos += 5
        elif tag in (5, 6):
            pos += 9
            index += 1
        else:
            raise SystemExit(f"unknown constant tag {tag} at {pos}")
        index += 1
    return found


def remap_class(data: bytes, names: dict[bytes, bytes]) -> bytes:
    buf = bytearray(data)
    # Walk from the end so earlier offsets stay valid while we splice.
    for pos, length, raw in reversed(utf8_entries(buf)):
        dst = names.get(raw)
        if dst is None or dst == raw:
            continue
        buf[pos + 1 : pos + 3] = struct.pack(">H", len(dst))
        buf[pos + 3 : pos + 3 + length] = dst
    return bytes(buf)


def main() -> None:
    srg = Path(sys.argv[1])
    src = Path(sys.argv[2])
    dst = Path(sys.argv[3])
    names = load_names(srg)
    changed = 0
    with zipfile.ZipFile(src, "r") as zin, zipfile.ZipFile(dst, "w") as zout:
        for info in zin.infolist():
            payload = zin.read(info.filename)
            if info.filename.endswith(".class"):
                updated = remap_class(payload, names)
                if updated != payload:
                    changed += 1
                    payload = updated
            zout.writestr(info, payload)
    print(f"remapped {changed} classes")


if __name__ == "__main__":
    main()
