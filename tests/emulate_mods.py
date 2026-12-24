#!/usr/bin/env python3
"""Run the built libfflmod.so inside the real game library on an ARM64 emulator and check the mod packs.

Usage: python3 tests/emulate_mods.py libfflmod.so libjniproxy.so main.obb [merged.pak]
merged.pak: one written by the manager's PakBuilder (tests/run.sh leaves out/tests/packs/merged.pak)
Needs: pip install unicorn. libjniproxy.so and main.obb come from your own copy of the game (1.2.0).

The game library runs unmodified: its own file table, LoadFile, OpenFileForResource, MtxFileReader and texture
loader. Only the operating system, the Java side (loadAsset, loadTexture) and OpenGL are played by this script.
"""
import mmap
import os
import struct
import sys
import zlib

try:
    from unicorn import Uc, UcError, UC_ARCH_ARM64, UC_MODE_ARM, UC_HOOK_CODE
    from unicorn.arm64_const import *
except ImportError:                 # tools/make_file_table.py only uses Obb
    UC_ARM64_REG_X0 = 0

PAGE = 0x1000
GAME, MOD, STUB, HEAP, STACK, TLS = 0x10000000, 0x20000000, 0x30000000, 0x40000000, 0x70000000, 0x7f000000
X = [UC_ARM64_REG_X0 + i for i in range(29)]
FILES = '/storage/emulated/0/Android/data/com.square_enix.android_googleplay.ffl_gp/files/'


def elf(data):
    shoff, = struct.unpack_from('<Q', data, 40)
    phoff, = struct.unpack_from('<Q', data, 32)
    phn, = struct.unpack_from('<H', data, 56)
    shn, = struct.unpack_from('<H', data, 60)
    seg = [struct.unpack_from('<IIQQQQQQ', data, phoff + 56 * i) for i in range(phn)]
    sec = [struct.unpack_from('<IIQQQQIIQQ', data, shoff + 64 * i) for i in range(shn)]
    syms = []
    for s in sec:
        if s[1] == 11:
            st = sec[s[6]][4]
            for o in range(s[4], s[4] + s[5], 24):
                n, info, _, shx, val, size = struct.unpack_from('<IBBHQQ', data, o)
                syms.append((data[st + n:data.index(b'\0', st + n)].decode(), shx, val))
    rel = [struct.unpack_from('<QQq', data, o) for s in sec if s[1] == 4 for o in range(s[4], s[4] + s[5], 24)]
    return seg, syms, rel


