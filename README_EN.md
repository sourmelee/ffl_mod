# FFLmod, English edition

An unofficial mod for **Final Fantasy Dimensions / FINAL FANTASY LEGENDS: Hikari to Yami no Senshi** on Android.
It adds controller and keyboard support, widescreen and 4:3 display, and many gameplay improvements.
This is a fork of [fflmod/ffl_mod](https://github.com/fflmod/ffl_mod) with English text; the original author made the mod.

Currently based on upstream **1.1.38**.

## What you need

- The Japanese Google Play version **1.2.0** ("FFレジェンズ 光と闇の戦士"), bought and installed on an arm64 device.
  That release contains the English text as well.
- The separate English app *Final Fantasy Dimensions* (1.1.9) is a different program and is not supported.
- No game files are included here. The manager app patches the copy on your own device.

## Install

1. In the original game, save to the cloud from the cloud button on the title screen.
2. Download `fflmod-manager.apk` from [Releases](https://github.com/sourmelee/ffl_mod/releases) and install it.
   If Play Protect blocks it, open the details and choose to install anyway.
3. Open the manager and press **Install mod**. It builds the modded game, asks you to uninstall the original, and installs the result.
4. To bring your cloud save over, export "Google Play Games" data with [Google Takeout](https://takeout.google.com/) and pick the ZIP under **Import save**.

## Update

- **From an earlier English version:** install the new `fflmod-manager.apk` over the old one, open it and press **Update mod**. Saves stay in place.
- **From the Japanese FFLmod:** its manager has the same app name but another signature, so uninstall that *manager* first
  (not the game), then install this one and press **Update mod**. Saves stay in place.
- Exporting a save before each update is a good habit.

Preview versions have a `-` in their name (`1.1.38-en3`). Hold the version line in the manager to switch previews on or off.

## Features

- **Controls:** controller and keyboard, a cursor for touch-only screens, dash with an on/off button, widescreen and 4:3.
- **Jobs and party:** jobs of both sides for everyone (12 → 17 per character), a stronger Jobless that inherits from mastered jobs,
  guests who rejoin in the finale, shared summons, a hidden character, benched formation slots.
- **Battle:** adjustable EXP, gil and AP (1.5× by default), full recovery on level-up, counters against physical skills,
  a better Slow, rebalanced enemies, the Alarm item to call rare monsters.
- **Challenge dungeons:** the ones removed from the smartphone version are back; ask the moogle in each town.
- **Finale: Part 1:** choose between the Worlds of Light, Darkness and Dusk, with the lost towns restored.

Challenge dungeons can only be tried with guests before you clear the chapter they belong to.

## Mod packs and switches

**Mods and features** in the manager (since 1.1.38-en3) does two things:

- **Mod packs:** add ZIP files that replace graphics, music, text, data or maps, choose their order, and turn each one on or off.
- **Switches:** turn off the parts of FFLmod that you don't want, such as the reward rates or the enemy changes.

Press **Apply** when you are done. [Mod packs and switches](docs/MOD_PACKS.md) explains both, and how to make a pack.
Packs can also add [new maps and characters](docs/NEW_MAPS.md).

Local test builds also support [FFArchitect exchange](docs/MOD_PACKS.md#ffarchitect-exchange). Export one pack or the enabled list as a private snapshot, edit it in FFArchitect and add the returned ZIP.

## Going back to the original

Uninstall the modded game and reinstall the original from Google Play. Modded saves do not work in the original;
it continues from your cloud save.

## For developers

- `sh tests/run.sh` runs every check that needs no game files.
- `python3 -I tools/verify_offsets.py libjniproxy.so` checks all hooks against the library from your own copy of the game.
- After merging upstream, `tools/check_untranslated.py` lists new Japanese text. See [ENGLISH_TRANSLATION.md](ENGLISH_TRANSLATION.md).
- `tests/emulate_mods.py` runs the pack loader against your own copy of the game's library and `main.obb`.
- Releases: set the version in `src/fflmod.c` and `manager/app/build.gradle.kts`, add `release-notes/VERSION.md`, and push to `main`.

## License

Code written for the mod is under the [MIT License](LICENSE). Small pieces of game data in `src/*_tab.h` belong to SQUARE ENIX
and are not covered by it. FINAL FANTASY is a trademark of SQUARE ENIX CO., LTD. This project is unofficial and not affiliated with them.
