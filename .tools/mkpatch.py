#!/usr/bin/env python3
"""生成 APK 的字节级差分补丁（v2）。

用法: python3 mkpatch.py <旧包> <新包> <补丁文件>

补丁格式（小端）：
    魔数 "ANPK2\n" + uint32 段数
    0x00 拷贝       : uint64 旧偏移 + uint64 长度
    0x01 字面量     : uint64 长度 + 字节
    0x02 压缩字面量 : uint64 原始长度 + uint64 压缩长度 + zlib 字节
    0x03 重复块     : uint64 块长 + uint64 次数 + 块字节

做法：
  APK 是 zip，按条目名对齐比对：没变的条目直接从旧包整段拷贝，
  后面条目偏移平移也不影响。
  条目之间的对齐填充是「每 65535 字节一个假局部头 + 零」的重复结构，
  用重复段表示，几百 MB 的填充只占几十 KB。
  剩下的差异用 zlib 压缩后当字面量带走。
还原出来的文件与新包逐字节相同，签名照旧有效。
"""
import os
import struct
import sys
import zipfile
import zlib

MAGIC = b'ANPK2\n'
CHUNK = 1 << 20
LOCAL_MAGIC = b'PK\x03\x04'


def file_size(fh):
    fh.seek(0, 2)
    return fh.tell()


def local_header_len(fh, off):
    fh.seek(off)
    head = fh.read(30)
    if head[:4] != LOCAL_MAGIC:
        raise SystemExit('偏移 %d 处不是 zip 局部头' % off)
    nl, el = struct.unpack_from('<HH', head, 26)
    return 30 + nl + el


def entry_data_len(fh, info, header_len):
    if not (info.flag_bits & 0x08):
        return info.compress_size
    pos = info.header_offset + header_len + info.compress_size
    fh.seek(pos)
    return info.compress_size + (16 if fh.read(4) == b'PK\x07\x08' else 12)


def read_at(fh, off, length):
    fh.seek(off)
    return fh.read(length)


def sha_region(fh, off, length):
    h = __import__('hashlib').sha256()
    fh.seek(off)
    remaining = length
    while remaining > 0:
        data = fh.read(min(CHUNK, remaining))
        if not data:
            break
        h.update(data)
        remaining -= len(data)
    return h.digest()


def same_region(fh1, off1, fh2, off2, length):
    fh1.seek(off1)
    fh2.seek(off2)
    remaining = length
    while remaining > 0:
        n = min(CHUNK, remaining)
        if fh1.read(n) != fh2.read(n):
            return False
        remaining -= n
    return True


def detect_period(fh, start, length):
    """区段是不是「重复块」结构：返回 (第一块边界, 块长)。"""
    if length < 4096:
        return None
    head = read_at(fh, start, min(length, 1 << 20))
    first = head.find(LOCAL_MAGIC)
    if first < 0:
        return None
    second = head.find(LOCAL_MAGIC, first + 1)
    if second < 0:
        return None
    period = second - first
    if period < 64 or period > (1 << 20):
        return None
    return first, period


def is_periodic(fh, start, offset, period, count):
    total = count * period
    if total <= period:
        return True
    return same_region(fh, start + offset, fh, start + offset + period, total - period)


def emit_gap(segs, fh, start, length):
    """对齐填充这类重复结构用重复段表示，其它压不动就直接压成字面量。"""
    det = detect_period(fh, start, length)
    if det:
        first, period = det
        avail = length - first
        count = avail // period
        if count >= 2 and is_periodic(fh, start, first, period, count):
            if first > 0:
                segs.append(('L', start, first))
            segs.append(('R', read_at(fh, start + first, period), count))
            rest = avail - count * period
            if rest > 0:
                segs.append(('L', start + first + count * period, rest))
            return
    segs.append(('L', start, length))


def build(old_path, new_path, patch_path):
    zo = zipfile.ZipFile(old_path)
    zn = zipfile.ZipFile(new_path)
    old_by_name = {}
    for i in zo.infolist():
        old_by_name.setdefault(i.filename, i)
    entries = sorted(zn.infolist(), key=lambda i: i.header_offset)
    fh_o = open(old_path, 'rb')
    fh_n = open(new_path, 'rb')
    old_size = file_size(fh_o)
    new_size = file_size(fh_n)
    segs = []
    pos = 0
    for info in entries:
        hl = local_header_len(fh_n, info.header_offset)
        dl = entry_data_len(fh_n, info, hl)
        if info.header_offset > pos:
            emit_gap(segs, fh_n, pos, info.header_offset - pos)
        old = old_by_name.get(info.filename)
        copied = False
        if old is not None:
            ohl = local_header_len(fh_o, old.header_offset)
            odl = entry_data_len(fh_o, old, ohl)
            if odl == dl and sha_region(fh_o, old.header_offset + ohl, odl) == sha_region(fh_n, info.header_offset + hl, dl):
                if ohl == hl and same_region(fh_o, old.header_offset, fh_n, info.header_offset, hl):
                    segs.append(('C', old.header_offset, ohl + odl))
                else:
                    segs.append(('L', info.header_offset, hl))
                    segs.append(('C', old.header_offset + ohl, odl))
                copied = True
        if not copied:
            segs.append(('L', info.header_offset, hl + dl))
        pos = info.header_offset + hl + dl
    old_end = 0
    for i in zo.infolist():
        ohl = local_header_len(fh_o, i.header_offset)
        odl = entry_data_len(fh_o, i, ohl)
        end = i.header_offset + ohl + odl
        if end > old_end:
            old_end = end
    old_tail = old_size - old_end
    new_tail = new_size - pos
    limit = min(old_tail, new_tail)
    pre = 0
    while pre < limit and read_at(fh_o, old_end + pre, 1) == read_at(fh_n, pos + pre, 1):
        pre += 1
    suf = 0
    while suf < limit - pre and read_at(fh_o, old_size - 1 - suf, 1) == read_at(fh_n, new_size - 1 - suf, 1):
        suf += 1
    if pre > 0:
        segs.append(('C', old_end, pre))
    mid = new_tail - pre - suf
    if mid > 0:
        segs.append(('L', pos + pre, mid))
    if suf > 0:
        segs.append(('C', old_size - suf, suf))
    write_patch(patch_path, segs, fh_n)
    fh_o.close()
    fh_n.close()
    return segs


def write_patch(path, segs, fh_n):
    import hashlib
    with open(path, 'wb') as pf:
        pf.write(MAGIC)
        pf.write(struct.pack('<I', len(segs)))
        for seg in segs:
            kind = seg[0]
            if kind == 'C':
                pf.write(b'\x00' + struct.pack('<QQ', seg[1], seg[2]))
            elif kind == 'R':
                block = seg[1]
                pf.write(b'\x03' + struct.pack('<QQ', len(block), seg[2]) + block)
            else:
                off, length = seg[1], seg[2]
                raw = read_at(fh_n, off, length)
                comp = zlib.compress(raw, 6)
                if len(comp) < len(raw):
                    pf.write(b'\x02' + struct.pack('<QQ', length, len(comp)) + comp)
                else:
                    pf.write(b'\x01' + struct.pack('<Q', length) + raw)


def main():
    if len(sys.argv) != 4:
        raise SystemExit('用法: mkpatch.py <旧包> <新包> <补丁>')
    build(sys.argv[1], sys.argv[2], sys.argv[3])
    print('补丁已生成:', sys.argv[3])


if __name__ == '__main__':
    main()
