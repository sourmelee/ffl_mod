# Mod packs and switches

Since 1.1.38-en3. Open the manager and press **Mods and features**.

- **Mod packs** replace files of the game: graphics, music, sounds, text, data and maps.
- **Switches** turn parts of FFLmod itself off.

Nothing changes until you press **Apply**. The game's own files are never changed, so removing a pack brings the original back.

## Using packs

1. **Add a mod pack** and choose a ZIP. The manager lists what it found and which files it cannot use, and why.
2. Put the packs in order. When two packs replace the same file, **the one higher in the list is used**.
3. Press **Apply**. If the game is open, it closes, so save your progress first.

Adding a pack with the same `id` replaces the older one and keeps its place in the list.

**If a pack stops the game from starting:** after three failed starts in a row the game starts without any packs.
Your switches stay as they are. Turn off the pack that causes it and press **Apply** again; that also brings the other packs back.
A start counts as failed when the game closes within its first 450 frames, so quitting that quickly three times has the same effect.

Uninstalling the game removes the applied packs. The manager keeps its list, so one **Apply** after reinstalling is enough.
**Update mod** keeps them.

## Making a pack

A pack is a ZIP with files named like the ones they replace. Folders inside the ZIP do not matter, and neither do upper and lower case or the
extension: `graphics/mon12_0.png` replaces `mon12_0`. All names are in
[`gamefiles.txt`](../manager/app/src/main/assets/gamefiles.txt), with their kind and size.

```
my-pack.zip
├── pack.json
├── graphics/mon12_0.png
├── music/snd0_1.ogg
└── data/boot_data.dat
```

Some names: `mc…` map tiles, `mpk…` maps, `fldchr…` field characters, `mon…` monsters, `btlbg…` battle backgrounds, `efcimg…` effects,
`snd…` music and sounds, `msg…` story text, `message` and `system_message` other text, `boot_data` items, monsters, jobs and magic.

To get the originals, unpack `main.obb` of **your own copy** of the game (version 1.2.0) with a tool that reads it.
Please share only what you made yourself, not files of the game.

### pack.json

Optional. Without it the pack is called like the ZIP.

```json
{
  "id": "my-pack",
  "name": "My pack",
  "author": "Me",
  "version": "1.0",
  "description": "Repaints one monster and changes one song.",
  "loops": { "snd0_1": [44100, 2646000] }
}
```

| Field | Meaning |
| --- | --- |
| `id` | Letters, digits and `-`. Keep it the same in every version of your pack. Without it, the name is used. |
| `name`, `author`, `version`, `description` | Shown in the list |
| `loops` | Per song: where the loop starts and ends, in samples. Without it, the whole song repeats. |

### What each kind of file needs

| Kind in `gamefiles.txt` | Give | Rules |
| --- | --- | --- |
| `i`, `n` image | PNG | Same size as the original, either the stored size (last two numbers) or the drawn size (the two before; `n` has only one size). The game cuts images up at fixed positions, so they cannot grow. |
| `p` image | PNG | Same size as the original |
| `m` music | Ogg Vorbis | Loop points come from `pack.json` |
| `o` sound | Ogg Vorbis | |
| `d` data, text, maps | the game's own format, unpacked from the OBB and edited | Not checked. A broken file can stop the game; see above. |

Files with the game's own headers (`ICP`, `INP`, `mtxs`) are taken as they are.

The manager skips files that break these rules and uses the rest. Limits: 64 MB per file, 1 GB per ZIP.

### Good to know

- **Images that the mod recolours.** Some characters of FFLmod are made at run time by recolouring a game image, and the Worlds of Light and
  Darkness change the colours of map tiles. Both need the game's palette format. A PNG has no such palette, so it is shown with its own colours.
- **Whole files are replaced.** Two packs that change different monsters both bring a complete `boot_data`, and only the higher one counts.
- **Text files hold every language of the game.** A changed line shows up only in the language in which you changed it. The English edition
  corrects some story lines; it recognises them by their original text, so a line that you changed stays yours.
- **Data** is read before FFLmod makes its own changes. Where both change the same value, such as a rebalanced monster, FFLmod's value is used;
  turn off the matching switch to use yours.
- **New maps and characters** have their own guide: [NEW_MAPS.md](NEW_MAPS.md).

## Switches

Everything is on at first. Controller support and bug fixes always stay on.

| Switch | When off |
| --- | --- |
| Dash | No dash and no button for it |
| Widescreen and 4:3 | The original picture |
| Reward settings | Original EXP, gil and AP, no recovery on level-up, no Tail Battle AUTO, no extra Config tab |
| Battle rules | Original counters, Slow and fusion learning |
| Enemy changes | Original monsters and bosses |
| Stronger Jobless | Jobless inherits nothing; Recollect needs 3 slots |
| Jobs of both sides * | Current jobs stay, but jobs of the other side can no longer be picked |
| Guests and formation * | Guests outside the party cannot be reached until you turn it on again |
| Shared summons * | Sharing stops; what was shared stays |
| Challenge dungeons | Town moogles no longer offer them |
| Shops and treasure | No Alarm or Dream Harp in shops, original chests from the merchant in the Forest of the Fey. An Alarm you own still works. |
| Worlds of Light and Darkness * | Always the World of Dusk |

