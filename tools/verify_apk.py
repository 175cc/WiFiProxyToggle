#!/usr/bin/env python3
"""结构与 ZIP 对齐检查；签名证书由 Sign.java 中的 apksig 再验证。"""
import struct
import sys
import zipfile


def chunk_header(data, offset, end):
    if offset + 8 > end:
        raise ValueError("chunk header 越界 at %#x" % offset)
    kind, header_size, size = struct.unpack_from("<HHI", data, offset)
    if header_size < 8 or size < header_size or offset + size > end:
        raise ValueError("invalid chunk %#x type=%#x header=%d size=%d" % (offset, kind, header_size, size))
    return kind, header_size, size


def check_manifest(data):
    kind, header, size = chunk_header(data, 0, len(data))
    if kind != 0x0003 or header != 8 or size != len(data):
        raise ValueError("AndroidManifest.xml outer chunk invalid")
    offset = header
    seen = 0
    ids = ()
    permission_found = False
    strings = ()
    while offset < size:
        chunk_kind, chunk_hdr, chunk_size = chunk_header(data, offset, size)
        ext = offset + chunk_hdr
        end = offset + chunk_size
        if chunk_kind == 0x0001:  # string pool
            count = struct.unpack_from('<I', data, offset + 8)[0]
            strings_start = struct.unpack_from('<I', data, offset + 20)[0]
            offsets = struct.unpack_from('<%dI' % count, data, offset + chunk_hdr) if count else ()
            decoded = []
            for rel in offsets:
                pos = offset + strings_start + rel
                units = struct.unpack_from('<H', data, pos)[0]
                raw = data[pos + 2:pos + 2 + units * 2]
                decoded.append(raw.decode('utf-16-le'))
            strings = tuple(decoded)
        elif chunk_kind == 0x0180:  # resource map, indexed by the name string's index
            ids = tuple(v for (v,) in struct.iter_unpack('<I', data[ext:end]))
        elif chunk_kind == 0x0102:  # ResXMLTree_attrExt on a start element
            if ext + 20 > end:
                raise ValueError('AXML start tag truncated')
            tag_index = struct.unpack_from("<I", data, ext + 4)[0]
            tag = strings[tag_index] if tag_index < len(strings) else ""
            start, step, count = struct.unpack_from('<HHH', data, ext + 8)
            if start < 20 or step < 20 or ext + start + step * count > end:
                raise ValueError('AXML attribute array invalid')
            prev = 0
            for j in range(count):
                ns, key = struct.unpack_from('<II', data, ext + start + j * step)
                raw_value = struct.unpack_from('<I', data, ext + start + j * step + 8)[0]
                value_type = data[ext + start + j * step + 15]
                value_data = struct.unpack_from('<I', data, ext + start + j * step + 16)[0]
                key_name = strings[key] if key < len(strings) else ""
                if tag == "uses-permission" and key_name == "name" and value_type == 0x03 and value_data < len(strings):
                    permission_found = permission_found or strings[value_data] == "android.permission.POST_NOTIFICATIONS"
                if ns == 0xffffffff:
                    continue
                if key >= len(ids) or ids[key] == 0:
                    raise ValueError('AXML attribute missing from resource map')
                if ids[key] < prev:
                    raise ValueError('AXML attribute order: %#010x after %#010x' % (ids[key], prev))
                prev = ids[key]
        offset = end
        seen += 1
    if offset != size or seen < 10:
        raise ValueError("AndroidManifest.xml chunk layout incomplete")
    if not permission_found:
        raise ValueError("AndroidManifest.xml missing POST_NOTIFICATIONS uses-permission")


def check_arsc(data):
    kind, header, size = chunk_header(data, 0, len(data))
    if kind != 0x0002 or header != 12 or size != len(data):
        raise ValueError("resources.arsc table header invalid")
    package_count = struct.unpack_from("<I", data, 8)[0]
    if package_count != 1:
        raise ValueError("expected one resource package, got %d" % package_count)
    offset = header
    _, _, pool_size = chunk_header(data, offset, size)
    if struct.unpack_from("<I", data, offset + 8)[0] < 2:
        raise ValueError("global string pool missing resource file paths")
    offset += pool_size
    kind, package_header, package_size = chunk_header(data, offset, size)
    if kind != 0x0200 or package_header < 288:
        raise ValueError("resource package header invalid")
    package_end = offset + package_size
    child = offset + package_header
    observed_spec = False
    observed_types = 0
    while child < package_end:
        child_kind, child_header, child_size = chunk_header(data, child, package_end)
        if child_kind == 0x0202:
            if child_header != 16:
                raise ValueError("typeSpec header size invalid")
            observed_spec = True
        elif child_kind == 0x0201:
            if child_header != 84:
                raise ValueError("type chunk header size invalid")
            entry_count = struct.unpack_from("<I", data, child + 12)[0]
            entries_start = struct.unpack_from("<I", data, child + 16)[0]
            if entries_start < child_header or entries_start > child_size:
                raise ValueError("type chunk entriesStart invalid")
            if child_header + entry_count * 4 > child_size:
                raise ValueError("type chunk offset array truncated")
            observed_types += 1
        child += child_size
    if child != package_end or not observed_spec or observed_types != 2:
        raise ValueError("resource package chunk set incomplete")


def check_zip(path):
    with zipfile.ZipFile(path, "r") as apk:
        names = set(apk.namelist())
        required = {"AndroidManifest.xml", "classes.dex", "resources.arsc",
                    "res/drawable/ic_launcher_mdpi.png", "res/drawable/ic_launcher_xxxhdpi.png"}
        missing = required - names
        if missing:
            raise ValueError("APK missing entries: " + ", ".join(sorted(missing)))
        check_manifest(apk.read("AndroidManifest.xml"))
        check_arsc(apk.read("resources.arsc"))
        for name in ("classes.dex", "resources.arsc"):
            info = apk.getinfo(name)
            if info.compress_type != zipfile.ZIP_STORED:
                raise ValueError("%s must be stored, not compressed" % name)
            with open(path, "rb") as stream:
                stream.seek(info.header_offset)
                local = stream.read(30)
            if local[:4] != b"PK\x03\x04":
                raise ValueError("bad local ZIP header for " + name)
            name_len, extra_len = struct.unpack_from("<HH", local, 26)
            data_offset = info.header_offset + 30 + name_len + extra_len
            if data_offset % 4:
                raise ValueError("%s data is not 4-byte aligned" % name)
        if not apk.read("classes.dex").startswith(b"dex\n"):
            raise ValueError("classes.dex magic invalid")


def main():
    if len(sys.argv) != 2:
        raise SystemExit("usage: verify_apk.py file.apk")
    check_zip(sys.argv[1])
    print("APK structure and alignment checks passed")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print("APK verification failed: %s" % error, file=sys.stderr)
        raise
