# English integration: 1.1.38-en3

This fork wires the reviewed translations into the native hooks and Android
interfaces. It retains Japanese support in the same universal game installation.
Original game data and the OBB are unchanged. `DISPLAY_4X3.md` describes the
4:3 display support.

## State

| | |
| --- | --- |
| Upstream base | 1.1.38 (`2743c36`), merged 2026-12-24 |
| Native strings | 32 (nine new since 1.1.15-en1) |
| Story overrides | 161 |
| Manager / save dialog strings | 68 / 19 |
| Hook table | 80 hooks match the retail 1.2.0 `libjniproxy.so` (`tools/verify_offsets.py`) |
| Device | 1.1.15-en1 and 1.1.38-en3 were reported running on a phone; new maps have not been tried on one yet |
| Packs and switches | Loader run against the retail library (`tests/emulate_mods.py`); manager and hand-over run on Android 9 and 14 emulators with a stand-in game. The effect of each switch in the running game is not tested yet |
| New maps | The game's own map loader and event engine run on the example pack, from an unmodified library in an emulator; not seen in the running game yet |

New text uses names from the game's own English tables: World of Light / Darkness /
Dusk, "rift", "Crystal". The rift menu's third choice and the sealed door in
Mt. Gulg are the game's own messages and were already in English.

Upstream 1.1.27 began to hook `GameClass::GetMapName`, which this fork also hooked.
One import slot holds one hook, so git merged both without a conflict while the
second would have failed at run time. `hook_GMapName` now passes its result to
`english_map_name`; our own hook is only a fallback. `tools/verify_offsets.py`
prints a note when a fork hook and an upstream hook meet in one slot.

## Packs and switches (1.1.38-en3)

Mod packs and feature switches are this fork's own ([docs/MOD_PACKS.md](docs/MOD_PACKS.md)). For the next merge:

- Every upstream feature that a switch covers starts with a `FEATURE(SW_…)` test in `src/fflmod.c`. When upstream adds a feature,
  decide which switch it belongs to. When upstream rewrites a gated function, check that the test is still there.
- `mods_init()` must stay the first call of the installation and `mods_install(h)` must come before `english_install`.
- The texts of the manager's new screen are in `res/values/mods.xml` and `res/values-ja/mods.xml`. They are written by hand; the generator
  does not touch them.
- `src/smali/FFLModMods.smali` is generated from `src/java/FFLModMods.java` by `tools/java2smali.sh`.

## New maps in packs (1.1.38-en3)

New maps, people, signs, shops and doors in packs ([docs/NEW_MAPS.md](docs/NEW_MAPS.md)). For the next merge:

- `hook_GMapName` asks `mods_map_name` first, and `hook_LoadMap` calls `mods_other_map` when the game says that a map does not exist.
- Upstream adds events to some maps itself and does so only while their numbers stay below 255. `Content.java` therefore stops at 250.
  If upstream starts to use map numbers from 3200 to 9899, `FIRST_MAP` and `LAST_MAP` have to change.

## Merging a new upstream version

```sh
git fetch upstream && git merge upstream/main
python3 -I tools/check_untranslated.py          # lists Japanese text without English
# wrap new text in LOCAL_TEXT(game, sjis, utf8, sj); add it to translations/catalog.json and japanese_strings.csv
node tools/generate_localization.mjs            # update the expected count there and in tests/localization_test.c
sh tests/run.sh
python3 -I tools/verify_offsets.py path/to/libjniproxy.so
```

## Releasing

Set `FFLMOD_VERSION` in `src/fflmod.c` and `versionCode` / `versionName` in
`manager/app/build.gradle.kts`, add `release-notes/VERSION.md`, and bring them to
`main`. The release workflow then builds and publishes. It needs two repository
secrets: `FFLMOD_KEYSTORE_B64` and `FFLMOD_KEYSTORE_PASSWORD`. The keystore must be
the one that signed the 1.1.15-en1 manager; the workflow stops on any other
certificate, because Android would refuse the update. Keep a backup of that file:
without it no installed manager can be updated in place. The game itself is signed
with the key in the manager's assets, which is the same as upstream's.