class Machine:
    def __init__(self, mod, game, obb, files):
        self.uc = Uc(UC_ARCH_ARM64, UC_MODE_ARM)
        self.obb, self.files, self.fds, self.log = obb, files, {}, []
        self.stubs, self.heap, self.objs, self.gl = {}, HEAP, {}, []
        uc = self.uc
        uc.mem_map(STUB, 0x100000); uc.mem_map(HEAP, 0x20000000); uc.mem_map(STACK, 0x200000); uc.mem_map(TLS, PAGE)
        uc.reg_write(UC_ARM64_REG_TPIDR_EL0, TLS)
        uc.reg_write(UC_ARM64_REG_CPACR_EL1, 3 << 20)
        self.nstub = 0
        self.sym = {}
        self.game = self.load(game, GAME, True)
        self.mod = self.load(mod, MOD, False)
        uc.hook_add(UC_HOOK_CODE, self.on_stub, begin=STUB, end=STUB + 0x100000)
        self.jni()

    def stub(self, name):
        if name not in self.stubs:
            a = STUB + 16 * self.nstub
            self.nstub += 1
            self.stubs[name] = a
            self.stubs[a] = name
            self.uc.mem_write(a, struct.pack('<I', 0xd65f03c0))        # ret
        return self.stubs[name]

    def load(self, data, base, is_game):
        seg, syms, rel = elf(data)
        top = max(s[3] + s[6] for s in seg if s[0] == 1)
        self.uc.mem_map(base, (top + PAGE - 1) & ~(PAGE - 1))
        for t, _, off, va, _, fs, ms, _ in seg:
            if t == 1:
                self.uc.mem_write(base + va, bytes(data[off:off + fs]))
        own = {n: base + v for n, sh, v in syms if sh}
        if is_game:
            self.sym = own
        for off, info, add in rel:
            typ, name = info & 0xffffffff, syms[info >> 32][0]
            if typ == 1027:
                v = base + add
            else:
                v = own.get(name) or self.stub(name)
                v += add if typ == 257 else 0
            self.uc.mem_write(base + off, struct.pack('<Q', v))
        return own

    # memory helpers
    def rd(self, a, n): return bytes(self.uc.mem_read(a, n))
    def wr(self, a, b): self.uc.mem_write(a, b)
    def u32(self, a): return struct.unpack('<i', self.rd(a, 4))[0]
    def u64(self, a): return struct.unpack('<Q', self.rd(a, 8))[0]
    def cstr(self, a):
        out = b''
        while True:
            c = self.rd(a, 64)
            if b'\0' in c:
                return out + c[:c.index(b'\0')]
            out += c; a += 64

    def alloc(self, n):
        a = self.heap
        self.heap += (n + 31) & ~15
        self.wr(a, b'\0' * n) if n < 1 << 16 else None
        return a

    def put(self, b):
        a = self.alloc(len(b) + 1)
        self.wr(a, b + b'\0')
        return a

    def call(self, addr, *args, limit=60_000_000_000):
        uc = self.uc
        for i, v in enumerate(args):
            uc.reg_write(X[i], v & (1 << 64) - 1)
        uc.reg_write(UC_ARM64_REG_SP, STACK + 0x1f0000)
        end = self.stub('__end')
        uc.reg_write(UC_ARM64_REG_LR, end)
        try:
            uc.emu_start(addr, end, timeout=limit // 1000)
        except UcError as e:
            pc = uc.reg_read(UC_ARM64_REG_PC)
            raise SystemExit('%s at %#x (lr %#x)' % (e, pc, uc.reg_read(UC_ARM64_REG_LR)))
        assert uc.reg_read(UC_ARM64_REG_PC) == end, 'did not return'
        return uc.reg_read(X[0]), uc.reg_read(X[1])

    # the operating system, Java and OpenGL
    def fmt(self, f, ap):
        """printf with the arguments of an AArch64 va_list."""
        stack, gr, _, off = struct.unpack('<QQQi', self.rd(ap, 28))
        vals = []
        for i in range(24):
            if off < 0:
                vals.append(self.u64(gr + off)); off += 8
            else:
                vals.append(self.u64(stack)); stack += 8
        import re
        it = iter(vals)

        def one(m):
            c = m.group(3)
            if c == '%': return '%'
            v = next(it)
            if c == 's': return self.cstr(v).decode('utf-8', 'replace')
            if c in 'di':
                b = 64 if m.group(2) else 32
                v &= (1 << b) - 1
                return str(v - (1 << b) if v >> (b - 1) else v)
            if c == 'u': return str(v if m.group(2) else v & 0xffffffff)
            return '%x' % (v if m.group(2) or c == 'p' else v & 0xffffffff)
        return re.sub(r'%([-0-9.]*)(l*)([a-zA-Z%])', one, f.decode('utf-8', 'replace'))

    def jni(self):
        table = self.alloc(0x800)
        for i in range(0, 0x740, 8):
            self.wr(table + i, struct.pack('<Q', self.stub('jni_%x' % i)))
        env = self.alloc(8)
        self.wr(env, struct.pack('<Q', table))
        self.wr(self.sym['g_JNIEnv'], struct.pack('<Q', env))

    def obj(self, b):
        h = 0x5000 + len(self.objs)
        self.objs[h] = b
        return h

    def on_stub(self, uc, addr, size, _):
        name = self.stubs.get(addr)
        if name is None or name == '__end':
            return
        a = [uc.reg_read(X[i]) for i in range(8)]
        r = self.os(name, a)
        uc.reg_write(X[0], (r or 0) & (1 << 64) - 1)

    def os(self, name, a):
        rd, wr = self.rd, self.wr
        s32 = lambda v: v - (1 << 32) if v >> 31 & 1 else v
        if name == 'dlopen': return 1
        if name == 'dlsym':
            n = self.cstr(a[1]).decode()
            return self.sym.get(n, 0)
        if name == '__android_log_print': return 0
        if name == 'vsnprintf':
            t = self.fmt(self.cstr(a[2]), a[3]).encode()
            wr(a[0], t[:a[1] - 1] + b'\0')
            self.log.append(t.decode('utf-8', 'replace'))
            return len(t)
        if name == 'open':
            p, fl = self.cstr(a[0]).decode(), a[1] & 0xffffffff
            if fl & 0x40: self.files[p] = b''
            if p not in self.files: return -1
            fd = 10 + len(self.fds)
            self.fds[fd] = [p, 0]
            return fd
        if name == 'read':
            f = self.fds[a[0]]
            b = self.files[f[0]][f[1]:f[1] + a[2]]
            if b: wr(a[1], bytes(b))
            f[1] += len(b)
            return len(b)
        if name == 'write':
            f = self.fds[a[0]]
            self.files[f[0]] = self.files[f[0]][:f[1]] + rd(a[1], a[2]); f[1] += a[2]
            return a[2]
        if name == 'lseek':
            f = self.fds[a[0]]
            f[1] = {0: 0, 1: f[1], 2: len(self.files[f[0]])}[a[2]] + s32(a[1] & 0xffffffff)
            return f[1]
        if name in ('close', 'mkdir', 'mprotect'): return 0
        if name == 'rename':
            x, y = self.cstr(a[0]).decode(), self.cstr(a[1]).decode()
            if x not in self.files: return -1
            self.files[y] = self.files.pop(x)
            return 0
        if name == 'malloc': return self.alloc(a[0])
        if name == 'calloc': return self.alloc(a[0] * a[1])
        if name == 'free': return 0
        if name in ('memcpy', 'memmove', '__memcpy_chk', '__memmove_chk'):
            if a[2]: wr(a[0], rd(a[1], a[2]))
            return a[0]
        if name == 'memset':
            if a[2]: wr(a[0], bytes([a[1] & 255]) * a[2])
            return a[0]
        if name in ('strlen', '__strlen_chk'): return len(self.cstr(a[0]))
        if name in ('strcpy', '__strcpy_chk'): wr(a[0], self.cstr(a[1]) + b'\0'); return a[0]
        if name in ('strcat', '__strcat_chk'): wr(a[0], self.cstr(a[0]) + self.cstr(a[1]) + b'\0'); return a[0]
        if name == 'strcmp':
            x, y = self.cstr(a[0]), self.cstr(a[1])
            return (x > y) - (x < y)
        if name in ('__vsprintf_chk', '__vsnprintf_chk'):
            f, ap = (a[3], a[4]) if name == '__vsprintf_chk' else (a[4], a[5])
            t = self.fmt(self.cstr(f), ap).encode()
            wr(a[0], t + b'\0')
            return len(t)
        if name == 'glGenTextures': wr(a[1], struct.pack('<I', 7)); return 0
        if name.startswith('gl'):
            if 'TexImage2D' in name: self.gl.append((name, [s32(v & 0xffffffff) for v in a]))
            return 0
        if name.startswith('jni_'): return self.java(int(name[4:], 16), a)
        if name.startswith('__cxa') or name.startswith('pthread'): return 0
        raise SystemExit('not provided: ' + name)

    def java(self, slot, a):
        if slot == 0x388: return self.obj(self.cstr(a[2]))                          # GetStaticMethodID
        if slot in (0x390, 0x398):                                                  # CallStaticObjectMethod(V)
            what = self.objs[a[2]]
            stack, gr, _, off = struct.unpack('<QQQi', self.rd(a[3], 28))
            v = [self.u64(gr + off + 8 * i) for i in range(2)]
            if what == b'loadAsset':
                o, n = v[0] & 0xffffffff, v[1] & 0xffffffff
                return self.obj(bytes(self.obb[o:o + n]))
            if what == b'loadTexture':
                w, h, px = decode_png(bytes(self.objs[v[0]]))
                return self.obj(struct.pack('<II', w, h) + px)
            raise SystemExit('Java method %r' % what)
        if slot == 0x558: return len(self.objs[a[1]])                               # GetArrayLength
        if slot in (0x5c0, 0x5d8): return self.put(bytes(self.objs[a[1]]))          # Get<Type>ArrayElements
        if slot in (0x600, 0x618): return 0                                         # Release...
        if slot == 0x580: return self.obj(bytearray(a[1] & 0xffffffff))             # NewByteArray
        if slot == 0x680:                                                           # SetByteArrayRegion
            self.objs[a[1]][a[2]:a[2] + a[3]] = self.rd(a[4], a[3])
            return 0
        raise SystemExit('JNI slot %#x' % slot)


def decode_png(b):
    """8-bit RGB / RGBA PNG to ARGB words, like Bitmap.getPixels. Ignores what follows IEND, as Android does."""
    assert b[:8] == b'\x89PNG\r\n\x1a\n'
    o, idat = 8, b''
    while True:
        n, t = struct.unpack_from('>I4s', b, o)
        c = b[o + 8:o + 8 + n]
        if t == b'IHDR': w, h, bd, ct = struct.unpack_from('>IIBB', c)
        if t == b'IDAT': idat += c
        if t == b'IEND': break
        o += 12 + n
    assert bd == 8 and ct in (2, 6), (bd, ct)
    bpp = 3 if ct == 2 else 4
    raw, prev, out = zlib.decompress(idat), bytearray(w * bpp), bytearray()
    for y in range(h):
        f, line = raw[y * (w * bpp + 1)], bytearray(raw[y * (w * bpp + 1) + 1:(y + 1) * (w * bpp + 1)])
        for i in range(w * bpp):
            l, u, ul = (line[i - bpp] if i >= bpp else 0), prev[i], (prev[i - bpp] if i >= bpp else 0)
            if f == 1: line[i] = line[i] + l & 255
            elif f == 2: line[i] = line[i] + u & 255
            elif f == 3: line[i] = line[i] + (l + u) // 2 & 255
            elif f == 4:
                p = l + u - ul; pa, pb, pc = abs(p - l), abs(p - u), abs(p - ul)
                line[i] = line[i] + (l if pa <= pb and pa <= pc else u if pb <= pc else ul) & 255
        for x in range(w):
            q = line[x * bpp:(x + 1) * bpp]
            out += bytes((q[2], q[1], q[0], q[3] if bpp == 4 else 255))
        prev = line
    return w, h, bytes(out)


def encode_png(w, h, rgba):
    def chunk(t, c): return struct.pack('>I', len(c)) + t + c + struct.pack('>I', zlib.crc32(t + c))
    raw = b''.join(b'\0' + rgba[y * w * 4:(y + 1) * w * 4] for y in range(h))
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(raw)) + chunk(b'IEND', b'')


