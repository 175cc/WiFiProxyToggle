#!/usr/bin/env python3
"""生成最小有效的 resources.arsc：drawable/ic_launcher 的两种密度配置。"""
import os
import struct
import sys


def u16(value):
    return struct.pack("<H", value & 0xffff)


def u32(value):
    return struct.pack("<I", value & 0xffffffff)


def string_pool(items):
    data = bytearray()
    offsets = []
    for text in items:
        encoded = text.encode("utf-8")
        char_count = len(text)
        if char_count >= 128 or len(encoded) >= 128:
            raise ValueError("resource path too long for compact string pool entry")
        offsets.append(len(data))
        data.extend((char_count, len(encoded)))
        data.extend(encoded)
        data.append(0)
    while len(data) % 4:
        data.append(0)
    header_size = 28
    strings_start = header_size + 4 * len(items)
    chunk_size = strings_start + len(data)
    header = (u16(0x0001) + u16(header_size) + u32(chunk_size)
              + u32(len(items)) + u32(0) + u32(0x100)
              + u32(strings_start) + u32(0))
    return header + b"".join(u32(offset) for offset in offsets) + bytes(data)


def empty_pool():
    return string_pool([])


def type_spec():
    body = bytes((2, 0)) + u16(0) + u32(1) + u32(0)
    return u16(0x0202) + u16(16) + u32(8 + len(body)) + body


def type_chunk(density, file_index):
    config = bytearray(64)
    struct.pack_into("<I", config, 0, len(config))
    struct.pack_into("<H", config, 14, density)
    entry = u16(8) + u16(0) + u32(0) + u16(8) + bytes((0, 3)) + u32(file_index)
    entries_start = 84 + 4
    body = (bytes((2, 0)) + u16(0) + u32(1) + u32(entries_start)
            + bytes(config) + u32(0) + entry)
    chunk = u16(0x0201) + u16(84) + u32(8 + len(body)) + body
    assert len(chunk) == 84 + 4 + len(entry)
    return chunk


def build_arsc():
    package_name = "com.eta.wifiproxy"
    files = ["res/drawable/ic_launcher_mdpi.png", "res/drawable/ic_launcher_xxxhdpi.png"]
    global_pool = string_pool(files)
    type_strings = string_pool(["attr", "drawable"])
    key_strings = string_pool(["ic_launcher"])
    package_chunks = type_strings + key_strings + type_spec() + type_chunk(160, 0) + type_chunk(640, 1)
    encoded_name = package_name.encode("utf-16-le") + b"\0\0"
    name_field = encoded_name + b"\0" * (256 - len(encoded_name))
    package_header_size = 288
    package_size = package_header_size + len(package_chunks)
    package_header = (u16(0x0200) + u16(package_header_size) + u32(package_size)
                      + u32(0x7f) + name_field + u32(package_header_size) + u32(0)
                      + u32(package_header_size + len(type_strings)) + u32(0) + u32(0))
    package = package_header + package_chunks
    body = global_pool + package
    table = u16(0x0002) + u16(12) + u32(12 + len(body)) + u32(1) + body
    assert len(package_header) == package_header_size
    assert len(table) == 12 + len(body)
    return table


def main():
    output = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.environ.get("WIFI_PROXY_BUILD_DIR", "build"), "resources.arsc")
    data = build_arsc()
    os.makedirs(os.path.dirname(output) or ".", exist_ok=True)
    with open(output, "wb") as stream:
        stream.write(data)
    print("generated %s (%d bytes)" % (output, len(data)))


if __name__ == "__main__":
    main()
