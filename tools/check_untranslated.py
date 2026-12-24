#!/usr/bin/env python3
"""Find Japanese text that has no English yet. Run after every upstream merge.

Scans the C and smali sources and the manager's Kotlin/Java for Japanese string literals (UTF-8 and Shift-JIS)
and lists those that are neither in translations/japanese_strings.csv, nor in translations/internal_references.csv,
nor in log output. Exit status 1 when something is missing. Standard library only.
"""
import csv
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
JA = re.compile('[\u3040-\u30ff\u3400-\u9fff\uff66-\uff9f]')
TOKEN = re.compile(r'/\*.*?\*/|//[^\n]*|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'', re.S)
ESC = {'n': 10, 'r': 13, 't': 9, '0': 0}


def cbytes(lit):
    out, i, s = bytearray(), 1, lit
    while i < len(s) - 1:
        if s[i] != '\\':
            out += s[i].encode(); i += 1; continue
        if s[i + 1] == 'x':
            m = re.match('[0-9a-fA-F]+', s[i + 2:]).group()
            out.append(int(m, 16) & 255); i += 2 + len(m)
        else:
            out.append(ESC.get(s[i + 1], ord(s[i + 1]) & 255)); i += 2
    return bytes(out)


def c_strings(text):
    prev, buf, pos = None, b'', 0
    toks = [m for m in TOKEN.finditer(text)]
    for m in toks:
        if m.group()[0] != '"':
            if m.group()[0] == "'":
                prev = None
            continue
        if prev is not None and not text[prev:m.start()].strip():
            buf += cbytes(m.group())
        else:
            if buf:
                yield pos, buf
            buf, pos = cbytes(m.group()), m.start()
        prev = m.end()
    if buf:
        yield pos, buf


def decode(b):
    for enc in ('utf-8', 'cp932'):
        try:
            return b.decode(enc)
        except UnicodeDecodeError:
            pass
    return ''


def main():
    known = set()
    for name in ('japanese_strings.csv', 'internal_references.csv'):
        with open(ROOT / 'translations' / name, encoding='utf-8-sig', newline='') as f:
            for r in csv.DictReader(f):
                known.add(r['japanese'])
                if name == 'japanese_strings.csv' and not r['english'].strip():
                    print('no English: ' + r['japanese']); return 1
    missing = []
    for p in sorted((ROOT / 'src').glob('*.[ch]')):
        if p.name == 'english_text.h':
            continue
        text = p.read_text(encoding='utf-8')
        for pos, b in c_strings(text):
            t = decode(b)
            if JA.search(t) and t not in known and not re.search(r'LOG[IE]\($', text[max(0, pos - 5):pos]):
                missing.append((p, text.count('\n', 0, pos) + 1, t))
    for p in sorted((ROOT / 'src/smali').glob('*.smali')):
        if p.name == 'FFLModText.smali':
            continue
        for n, line in enumerate(p.read_text(encoding='utf-8').split('\n'), 1):
            m = re.match(r'\s*const-string(?:/jumbo)? \w+, "(.*)"', line)
            if m and JA.search(m.group(1)) and m.group(1) not in known:
                missing.append((p, n, m.group(1)))
    for p in sorted((ROOT / 'manager/app/src/main/java').rglob('*.*')):
        text = p.read_text(encoding='utf-8')
        for m in TOKEN.finditer(text):
            if m.group()[0] == '"' and JA.search(m.group()) and m.group()[1:-1] not in known:
                missing.append((p, text.count('\n', 0, m.start()) + 1, m.group()[1:-1]))
    for p, n, t in missing:
        print('%s:%d: %s' % (p.relative_to(ROOT).as_posix(), n, t.replace('\n', '\\n')))
    print('%d untranslated string(s)' % len(missing))
    return 1 if missing else 0


if __name__ == '__main__':
    sys.exit(main())
