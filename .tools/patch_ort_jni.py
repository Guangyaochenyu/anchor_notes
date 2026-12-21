#!/usr/bin/env python3
"""把 ONNX Runtime 的 Java 桥接库改成和包内那份运行时对得上。

背景：
  - 包里已经有一份 libonnxruntime.so（1.28.2），是给语音识别（sherpa-onnx）用的，
    不能再换：sherpa 的桥接库要求符号版本 @VERS_1.28.2。
  - 离线 OCR 要用官方 AAR 的 Java 层，它带的 libonnxruntime4j_jni.so 要求 @VERS_1.28.0。
  - 动态链接器按版本索引匹配（不是按名字）：要求方的 .gnu.version 里记的索引，
    和被加载库的版本定义对不上，就报
    "cannot locate symbol OrtGetApiBase"，dlopen 直接失败。

做法：
  把桥接库里"指向 libonnxruntime.so"的那批符号的版本索引改成 VER_NDX_GLOBAL（1），
  也就是"这些符号不挑版本"。链接器这时只按名字找，任何提供这些符号的运行时都能满足，
  包内那份 1.28.2 自然就对上了。sherpa 那几个库一个字都不用动。

用法：python3 .tools/patch_ort_jni.py
"""
import os
import struct
import urllib.request
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JNI = os.path.join(ROOT, "src/app/src/main/jniLibs")

AAR_URL = "https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.28.0/onnxruntime-android-1.28.0.aar"
AAR_PATH = "/tmp/onnxruntime-android-1.28.0.aar"

BRIDGE = "libonnxruntime4j_jni.so"
RUNTIME = "libonnxruntime.so"
ABIS = ["arm64-v8a", "x86_64"]

VER_NDX_GLOBAL = 1
SHT_DYNSYM = 11
SHT_GNU_VERSYM = 0x6FFFFFFF
SHT_GNU_VERNEED = 0x6FFFFFFE
SHN_UNDEF = 0
VER_NDX_2 = 2


def fetch_aar():
    if os.path.exists(AAR_PATH):
        return AAR_PATH
    print("下载 " + AAR_URL)
    with urllib.request.urlopen(AAR_URL, timeout=300) as response:
        data = response.read()
    with open(AAR_PATH, "wb") as out:
        out.write(data)
    return AAR_PATH


def read_sections(raw):
    e_shoff = struct.unpack_from("<Q", raw, 0x28)[0]
    e_shentsize = struct.unpack_from("<H", raw, 0x3A)[0]
    e_shnum = struct.unpack_from("<H", raw, 0x3C)[0]
    e_shstrndx = struct.unpack_from("<H", raw, 0x3E)[0]
    headers = []
    for i in range(e_shnum):
        base = e_shoff + i * e_shentsize
        headers.append(struct.unpack_from("<IIQQQQIIQQ", raw, base))
    strtab_off = headers[e_shstrndx][4]
    out = []
    for fields in headers:
        sh_name = fields[0]
        end = raw.index(b"\x00", strtab_off + sh_name)
        name = raw[strtab_off + sh_name:end].decode("utf-8", "replace")
        out.append((name, fields[1], fields[4], fields[5], fields[6], fields[9]))
    return out


def cstr(raw, base, offset):
    end = raw.index(b"\x00", base + offset)
    return raw[base + offset:end]


def runtime_version_indices(raw, sections, dynstr_off):
    """版本需求里指向 libonnxruntime.so 的那些版本索引。"""
    need = next((s for s in sections if s[1] == SHT_GNU_VERNEED), None)
    if need is None:
        return set()
    indices = set()
    off = need[2]
    limit = need[2] + need[3]
    while off < limit:
        _vn_version, vn_cnt, vn_file, vn_aux, vn_next = struct.unpack_from("<HHIII", raw, off)
        if cstr(raw, dynstr_off, vn_file) == RUNTIME.encode():
            aux = off + vn_aux
            for _ in range(vn_cnt):
                _hash, _flags, vna_other, _name, aux_next = struct.unpack_from("<IHHII", raw, aux)
                indices.add(vna_other)
                if aux_next == 0:
                    break
                aux += aux_next
        if vn_next == 0:
            break
        off += vn_next
    return indices


def patch(raw, name):
    raw = bytearray(raw)
    sections = read_sections(raw)
    dynsym = next((s for s in sections if s[1] == SHT_DYNSYM), None)
    versym = next((s for s in sections if s[1] == SHT_GNU_VERSYM), None)
    if dynsym is None or versym is None:
        raise SystemExit("找不到 .dynsym 或 .gnu.version：" + name)
    strtab_off = sections[dynsym[4]][2]
    entry = dynsym[5] if dynsym[5] else 24
    count = dynsym[3] // entry
    targets = runtime_version_indices(raw, sections, strtab_off)
    if not targets:
        raise SystemExit("版本需求表里没有 " + RUNTIME + "：" + name)
    changed = 0
    for i in range(count):
        offset = versym[2] + i * 2
        index = struct.unpack_from("<H", raw, offset)[0]
        if index in targets:
            struct.pack_into("<H", raw, offset, VER_NDX_GLOBAL)
            changed += 1
    print("  " + name + "：" + str(changed) + " 个符号的版本需求改成不挑版本")
    if changed == 0:
        raise SystemExit("一个符号都没改，不对劲：" + name)
    return bytes(raw)


def main():
    aar = fetch_aar()
    with zipfile.ZipFile(aar) as zf:
        for abi in ABIS:
            entry = "jni/" + abi + "/" + BRIDGE
            raw = zf.read(entry)
            print(abi + ":")
            raw = patch(raw, BRIDGE)
            target_dir = os.path.join(JNI, abi)
            os.makedirs(target_dir, exist_ok=True)
            target = os.path.join(target_dir, BRIDGE)
            with open(target, "wb") as out:
                out.write(raw)
            print("  写入 " + target + " (" + str(len(raw)) + " 字节)")


if __name__ == "__main__":
    main()
