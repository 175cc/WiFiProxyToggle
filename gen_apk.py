#!/usr/bin/env python3
"""使用本项目自带的二进制 AXML/ARSC 生成器组装未签名 APK。"""
import os
import struct
import sys
import zipfile

TYPE_STRING = 0x03
TYPE_REFERENCE = 0x01
TYPE_INT_DEC = 0x10
TYPE_INT_BOOLEAN = 0x12
NS = "http://schemas.android.com/apk/res/android"
RES_ATTRS = sorted([
    ("label", 0x01010001, TYPE_STRING),
    ("name", 0x01010003, TYPE_STRING),
    ("icon", 0x01010002, TYPE_REFERENCE),
    ("exported", 0x01010010, TYPE_INT_BOOLEAN),
    ("minSdkVersion", 0x0101020c, TYPE_INT_DEC),
    ("versionCode", 0x0101021b, TYPE_INT_DEC),
    ("versionName", 0x0101021c, TYPE_STRING),
    ("targetSdkVersion", 0x01010270, TYPE_INT_DEC),
    ("allowBackup", 0x01010280, TYPE_INT_BOOLEAN),
    ("roundIcon", 0x0101052c, TYPE_REFERENCE),
], key=lambda item: item[1])
RES_INDEX = {name: index for index, (name, _, _) in enumerate(RES_ATTRS)}
RES_TYPES = {name: kind for name, _, kind in RES_ATTRS}
STRINGS = []
STRING_INDEX = {}


def string_index(value):
    if value in STRING_INDEX:
        return STRING_INDEX[value]
    index = len(STRINGS)
    STRINGS.append(value)
    STRING_INDEX[value] = index
    return index


def u16(value): return struct.pack("<H", value & 0xffff)
def u32(value): return struct.pack("<I", value & 0xffffffff)
def u8(value): return struct.pack("<B", value & 0xff)


def build_string_pool(strings):
    data = bytearray()
    offsets = []
    for text in strings:
        encoded = text.encode("utf-16-le")
        length = len(encoded) // 2
        if length >= 0x8000:
            raise ValueError("AXML string too long")
        offsets.append(len(data))
        data.extend(u16(length))
        data.extend(encoded)
        data.extend(b"\0\0")
    while len(data) % 4:
        data.append(0)
    header_size = 28
    strings_start = header_size + 4 * len(strings)
    chunk_size = strings_start + len(data)
    out = u16(0x0001) + u16(header_size) + u32(chunk_size)
    out += u32(len(strings)) + u32(0) + u32(0) + u32(strings_start) + u32(0)
    out += b"".join(u32(offset) for offset in offsets)
    return out + data


def namespace_chunk(chunk_type):
    return (u16(chunk_type) + u16(16) + u32(24) + u32(1) + u32(0xffffffff)
            + u32(string_index("android")) + u32(string_index(NS)))


def start_tag(tag, attributes):
    encoded_attributes = bytearray()
    # 属性表本身也须按资源 ID 升序，否则 PackageManager 可能读不到 android:icon。
    ordered = sorted(attributes, key=lambda a: RES_INDEX[a[0]] + 1 if a[2] else 0)
    for name, value, with_android_ns in ordered:
        name_index = string_index(name)
        if with_android_ns:
            kind = RES_TYPES[name]
            if kind == TYPE_STRING:
                data = string_index(value)
                raw = data
            elif kind == TYPE_REFERENCE:
                data = int(value)
                raw = 0xffffffff
            else:
                data = int(value)
                raw = 0xffffffff
            ns_index = string_index(NS)
        else:
            kind = TYPE_STRING
            data = string_index(value)
            raw = data
            ns_index = 0xffffffff
        encoded_attributes += u32(ns_index) + u32(name_index) + u32(raw)
        encoded_attributes += u16(8) + u8(0) + u8(kind) + u32(data)

    header_size = 16
    attribute_size = 20
    total_size = header_size + 20 + len(encoded_attributes)
    out = u16(0x0102) + u16(header_size) + u32(total_size)
    out += u32(1) + u32(0xffffffff) + u32(0xffffffff) + u32(string_index(tag))
    out += u16(20) + u16(attribute_size) + u16(len(attributes)) + u16(0) + u16(0) + u16(0)
    out += encoded_attributes
    assert len(out) == total_size
    return out