def fnv(b, h=0x811c9dc5):
    for x in b: h = (h ^ x) * 0x01000193 & 0xffffffff
    return h


def make_pak(entries, off=0):
    entries = sorted(entries.items())
    names, idx, data = b'', b'', b''
    base = 28 + 12 * len(entries) + sum(len(n) + 1 for n, _ in entries)
    for n, d in entries:
        idx += struct.pack('<III', len(names), base + len(data), len(d))
        names += n.encode() + b'\0'; data += d
    mid = struct.pack('<IIII', off, len(entries), len(names), base + len(data))
    return b'FFLP' + struct.pack('<I', 1) + mid + struct.pack('<I', fnv(mid + idx + names)) + idx + names + data


class Obb:
    """main.obb read on demand; records() lists its files."""
    def __init__(self, path):
        self.f = open(path, 'rb')
        self.m = mmap.mmap(self.f.fileno(), 0, access=mmap.ACCESS_READ)
    def __getitem__(self, s): return self.m[s]
    def plain(self, o, n):
        b = self.m[o:o + n]
        return bytes(c if o + i < 4 else c ^ 0x14 for i, c in enumerate(b)) if n < 4096 else b.translate(bytes(i ^ 0x14 for i in range(256)))
    def records(self):
        nc, = struct.unpack('<I', self.plain(8, 4))
        ch = struct.unpack('<%dI' % (nc + 1), self.plain(12, 4 * nc + 4))
        fat = self.plain(ch[0], ch[1] - ch[0])
        isz, n = struct.unpack_from('<I', fat, 8)[0], struct.unpack_from('<I', fat, 16)[0]
        out = {}
        for i in range(n):
            no, size, _, c, o, _ = struct.unpack_from('<6I', fat, 20 + 24 * i)
            s = isz + no + 1
            out[fat[s:fat.index(b'\0', s)].decode()] = (ch[c] + o, size)
        return out
    def file(self, rec): return self.plain(rec[0], rec[1])


