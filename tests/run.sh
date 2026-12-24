#!/bin/sh
# All checks that need no game files. Run from anywhere.
set -eu
cd "$(dirname "$0")/.."
mkdir -p out/tests
for t in tests/*_test.c; do
  n=$(basename "$t" .c)
  ${CC:-clang} -std=c11 -Wall -Wextra -Wno-unused -Wno-unused-parameter "$t" -o "out/tests/$n"
  "out/tests/$n"
done
node tools/generate_localization.mjs --check
python3 -I tools/check_untranslated.py
