#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
红果 / 番茄 逆向助手：从 APK 里直接扫出 hook 目标，不用装 jadx 也能干活。

用法:
    python3 scan_targets.py <base.apk> --class com.dragon.read.component.biz.impl.privilege.PrivilegeManager
    python3 scan_targets.py <base.apk> --grep privilege
    python3 scan_targets.py <base.apk> --ad            # 扫描广告相关类
    python3 scan_targets.py <base.apk> --vip           # 扫描会员相关类

原理: 直接解析 dex 的 string_ids / type_ids / proto_ids / method_ids / class_defs，
      不走 baksmali，秒级出结果。26 个 dex、250MB 也就十几秒。
"""
import argparse
import glob
import os
import re
import struct
import sys
import tempfile
import zipfile


def uleb(b, o):
    r = 0
    s = 0
    while True:
        x = b[o]
        o += 1
        r |= (x & 0x7F) << s
        if not (x & 0x80):
            return r, o
        s += 7


class Dex:
    def __init__(self, path):
        self.b = open(path, 'rb').read()
        b = self.b
        (self.n_str, self.off_str) = struct.unpack_from('<II', b, 0x38)
        (self.n_type, self.off_type) = struct.unpack_from('<II', b, 0x40)
        (self.n_proto, self.off_proto) = struct.unpack_from('<II', b, 0x48)
        (self.n_field, self.off_field) = struct.unpack_from('<II', b, 0x50)
        (self.n_meth, self.off_meth) = struct.unpack_from('<II', b, 0x58)
        (self.n_cls, self.off_cls) = struct.unpack_from('<II', b, 0x60)
        self._s = {}

    def string(self, i):
        if i in self._s:
            return self._s[i]
        o = struct.unpack_from('<I', self.b, self.off_str + 4 * i)[0]
        _, o = uleb(self.b, o)
        end = self.b.index(b'\x00', o)
        s = self.b[o:end].decode('utf-8', 'replace')
        self._s[i] = s
        return s

    def type(self, i):
        idx = struct.unpack_from('<I', self.b, self.off_type + 4 * i)[0]
        return self.string(idx)

    def proto(self, i):
        o = self.off_proto + 12 * i
        _shorty, ret, params_off = struct.unpack_from('<III', self.b, o)
        params = []
        if params_off:
            n = struct.unpack_from('<I', self.b, params_off)[0]
            for k in range(n):
                params.append(self.type(struct.unpack_from('<H', self.b, params_off + 4 + 2 * k)[0]))
        return self.type(ret), params

    def method(self, i):
        o = self.off_meth + 8 * i
        _cls, proto, name = struct.unpack_from('<HHI', self.b, o)
        return self.string(name), self.proto(proto)

    def classes(self):
        for i in range(self.n_cls):
            o = self.off_cls + 32 * i
            cls_idx = struct.unpack_from('<I', self.b, o)[0]
            cdata = struct.unpack_from('<I', self.b, o + 24)[0]
            yield self.type(cls_idx), cdata

    def methods_of(self, cdata):
        out = []
        if not cdata:
            return out
        o = cdata
        sf, o = uleb(self.b, o)
        inf, o = uleb(self.b, o)
        dm, o = uleb(self.b, o)
        vm, o = uleb(self.b, o)
        for _ in range(sf + inf):
            _, o = uleb(self.b, o)
            _, o = uleb(self.b, o)
        for count in (dm, vm):
            idx = 0
            for _ in range(count):
                diff, o = uleb(self.b, o)
                _, o = uleb(self.b, o)
                _, o = uleb(self.b, o)
                idx += diff
                out.append(idx)
        return out


def short(t):
    """Lcom/foo/Bar; → Bar, [I → int[], Z → boolean"""
    prim = {'Z': 'boolean', 'B': 'byte', 'S': 'short', 'C': 'char',
            'I': 'int', 'J': 'long', 'F': 'float', 'D': 'double', 'V': 'void'}
    if t in prim:
        return prim[t]
    if t.startswith('['):
        return short(t[1:]) + '[]'
    if t.startswith('L') and t.endswith(';'):
        return t[1:-1].rsplit('/', 1)[-1]
    return t


KEYWORDS = {
    'vip': ('vip', 'privilege', 'member', 'pay', 'lock', 'unlock'),
    'ad': ('ad.', '/ad/', 'Ad', 'ads', 'banner', 'splash', 'openingscreen', 'reward', 'insert'),
}


def load_dex(apk):
    tmp = tempfile.mkdtemp(prefix='hgdex_')
    z = zipfile.ZipFile(apk)
    names = [n for n in z.namelist() if re.fullmatch(r'classes\d*\.dex', n)]
    for n in names:
        z.extract(n, tmp)
    print(f'[*] {apk}: 解出 {len(names)} 个 dex → {tmp}')
    return sorted(glob.glob(os.path.join(tmp, '*.dex')), key=lambda p: os.path.getsize(p))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('apk')
    ap.add_argument('--class', dest='cls', default=None, help='精确类名（点分）')
    ap.add_argument('--grep', default=None, help='类名包含该子串')
    ap.add_argument('--vip', action='store_true')
    ap.add_argument('--ad', action='store_true')
    ap.add_argument('--limit', type=int, default=40)
    a = ap.parse_args()

    dexes = load_dex(a.apk)
    want = a.cls.replace('.', '/') if a.cls else None
    hit = 0
    for path in dexes:
        d = Dex(path)
        for cls, cdata in d.classes():
            if want and cls.strip('L;') != want:
                continue
            if a.grep and a.grep not in cls:
                continue
            if a.vip or a.ad:
                low = cls.lower()
                words = KEYWORDS['vip'] if a.vip else KEYWORDS['ad']
                if not any(w.lower() in low for w in words):
                    continue
            ms = []
            for mi in d.methods_of(cdata):
                name, (ret, params) = d.method(mi)
                ms.append(f'    {short(ret)} {name}({", ".join(short(p) for p in params)})')
            print('==', cls.replace('/', '.'), f'[{os.path.basename(path)}]')
            for m in ms:
                print(m)
            hit += 1
            if hit >= a.limit:
                print(f'[*] 达到上限 {a.limit}，收工')
                return
    print(f'[*] 命中 {hit} 个类')


if __name__ == '__main__':
    main()
