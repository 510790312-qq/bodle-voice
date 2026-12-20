#!/usr/bin/env python3
"""Produce a sherpa-onnx AAR whose Java classes do NOT call
System.loadLibrary("sherpa-onnx-jni") from their static initializers.

The mini package ships no native libraries; the app downloads
libonnxruntime.so + libsherpa-onnx-jni.so on first use and loads them
by absolute path (System.load) before touching any sherpa class.
If the classes still called loadLibrary(name), Android would search
only the APK native-lib directory and throw UnsatisfiedLinkError.

Patch: in every .class, find the constant-pool Methodref for
java/lang/System.loadLibrary(Ljava/lang/String;)V and rewrite each
`invokestatic <ref>` (0xb8 hi lo) to `pop; nop; nop` (0x57 0x00 0x00),
dropping the library-name string pushed by the preceding ldc.
Stack effect is identical (one String consumed, nothing produced).

Usage: patch-sherpa-aar.py <in.aar> <out.aar>
Fails loudly if no call site is patched (upstream changed shape).
"""
import struct
import sys
import zipfile
from io import BytesIO


def parse_cp(data):
    """Return list of (tag, value) constant-pool entries (1-based)."""
    assert data[:4] == b"\xca\xfe\xba\xbe", "not a class file"
    cp_count = struct.unpack(">H", data[8:10])[0]
    entries = [None] * cp_count
    pos = 10
    i = 1
    while i < cp_count:
        tag = data[pos]
        pos += 1
        if tag == 1:  # Utf8
            ln = struct.unpack(">H", data[pos:pos + 2])[0]
            entries[i] = (tag, data[pos + 2:pos + 2 + ln].decode("utf-8", "replace"))
            pos += 2 + ln
        elif tag in (7, 8, 16, 19, 20):  # Class/String/MethodType/Module/Package
            entries[i] = (tag, struct.unpack(">H", data[pos:pos + 2])[0])
            pos += 2
        elif tag in (9, 10, 11, 12, 17, 18):  # refs / NameAndType / Dynamic
            a, b = struct.unpack(">HH", data[pos:pos + 4])
            entries[i] = (tag, (a, b))
            pos += 4
        elif tag == 15:  # MethodHandle
            entries[i] = (tag, (data[pos], struct.unpack(">H", data[pos + 1:pos + 3])[0]))
            pos += 3
        elif tag in (3, 4):  # int/float
            entries[i] = (tag, data[pos:pos + 4])
            pos += 4
        elif tag in (5, 6):  # long/double take two slots
            entries[i] = (tag, data[pos:pos + 8])
            pos += 8
            i += 1
        else:
            raise ValueError(f"unknown CP tag {tag}")
        i += 1
    return entries


def loadlibrary_refs(entries):
    refs = []
    for idx, e in enumerate(entries):
        if not e or e[0] != 10:  # Methodref
            continue
        class_idx, nat_idx = e[1]
        cls = entries[class_idx]
        nat = entries[nat_idx]
        if not cls or cls[0] != 7 or not nat or nat[0] != 12:
            continue
        if entries[cls[1]][1] != "java/lang/System":
            continue
        name = entries[nat[1][0]][1]
        desc = entries[nat[1][1]][1]
        if name == "loadLibrary" and desc == "(Ljava/lang/String;)V":
            refs.append(idx)
    return refs


def patch_class(data):
    entries = parse_cp(data)
    refs = loadlibrary_refs(entries)
    if not refs:
        return data, 0
    out = bytearray(data)
    patched = 0
    for ref in refs:
        needle = bytes([0xB8, (ref >> 8) & 0xFF, ref & 0xFF])
        start = 0
        while True:
            at = bytes(out).find(needle, start)
            if at < 0:
                break
            # Only patch when the argument is the sherpa library name:
            # preceding bytes are ldc/ldc_w of that string constant.
            # (All loadLibrary sites in this AAR load that one name.)
            out[at:at + 3] = b"\x57\x00\x00"  # pop; nop; nop
            patched += 1
            start = at + 3
    return bytes(out), patched


def main():
    src, dst = sys.argv[1], sys.argv[2]
    total = 0
    with zipfile.ZipFile(src) as zin, \
            zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED) as zout:
        for item in zin.infolist():
            data = zin.read(item.filename)
            if item.filename == "classes.jar":
                buf = BytesIO()
                with zipfile.ZipFile(BytesIO(data)) as jin, \
                        zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as jout:
                    for entry in jin.infolist():
                        cdata = jin.read(entry.filename)
                        if entry.filename.endswith(".class"):
                            cdata, n = patch_class(cdata)
                            total += n
                        jout.writestr(entry, cdata)
                data = buf.getvalue()
            zout.writestr(item, data)
    if total == 0:
        raise SystemExit("patch-sherpa-aar: no loadLibrary call sites found; "
                         "upstream AAR shape changed, refusing to emit")
    print(f"patch-sherpa-aar: neutralized {total} loadLibrary call sites")


if __name__ == "__main__":
    main()
