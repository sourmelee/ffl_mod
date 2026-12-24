#!/usr/bin/env python3
"""List the files of a main.obb for the manager (manager/app/src/main/assets/gamefiles.txt).

Usage: python3 tools/make_file_table.py main.obb > manager/app/src/main/assets/gamefiles.txt

One line per file, sorted: NAME KIND [numbers]. NAME has no extension. Only names, kinds and sizes; no game data.
  i FLAG DW DH W H   indexed texture (ICP): drawn size, stored size
  n FLAG W H         PNG texture behind a 4-byte header (INP)
  p W H              plain PNG
  m                  Ogg with a loop header (mtxs)
  o                  plain Ogg
  d                  other data
"""
import os
import struct
import sys

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'tests'))


def main():
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    from emulate_mods import Obb
    obb, out = Obb(sys.argv[1]), []
    for name, rec in obb.records().items():
        stem = name.rsplit('.', 1)[0]
        h = obb.plain(rec[0], min(rec[1], 64))
        if h[:3] == b'ICP':
            line = 'i %d %d %d %d %d' % ((h[3],) + struct.unpack_from('<4H', h, 4))
        elif h[:3] == b'INP':
            line = 'n %d %d %d' % ((h[3],) + struct.unpack_from('>II', h, 20))
        elif h[:4] == b'\x89PNG':
            line = 'p %d %d' % struct.unpack_from('>II', h, 16)
        else:
            line = {b'mtxs': 'm', b'OggS': 'o'}.get(h[:4], 'd')
        out.append(stem + ' ' + line)
    assert len({x.split()[0].lower() for x in out}) == len(out), 'names are not unique without their extension'
    print('\n'.join(sorted(out)))


if __name__ == '__main__':
    main()
