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
mkdir -p out/tests/java
javac -nowarn --release 17 -encoding UTF-8 -d out/tests/java manager/app/src/main/java/io/github/fflmod/fflmod/core/FileTable.java \
  manager/app/src/main/java/io/github/fflmod/fflmod/core/PakBuilder.java tests/PakTest.java
java -cp out/tests/java PakTest out/tests/packs
