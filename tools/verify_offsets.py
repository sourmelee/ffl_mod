#!/usr/bin/env python3
"""Check the mod's hook table against a libjniproxy.so you own (nothing is modified).

Usage: python3 -I tools/verify_offsets.py path/to/libjniproxy.so [src/fflmod.c]

For every hook in src/fflmod.c this confirms that
  * OFF_x_GOT is an import slot (R_AARCH64_GLOB_DAT / JUMP_SLOT) of the library,
  * the symbol bound to that slot is defined at OFF_x_FUNC,
  * no two hooks share a slot (the second one would silently fail to install),
and that every symbol the mod looks up with dlsym or english_import exists.
Standard library only. Exit status 1 when anything differs.
"""
import re
import struct
import sys


class Elf:
    def __init__(self, path):
        d = self.d = open(path, 'rb').read()
        if d[:6] != b'\x7fELF\x02\x01' or struct.unpack_from('<H', d, 18)[0] != 183:
            raise SystemExit('not an arm64 ELF: ' + path)
        shoff, = struct.unpack_from('<Q', d, 40)
        shentsize, shnum = struct.unpack_from('<HH', d, 58)
        self.sec = [struct.unpack_from('<IIQQQQIIQQ', d, shoff + i * shentsize) for i in range(shnum)]
        self.syms, self.rel = [], {}
        for s in self.sec:
            if s[1] == 11:                                  # SHT_DYNSYM
                st = self.sec[s[6]][4]
                for o in range(s[4], s[4] + s[5], 24):
                    name, info, other, shndx, value, size = struct.unpack_from('<IBBHQQ', d, o)
                    end = d.index(b'\0', st + name)
                    self.syms.append((d[st + name:end].decode(), shndx, value))
        for s in self.sec:
            if s[1] == 4:                                   # SHT_RELA
                for o in range(s[4], s[4] + s[5], 24):
                    off, info, add = struct.unpack_from('<QQq', d, o)
                    if info & 0xffffffff in (1025, 1026):   # GLOB_DAT, JUMP_SLOT
                        self.rel[off] = self.syms[info >> 32]
        self.defined = {n: v for n, sh, v in self.syms if sh}


def main():
    if len(sys.argv) < 2:
        raise SystemExit(__doc__)
    lib = Elf(sys.argv[1])
    src = sys.argv[2] if len(sys.argv) > 2 else 'src/fflmod.c'
    root = src.rsplit('/', 1)[0] if '/' in src else '.'
    text = open(src, encoding='utf-8').read()
    extra = ''.join(open(root + '/' + n, encoding='utf-8').read() for n in ('localization.h', 'display_runtime.h', 'mods.h'))
    val = {k: int(v, 16) for k, v in re.findall(r'^#define\s+(OFF_\w+)\s+(0x[0-9a-fA-F]+)UL', text + extra, re.M)}
    bad, slots, n = [], {}, 0
    for got, func, name in re.findall(r'\{ (OFF_\w+_GOT),\s*(OFF_\w+_FUNC),.*?"([^"]+)"', text):
        n += 1
        r = lib.rel.get(val[got])
        if r is None:
            bad.append('%s: %#x is not an import slot' % (name, val[got]))
        elif r[2] != val[func]:
            bad.append('%s: slot %#x is %s at %#x, expected %#x' % (name, val[got], r[0], r[2], val[func]))
        if val[got] in slots:
            bad.append('%s: shares its slot with %s' % (name, slots[val[got]]))
        slots[val[got]] = name
    names = set(re.findall(r'"(_Z\w+)"', text + extra))
    for s in sorted(names):
        if s not in lib.defined and not any(x[0] == s for x in lib.syms):
            bad.append('missing symbol ' + s)
    imports = {}
    for off, r in lib.rel.items():
        imports.setdefault(r[0], []).append(off)
    for s in re.findall(r'english_import\(handle, "(\w+)"', extra):
        for off in imports.get(s, []):
            if off in slots:
                print('note: %s is also in the hook table as %s' % (s, slots[off]))
        if s not in imports:
            bad.append('not imported: ' + s)
    print('%d hooks, %d symbols checked, %d problem(s)' % (n, len(names), len(bad)))
    for b in bad:
        print('  ' + b)
    return 1 if bad else 0


if __name__ == '__main__':
    sys.exit(main())
