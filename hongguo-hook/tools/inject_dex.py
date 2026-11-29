#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 classes.dex 塞进 aapt 打好的 APK，并按 Android 11+ 的要求做对齐：
   classes.dex / resources.arsc 一律 STORED（不压缩）且 4 字节对齐。
用法: inject_dex.py <in.apk> <classes.dex> <out.apk>
"""
import struct
import sys
import zipfile


def align_pad(offset, align):
    rem = offset % align
    return 0 if rem == 0 else align - rem


def main():
    src, dex, dst = sys.argv[1], sys.argv[2], sys.argv[3]
    zin = zipfile.ZipFile(src)
    entries = []
    for info in zin.infolist():
        if info.filename == 'classes.dex':
            continue
        entries.append((info.filename, zin.read(info.filename), info.compress_type))

    entries.append(('classes.dex', open(dex, 'rb').read(), zipfile.ZIP_STORED))

    # 不压缩清单：resources.arsc / *.dex / assets 里的小文件
    def want_stored(name):
        return name.endswith('.dex') or name.endswith('.arsc')

    with open(dst, 'wb') as f:
        central = []
        for name, data, _ctype in entries:
            stored = want_stored(name)
            align = 4096 if name.endswith('.arsc') else 4
            fname = name.encode('utf-8')

            # 本地文件头 30 字节 + 文件名 + extra(对齐填充)
            offset = f.tell()
            hdr_fixed = 30 + len(fname)
            pad = align_pad(offset + hdr_fixed, align)
            extra = b''
            if pad:
                # 用 0xFFFF 扩展字段承载填充
                if pad >= 4:
                    extra = struct.pack('<HH', 0xFFFF, pad - 4) + b'\x00' * (pad - 4)
                else:
                    extra = b'\x00' * pad
            ctype = zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED
            if ctype == zipfile.ZIP_DEFLATED:
                import zlib
                comp = zlib.compressobj(9, zlib.DEFLATED, -15)
                cdata = comp.compress(data) + comp.flush()
            else:
                cdata = data

            crc = zipfile.crc32(data) & 0xFFFFFFFF
            flags = 0x0800  # UTF-8 文件名

            f.write(struct.pack('<IHHHHHIIIHH',
                                0x04034b50, 20, flags, ctype, 0, 0,
                                crc, len(cdata), len(data), len(fname), len(extra)))
            f.write(fname)
            f.write(extra)
            f.write(cdata)

            central.append(struct.pack('<IHHHHHHIIIHHHHHII',
                                       0x02014b50, 20, 20, flags, ctype, 0, 0,
                                       crc, len(cdata), len(data),
                                       len(fname), len(extra), 0, 0, 0, 0,
                                       offset) + fname + extra)

        cd_start = f.tell()
        for c in central:
            f.write(c)
        cd_size = f.tell() - cd_start
        f.write(struct.pack('<IHHHHIIH', 0x06054b50, 0, 0,
                            len(central), len(central), cd_size, cd_start, 0))
    print(f'[+] 写好了 {dst} ({len(entries)} 个条目)')


if __name__ == '__main__':
    main()
