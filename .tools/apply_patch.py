#!/usr/bin/env python3
"""在远端把差分补丁还原成完整的 APK。

用法: python3 apply_patch.py <旧包> <补丁> <新包> [期望的 sha256]

还原出来的文件与编译产物逐字节相同（签名仍然有效，不用重新签）。
补丁段类型：0x00 拷贝 / 0x01 字面量 / 0x02 zlib 压缩字面量 / 0x03 重复块。
"""
import hashlib
import struct
import sys
import zlib

MAGIC = b'ANPK2\n'
CHUNK = 1 << 20


def sha256(path):
    h = hashlib.sha256()
    with open(path, 'rb') as fh:
        while True:
            data = fh.read(CHUNK)
            if not data:
                break
            h.update(data)
    return h.hexdigest()


def copy_exact(pf, out, length):
    remaining = length
    while remaining > 0:
        data = pf.read(min(CHUNK, remaining))
        if not data:
            raise SystemExit('补丁不完整')
        out.write(data)
        remaining -= len(data)


def apply(old_path, patch_path, new_path):
    with open(patch_path, 'rb') as pf:
        if pf.read(len(MAGIC)) != MAGIC:
            raise SystemExit('补丁格式不对')
        count = struct.unpack('<I', pf.read(4))[0]
        src = open(old_path, 'rb')
        out = open(new_path, 'wb')
        for _ in range(count):
            kind = pf.read(1)
            if kind == b'\x00':
                off, length = struct.unpack('<QQ', pf.read(16))
                src.seek(off)
                remaining = length
                while remaining > 0:
                    data = src.read(min(CHUNK, remaining))
                    if not data:
                        raise SystemExit('旧文件不够长')
                    out.write(data)
                    remaining -= len(data)
            elif kind == b'\x01':
                length, = struct.unpack('<Q', pf.read(8))
                copy_exact(pf, out, length)
            elif kind == b'\x02':
                raw_len, comp_len = struct.unpack('<QQ', pf.read(16))
                data = pf.read(comp_len)
                if len(data) != comp_len:
                    raise SystemExit('补丁不完整')
                plain = zlib.decompress(data)
                if len(plain) != raw_len:
                    raise SystemExit('解压后长度对不上')
                out.write(plain)
            elif kind == b'\x03':
                block_len, times = struct.unpack('<QQ', pf.read(16))
                block = pf.read(block_len)
                if len(block) != block_len:
                    raise SystemExit('补丁不完整')
                for _ in range(times):
                    out.write(block)
            else:
                raise SystemExit('补丁里出现未知段类型')
        src.close()
        out.close()


def main():
    if len(sys.argv) < 4:
        raise SystemExit('用法: apply_patch.py <旧包> <补丁> <新包> [期望sha256]')
    old_path, patch_path, new_path = sys.argv[1:4]
    apply(old_path, patch_path, new_path)
    digest = sha256(new_path)
    print('restore done sha256 =', digest)
    if len(sys.argv) > 4 and sys.argv[4].lower() != digest.lower():
        raise SystemExit('sha mismatch: want ' + sys.argv[4] + ' got ' + digest)
    print('校验通过')


if __name__ == '__main__':
    main()