\* Changes how your save is used. The manager keeps a copy of the save before it applies such a change (the last five). Store one as a file
under **Save copies**, then use **Import save** on the first screen to go back to it.

## FFArchitect exchange

**Export this pack to FFArchitect** compiles one pack using its current library contents, even if it is disabled. **Export enabled packs to FFArchitect** uses the pending order and switches, exactly as Apply would. Neither button changes the game. A selected pack that needs a map from another pack must be exported together with its dependency. A snapshot of an empty list contains only switches.

Move the private `.pak` to a computer and choose **Tools → FFLmod → Import Android snapshot** in FFArchitect. Use a clean Android 1.2.0 extraction. Edit and choose **Export Android pack**. Add the returned ZIP and disable any original packs it includes before applying. Avoid combining a compiled map snapshot with other map packs in the same chapter. Keep source ZIPs for editing their original Tiled and JSON files.

**With switches** restores the twelve built-in settings listed in the import dialog. The ordinary add action keeps your current settings. The native implementations stay in FFLmod. A binary map index can add or remove a map without a JSON definition, so its replacement or removal can trigger a save backup. Always keep an exported save. Neither ZIP nor snapshot includes the player's saves.

FFArchitect uses the existing version 1 FFLP file on the way out and a ZIP on the way back. The optional integer `fflmodOff` in pack.json uses bits 0 through 11. The flag `ffarchitect` requests rejection if files would be skipped. The manager recognizes compiled extra map banks, names, character textures, effect textures and INM wrappers. FFGame patch archives require reconstruction and are refused as packs. Keep snapshots and returned ZIPs private because they can contain original game assets.

The optional desktop helper takes ZIPs in highest priority first order. From the fork root, with JDK 17+ and a new build folder, run these shell commands.

```sh
core=manager/app/src/main/java/io/github/fflmod/fflmod/core
mkdir -p out/architect
javac --release 17 -encoding UTF-8 -d out/architect "$core/FileTable.java" "$core/PakBuilder.java" "$core/Content.java" "$core/Json.java" "$core/Obb.java" tools/ArchitectPack.java
jar --create --file out/ArchitectPack.jar --main-class ArchitectPack -C out/architect . -C manager/app/src/main/assets gamefiles.txt
java -jar out/ArchitectPack.jar new.pak main.obb first.zip second.zip
```

For replacements without JSON maps, `-` can stand in for the OBB. On Windows the offline manager build script accepts `-PatchDir` for the matching en3 patch files and `-OutputRoot` for a separate local test build.

## For developers

The manager merges the packs into one file and the game fetches it.

| Part | Where |
| --- | --- |
| Check and merge | `core/PakBuilder.java`, `core/FileTable.java` (plain Java; `tests/PakTest.java`) |
| New maps | `core/Content.java`, with the game's own files read by `core/Obb.java` (`tests/MapTest.java`, which also takes your `main.obb` and packs) |
| Library, switches, screen | `Mods.kt`, `Features.kt`, `ModsActivity.kt` |
| Hand-over | `ModsProvider.kt` in the manager; `src/java/FFLModMods.java` in the game (after a change run `tools/java2smali.sh`) |
| Loader and switches in the game | `src/mods.h`; `FEATURE(SW_…)` in `src/fflmod.c` |
| Test against the real library | `tests/emulate_mods.py libfflmod.so libjniproxy.so main.obb [merged.pak]` |

The hand-over uses the save screen that the mod already adds to the game (`fflmod.intent.action.APPLY_MODS`), so the game's manifest did not change.
Any app can open that screen, so the game takes nothing from the request but the wish to apply: the file always comes from the manager's provider,
which answers only the game.

### `fflmod_mods.pak`, version 1

Little endian, in the game's external files folder.

| Offset | Size | |
| --- | --- | --- |
| 0 | 4 | `FFLP` |
| 4 | 4 | version, 1 |
| 8 | 4 | switches that are **off**, one bit each (`SW_…` in `src/mods.h`; never renumber) |
| 12 | 4 | number of files, at most 4096 |
| 16 | 4 | size of the name block, at most 65536 |
| 20 | 4 | size of the whole pak |
| 24 | 4 | FNV-1a over bytes 8 to 23, the index and the names |
| 28 | 12 each | index: name offset in the name block, data offset in the pak, data size; sorted by name |
| | | names without folder and extension, each ending in 0 |
| | | data |

A pak that does not match in any of this is ignored: no packs, every feature on.

The game looks files up through `MtxFileManager::LoadFile`, `OpenFileForResource` and `IsFileExist`; the loader answers first when the pak has that name.
A PNG goes in behind `IN`, `P` or `M`, and the flag byte of the original. `M` means that eight bytes follow the PNG: `FLGS`, drawn width, drawn height (16 bits each).
The game does not look at that third letter, and the loader sets the drawn size after the texture is made. Songs get the `mtxs` header: length, loop start, loop end in samples.