def end_tag(tag):
    return (u16(0x0103) + u16(16) + u32(24) + u32(1) + u32(0xffffffff)
            + u32(0xffffffff) + u32(string_index(tag)))


def build_manifest():
    STRINGS.clear()
    STRING_INDEX.clear()
    for name, _, _ in RES_ATTRS:
        string_index(name)
    string_index("android")
    string_index(NS)
    body = bytearray()
    body += namespace_chunk(0x0100)
    body += start_tag("manifest", [
        ("package", "com.eta.wifiproxy", False),
        ("versionCode", 6, True),
        ("versionName", "2.1.3", True),
    ])
    body += start_tag("uses-permission", [("name", "android.permission.POST_NOTIFICATIONS", True)])
    body += end_tag("uses-permission")
    body += start_tag("uses-permission", [("name", "android.permission.INTERNET", True)])
    body += end_tag("uses-permission")
    body += start_tag("uses-sdk", [("minSdkVersion", 33, True), ("targetSdkVersion", 35, True)])
    body += end_tag("uses-sdk")
    body += start_tag("application", [
        ("label", "WiFi代理设置", True),
        ("allowBackup", 0, True),
        ("icon", 0x7f020000, True),
        ("roundIcon", 0x7f020000, True),
    ])
    body += start_tag("activity", [
        ("name", "com.eta.wifiproxy.MainActivity", True),
        ("exported", 1, True),
    ])
    body += start_tag("intent-filter", [])
    body += start_tag("action", [("name", "android.intent.action.MAIN", True)])
    body += end_tag("action")
    body += start_tag("category", [("name", "android.intent.category.LAUNCHER", True)])
    body += end_tag("category")
    body += end_tag("intent-filter")
    body += end_tag("activity")
    body += end_tag("application")
    body += end_tag("manifest")
    body += namespace_chunk(0x0101)

    pool = build_string_pool(STRINGS)
    resource_map = b"".join(u32(resource_id) for _, resource_id, _ in RES_ATTRS)
    resource_map_chunk = u16(0x0180) + u16(8) + u32(8 + len(resource_map)) + resource_map
    chunks = pool + resource_map_chunk + bytes(body)
    return u16(0x0003) + u16(8) + u32(8 + len(chunks)) + chunks


def add_aligned(zip_file, arcname, payload):
    offset = zip_file.fp.tell()
    name_length = len(arcname.encode("utf-8"))
    padding = (-(offset + 30 + name_length + 4)) % 4
    info = zipfile.ZipInfo(arcname, date_time=(2024, 1, 1, 0, 0, 0))
    info.compress_type = zipfile.ZIP_STORED
    info.create_system = 3
    info.external_attr = 0o100644 << 16
    info.extra = struct.pack("<HH", 0xD935, padding) + (b"\0" * padding)
    zip_file.writestr(info, payload)


def main():
    build_dir = os.environ.get("WIFI_PROXY_BUILD_DIR", "build")
    output = sys.argv[1] if len(sys.argv) > 1 else os.path.join(build_dir, "unsigned.apk")
    os.makedirs(os.path.dirname(output) or ".", exist_ok=True)
    manifest = build_manifest()
    os.makedirs(build_dir, exist_ok=True)
    with open(os.path.join(build_dir, "AndroidManifest.xml"), "wb") as stream:
        stream.write(manifest)
    with zipfile.ZipFile(output, "w") as apk:
        add_aligned(apk, "AndroidManifest.xml", manifest)
        with open(os.path.join(build_dir, "dex", "classes.dex"), "rb") as stream:
            add_aligned(apk, "classes.dex", stream.read())
        with open(os.path.join(build_dir, "resources.arsc"), "rb") as stream:
            add_aligned(apk, "resources.arsc", stream.read())
        for name in ("ic_launcher_mdpi.png", "ic_launcher_xxxhdpi.png"):
            path = os.path.join("res", "drawable", name)
            with open(path, "rb") as stream:
                add_aligned(apk, "res/drawable/" + name, stream.read())
    print("generated %s" % output)


if __name__ == "__main__":
    main()