def main():
    if len(sys.argv) not in (4, 5):
        raise SystemExit(__doc__)
    mod, game = open(sys.argv[1], 'rb').read(), open(sys.argv[2], 'rb').read()
    obb = Obb(sys.argv[3])
    recs = obb.records()
    INSTALL = 'Java_com_square_1enix_android_1googleplay_ffl_1gp_FFLMod_install'
    LOAD, OPEN = '_ZN14MtxFileManager8LoadFileEPKc', '_ZN14MtxFileManager19OpenFileForResourceEPKcbi'
    EXIST, TEX = '_ZN14MtxFileManager11IsFileExistEPKc', '_ZN10MtxTexture22LoadTextureFromICPFileEPKcP14MtxFileManager'

    def boot(files):
        m = Machine(mod, game, obb, files)
        m.call(m.mod[INSTALL], 0, 0)
        assert any('installed v' in t for t in m.log), '\n'.join(m.log[-20:])
        m.fm = m.alloc(0x60)
        path = m.put(b'main.obb')
        ok, _ = m.call(m.sym['_ZN14MtxFileManager23SetFileInfo_ModeOnePackEPKcbc'], m.fm, path, 1, 0x14)
        assert ok & 1, 'the game could not read its file table'
        return m

    def slot(m, name):
        """What the game calls when it calls this function: follow the import slot."""
        seg, syms, rel = m.elf
        off = next(o for o, info, _ in rel if (info & 0xffffffff) == 1026 and syms[info >> 32][0] == name)
        return m.u64(GAME + off)
    Machine.elf = elf(game)

    def load(m, name):
        p, n = m.call(slot(m, LOAD), m.fm, m.put(name.encode()))
        return m.rd(p, n & 0xffffffff) if p else None

    def sound(m, name, n=64):
        r, _ = m.call(slot(m, OPEN), m.fm, m.put(name.encode()), 1, 0x300000)
        size, vt, buf = m.u32(r + 0x10), m.u64(r), m.alloc(n)
        got, _ = m.call(m.u64(vt), r, buf, n)                                       # MtxFileReader::Read
        return size, m.rd(buf, got & 0xffffffff)

    def texture(m, name):
        t = m.alloc(0x100)
        ok, _ = m.call(m.sym[TEX], t, m.put(name.encode()), m.fm)
        return ok & 1, [m.u32(t + o) for o in (0x38, 0x3c, 0x40, 0x44)], m.rd(t + 100, 1)[0]

    def errors(m): return [t for t in m.log if t.startswith('mods:') and 'hooks' not in t and 'file(s)' not in t and 'bytes)' not in t]

    def new_maps(m, stems):
        """The game's own routines read the maps and dialogue that the manager made (docs/NEW_MAPS.md)."""
        app, cell, game = m.alloc(0x1000), m.alloc(8), m.alloc(0x90000)
        m.wr(app, struct.pack('<Q', game))
        m.wr(m.sym['g_myApplet'], struct.pack('<Q', app))
        ok, _ = m.call(m.sym['_ZN14MtxFileManager23SetFileInfo_ModeOnePackEPKcbc'], game + 0x173a8, m.put(b'main.obb'), 1, 0x14)
        assert ok & 1
        found = []
        for stem in stems:
            if not stem.startswith('mpkh'):
                continue
            chapter, d, pos = int(stem[4:]), stems[stem], 8
            m.wr(game + 0x19fe0, struct.pack('<i', chapter))
            m.call(m.sym['_ZN9GameClass13LoadMapHeaderEv'], game)
            for k in range(d[7]):                                                       # u16 count, then {u16 map, u32 size}
                cnt, = struct.unpack_from('>H', d, pos); pos += 2
                off = 0
                for _ in range(cnt):
                    mid, size = struct.unpack_from('>HI', d, pos); pos += 6
                    if k == d[7] - 1:
                        r, _ = m.call(m.sym['_ZN9GameClass24ReadBuffPackAndHeaderMapEi'], game, mid)
                        assert r and m.rd(r, size) == stems['mpk%d_%d' % (chapter, k)][off:off + size], (chapter, mid)
                        found.append((chapter, mid))
                    off += size
            r, _ = m.call(m.sym['_ZN9GameClass24ReadBuffPackAndHeaderMapEi'], game, 10000)   # a map of the game that nobody touched
            assert r, chapter
            if 'msg%d' % chapter in stems:
                assert m.call(m.sym['_ZN9GameClass20ReadStoryMessageDataEv'], game)[0] & 1, 'dialogue of chapter %d' % chapter
                b, q, texts = stems['msg%d' % chapter], 2, []
                for _ in range(struct.unpack_from('>H', b)[0] * 12):
                    ln, = struct.unpack_from('>H', b, q); texts.append(b[q + 2:q + 3 + ln]); q += 3 + ln
                last = len(texts) // 12 - 1                                             # slot 0 is the first language
                shown = m.rd(m.u64(m.u64(game + 0x25370) + 8 * last), len(texts[12 * last]))
                assert shown == texts[12 * last] and len(shown) > 1, (chapter, shown)
        for stem in stems:
            if stem.startswith('fldchr') and stem + '.dat' not in recs:
                assert m.call(slot(m, EXIST), m.fm, m.put(stem.encode() + b'.dat'))[0] & 1, stem
                ok, dims, _ = texture(m, stem + '.dat')
                assert ok and dims == [250, 300, 256, 512], (stem, dims)
        names, k = stems['fflmod_names'], 0
        while k < len(names):
            nid, = struct.unpack_from('>H', names, k)
            e = names.index(b'\0', k + 2)
            r, _ = m.call(slot(m, '_ZN9GameClass10GetMapNameEi'), game, nid)
            assert r and m.rd(r, e - k - 1) == names[k + 2:e + 1], nid
            k = e + 1
        r, _ = m.call(slot(m, '_ZN9GameClass10GetMapNameEi'), game, 29999)
        assert m.rd(r, 1) == b'\0', 'a name that is not there'
        # LoadMap itself is replaced: it says no to every new map, as if the pack were gone.
        asked = []
        real = m.sym['_ZN10FieldClass7LoadMapEiiiiib']
        m.wr(real, struct.pack('<3I', 0x7132003f, 0x1a9fa7e0, 0xd65f03c0))                  # cmp w1, #3200; cset w0, lt; ret
        m.uc.hook_add(UC_HOOK_CODE, lambda uc, at, size, u: asked.append([uc.reg_read(X[i]) & 0xffffffff for i in (1, 2)]) if at == real else None, begin=real, end=real)
        go = slot(m, '_ZN10FieldClass7LoadMapEiiiiib')
        r, _ = m.call(go, game + 0x350d0, 9000, 0, 5, 5, 1, 0)
        assert r & 1 and asked == [[9000, 0], [1, 0xffffffff]], asked
        asked.clear()
        assert m.call(go, game + 0x350d0, 1, 0, 5, 5, 1, 0)[0] & 1 and asked == [[1, 0]], asked
        assert not errors(m) or all('is gone' in t for t in errors(m)), errors(m)
        print('7. maps: the game finds %s, reads the dialogue and shows the names; a map that is gone leads to the world map' % found)

    # 1. no packs
    m = boot({})
    plain = {n: load(m, n) for n in ('mc0_0.dat', 'msg1.dat', 'mon0_0.dat')}
    for n, b in plain.items():
        assert b == obb.file(recs[n]), n
    failed = [t for t in m.log if 'GOT holds' in t or 'patch ' in t or 'missing' in t]
    assert not failed, failed
    stock_mon = texture(m, 'mon0_0.dat')
    icp = plain['mon0_0.dat']
    lw, lh, pw, ph = struct.unpack_from('<4H', icp, 4)
    assert stock_mon == (1, [lw, lh, pw, ph], icp[3] & 1), stock_mon
    print('1. no packs: every hook installs, files are the game\'s own; mon0_0 is %dx%d in %dx%d' % (lw, lh, pw, ph))

    # 2. packs
    png = encode_png(pw, ph, bytes((x * 3 & 255, y * 5 & 255, 9, 255)[i] for y in range(ph) for x in range(pw) for i in range(4)))
    inm = b'INM' + icp[3:4] + png + b'FLGS' + struct.pack('<HH', lw, lh)
    song = b'OggS' + bytes(range(200)) * 5
    pak = make_pak({'mon0_0': inm, 'msg1': b'replaced text table', 'snd0_1': song, 'brand_new': b'x' * 10})
    m = boot({FILES + 'fflmod_mods.pak': pak})
    assert load(m, 'msg1.dat') == b'replaced text table' and load(m, 'mc0_0.dat') == plain['mc0_0.dat']
    assert load(m, 'brand_new.dat') == b'x' * 10
    assert sound(m, 'snd0_1.dat') == (len(song), song[:64])
    n2 = obb.file(recs['snd0_39.dat'])
    assert sound(m, 'snd0_39.dat') == (len(n2), n2[:64])
    ex = [m.call(slot(m, EXIST), m.fm, m.put(n))[0] & 1 for n in (b'mc0_0.dat', b'brand_new.dat', b'nothing.dat')]
    assert ex == [1, 1, 0], ex
    ok, dims, flag = texture(m, 'mon0_0.dat')
    assert (ok, dims, flag) == stock_mon, (ok, dims, flag)
    up = [g for g in m.gl if 'glTexImage2D' in g[0]][-1]
    assert up[1][3:5] == [pw, ph], up
    assert not errors(m), errors(m)
    print('2. packs: data, text, sound and textures are replaced, the rest is untouched, drawn size kept')

    # 3. bad paks leave the game alone
    bad = {'cut': pak[:-5], 'index': pak[:40] + b'\xff' + pak[41:], 'magic': b'PK' + pak[2:], 'empty': b'', 'version': pak[:4] + b'\x02' + pak[5:],
           'switches': pak[:8] + b'\x01' + pak[9:]}
    for why, b in bad.items():
        m = boot({FILES + 'fflmod_mods.pak': b})
        assert load(m, 'msg1.dat') == plain['msg1.dat'] and errors(m), why
    print('3. damaged paks are ignored (%s)' % ', '.join(bad))

    # 4. three starts that die early leave the packs out
    files = {FILES + 'fflmod_mods.pak': pak}
    seen = []
    for _ in range(5):
        m = boot(files); m.files = files = m.files
        seen.append(load(m, 'msg1.dat') == b'replaced text table')
    assert seen == [True, True, True, False, False], seen
    files.pop(FILES + 'fflmod_boot.txt')
    assert load(boot(files), 'msg1.dat') == b'replaced text table'
    print('4. packs are left out after three failed starts, and come back when settings are applied again')

    # 5. switches
    m = boot({FILES + 'fflmod_mods.pak': make_pak({}, 0xfff)})
    assert any('features off fff' in t for t in m.log) and any(t.startswith('wide: hooks missing') for t in m.log)
    assert load(m, 'msg1.dat') == plain['msg1.dat']
    print('5. switches are read, also without any pack')

    # 6. a pak from the manager
    if len(sys.argv) == 5:
        b = open(sys.argv[4], 'rb').read()
        n, = struct.unpack_from('<I', b, 12)
        m = boot({FILES + 'fflmod_mods.pak': b})
        assert not errors(m), errors(m)
        for i in range(n):
            no, o, size = struct.unpack_from('<III', b, 28 + 12 * i)
            stem = b[28 + 12 * n + no:].split(b'\0', 1)[0].decode()
            assert load(m, stem + '.dat') == b[o:o + size], stem
            if b[o:o + 2] == b'IN' and stem + '.dat' in recs:
                old = texture(boot({}), stem + '.dat')
                assert texture(m, stem + '.dat') == old, (stem, old)
        print('6. the manager\'s pak: %d files served, textures keep their size and edges' % n)
        stems = {b[28 + 12 * n + no:].split(b'\0', 1)[0].decode(): b[o:o + size]
                 for no, o, size in (struct.unpack_from('<III', b, 28 + 12 * i) for i in range(n))}
        if 'fflmod_names' in stems:
            new_maps(m, stems)
    print('PASS')


if __name__ == '__main__':
    main()