A `-` in the version makes a pre-release. To try a build before publishing, put the
payload into the manager with `PATCH_DIR` (`tools/build-manager-local.sh`).

## Implemented

- English recognition for the Magus, For debugging, and Recollect guards;
  the original Japanese UTF-8/SJIS checks remain available.
- English selections for 32 native names, descriptions, help strings, Dash
  labels, and the fourth configuration page. Already-patched checks use the
  same selected strings. Recollect's cost is reapplied if the table reloads.
- Migration of Styx's recognized default name, preserving other nicknames.
- 161 English story text/speaker overrides across the relevant banks, including
  four 6 JP -> 7 JP message corrections. The overlay changes only non-owning
  pointer arrays and restores original pointers when leaving English.
- Map-name lookup supplies Challenge Dungeon for the previously empty English
  record 165. The owning map-name table is untouched.
- English default and Japanese Android resources for all 68 manager entries,
  referenced by 76 Kotlin call sites plus the application label.
- 19 bilingual injected save-dialog strings at 23 original call sites. A helper
  inside the game's injected DEX uses the running game's language snapshot;
  otherwise it uses the manager's explicit locale or the Android locale.
- Manager release downloads now use `sourmelee/ffl_mod` rather than upstream.
  Compatibility and payload hash checks remain enabled.

The ELF import resolver finds and validates SetMessageList/GetMapName imports
by dynamic symbol and expected function pointer. It adds no guessed GOT offsets.
The existing mod's supported-binary checks still apply. Other mods' unexpected
nonempty text is preserved rather than overwritten.

## History: validation of 1.1.15-en1 (2026-11-21)

- Generated data/resources match the reviewed translation inputs.
- The native source passed ARM64 C compile/static analysis with Clang 19.1.5.
- Actual C overlay tests compiled and ran with MSVC 14.44 on the host: all 16
  bank layouts, all 161 overrides, all 23 native translations, source fingerprints,
  bounds/ownership guards, idempotence, language restoration, map-name lookup,
  and ELF import checks passed. This is not an Android execution test.
- The complete manager APK compiled, dexed, linked, aligned, and signed using the
  installed SDK 36.1/build-tools 36.1.0, Kotlin 2.2.20, JDK 21, and cached
  apksig 9.2.1. APK v2/v3 signatures verified; English/Japanese labels and
  min SDK 24 / target SDK 34 were inspected in the final APK.
- Save-dialog helper references and invoke register bounds passed static checks.

## Translation maintenance

For the 119 source strings, edit column D in
`translations/japanese_strings.csv`, then run:

```sh
node tools/generate_localization.mjs
node tools/generate_localization.mjs --check
```

This regenerates `src/english_text.h`, manager resources, and `FFLModText.smali`.
For restored dialogue, speakers, the map name, and JP award messages, edit column
D in `translations/completion_review/mod_related_translations.csv` and regenerate.
For its duplicated original source entries, `japanese_strings.csv` takes
precedence. Retain IDs, Japanese originals, and control tags. The override JSON
provides bank/slot/expected-original metadata; it is not the English editing input.
The original 352-entry audit separates the 136 mod-related entries from 216
supplemental entries; those supplemental translations are not automatically
inserted into unrelated base-game scenes.

The earlier extraction/completion tools describe the **unlocalized baseline**.
They now stop before overwriting its reviewed catalog on this integrated fork.
Use the generator/checks above for ordinary translation edits. The older audit's
coverage figures are provenance, not a new claim of a full Android playthrough.

Before release, test English and Japanese; language changes; an existing save
with a custom nickname; Styx/Blue Magic/Alarm; Recollect's cost and Slow help;
Config tabs 3 and 4 (reward rates, Tail Battle AUTO); the rift in the airship and the
crystal in the Crystal Temple; restored moogle entrances; challenge and ghost-ship text;
coordinate/Karma captions; and both save import/export flows. Confirm wrapping,
font fit, page breaks, and dialogue control tags on an actual device.
