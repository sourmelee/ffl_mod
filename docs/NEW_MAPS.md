# New maps and characters

Since 1.1.38-en3 a [mod pack](MOD_PACKS.md) can add maps, characters, dialogue, signs, shops and doors.
You draw maps in [Tiled](https://www.mapeditor.org) (free) and describe the rest in a JSON file. The manager builds the game's own formats
from that on the player's phone, so a pack needs no files of the game, and several packs can add to the same town.

A complete example is in [`examples/cellar`](../examples/cellar): zip the files in that folder and add the ZIP in the manager.
A child in a yellow raincoat then stands near the entrance of one town in each chapter from the Prologue to Finale: Part 1.

## The shortest pack

```
my-pack.zip
├── pack.json              optional, see MOD_PACKS.md
├── harbor.json            what is on the map
├── harbor.tmj             the tiles, from Tiled
└── fldchr1500_0.png       a new character
```

`harbor.json`:

```json
{
  "map": 4200,
  "chapter": 0,
  "tiles": "harbor.tmj",
  "name": "Old Harbor",
  "music": 18,
  "people": [
    { "at": [5, 6], "sprite": 1500, "says": "The boats left years ago." }
  ],
  "doors": [
    { "at": [7, 10], "to": 500, "spot": [33, 32] }
  ]
}
```

Now the player needs a way in. Add a door or a person to a map of the game, in a second file:

```json
{
  "map": 500,
  "chapter": 0,
  "people": [
    { "at": [32, 31], "sprite": 1500, "says": "I know a harbor.",
      "takes": { "ask": "Do you want to go there?", "to": 4200, "spot": [7, 9], "facing": "up" } }
  ]
}
```

Without `tiles`, the file **adds** to a map that exists. Everything that is there stays. One JSON file can also hold a list: `[ { … }, { … } ]`.

## Numbers

- **Map:** new maps use 3200 to 9899, but not 7777. Two packs with the same new number in the same chapter clash, and the one higher in the
  list is used. Pick a range of your own, such as 5210 to 5219.
- **Chapter:** each chapter has its own maps and dialogue, and a door leads only to maps of the same chapter.
  `"chapter": [0, 1]` puts a map into several.

  | | | | |
  | --- | --- | --- | --- |
  | 0 Prologue / Dawn (Prologue) | 1 Dawn (Chapter 1) | 2 The Dragoon | 3 The Ranger |
  | 4 The Bard | 5 The Dark Knight | 6 The Memorist | 7 The Dancer |
  | 8 The Paladin | 9 The Ninja | 10 Dusk | 11 Finale: Part 1 |
  | 12 Finale: Part 2 | 14 Ending | 15 Gladiators' Hall | |

- **Places** are `[x, y]` in tiles, counted from 0 at the top left. Tiled shows them at the bottom of its window.
- Numbers of the game's maps, items and spells can be looked up with a tool that reads the game's files.

## Drawing the map in Tiled

1. **New map:** orthogonal, tiles of 32×32, a fixed size of up to 255×255, *Tile layer format* **CSV**.
2. **Tileset:** the picture of a tileset from your own copy of the game, 512×512 with 256 tiles, named like the game's file: `mc3_0.png`.
   The name tells the manager which tileset it is. A map can use **two**. Leave the pictures out of your ZIP, unless you repainted them.
3. **Layers**, up to four, from bottom to top:
   - The lowest one is the ground.
   - Layers whose name starts with `above` cover people: roofs, tree tops.
4. **Walking:** each tile brings its own rule from the game, so walls and barrels block. To change that, add
   - a layer called `walls`: nobody can enter where you put any tile;
   - a layer called `open`: everybody can walk where you put any tile.

   These two are not shown, and don't count as one of the four. Places without ground are always closed.
5. Save as **`.tmj`** (JSON) next to your JSON file. Mirrored or turned tiles are not possible. Object layers are ignored.

The very first tile of a map's first tileset means "nothing" to the game.

**A tileset with your own art:** repaint one and give it a new last number, for example `mc3_7.png` (0 to 255, not one that the game has).
It keeps the walking rules of `mc3`. Use that file as the tileset in Tiled, and put it in the ZIP.

## A new character

`fldchr1500_0.png`: any number from 1000 to 32767, then the look (0 for the first). 250×300 pixels, transparent background, cut into cells of 50×50 in which
the game shows the middle 48×48. People on a map use nine of them:

| | 1st column | 2nd | 3rd |
| --- | --- | --- | --- |
| 1st row | facing down, standing | step | other step |
| 2nd row | facing up | step | other step |
| 3rd row | facing left | step | other step |

The game mirrors the third row for the right. `fldchr1500_1.png` is a second look: `"sprite": 1500, "look": 1`.
You can also use the game's characters by their number. Only those that walk like townspeople look right.

## All entries

**The map**

| Entry | Meaning |
| --- | --- |
| `map`, `chapter` | See above. Always needed. |
| `tiles` | The Tiled map. Only for new maps, as are the entries below. |
| `name` | Shown when the player enters |
| `music`, `battleMusic` | Number of the song: 18 is `snd0_18` (Town). Without it, silence. |
| `background` | Colour outside the map, `"#000000"` |
| `start` | Where the player stands if nothing else says so; otherwise the middle |
| `teleport` | `true`: Teleport works here |

**`people`**

| Entry | Meaning |
| --- | --- |
| `at`, `sprite` | Always needed |
| `look`, `facing` | The look (0), and `"up"`, `"down"`, `"left"` or `"right"` |
| `walk` | `"no"`, `"free"`, or `"area"` with `"area": [x, y, width, height]` |
| `speed` | 0 to 7, usually 2 |
| `says` | See below |
| `shop` | `{ "items": [420, 421], "title": "Cellar Shop" }`, or `"magic"` instead of `"items"`. Up to 64. The game sets the prices. |
| `takes` | Leads the player away: `to`, `spot`, `facing`, and `ask` for a yes-or-no question first |

**`signs`:** `at`, `says`, and `size` (`[width, height]`) for something wide.

**`doors`:** `at` and `size` of the tiles that work as the door, `to` (map), `spot` (where the player arrives) and `facing`.
A door works when somebody steps on it, so the tile must be open.

`layer` is for the few maps with bridges, where people can be on different levels. It is 0 otherwise.

**Text:** `"Hello"`, or `{ "speaker": "Ann", "text": "Hello" }`, or a list of these for one message after the other. Long messages wrap and turn pages by themselves.
For translations write `{ "en": "Hello", "ja": "…" }` instead of a text (also `fr`, `zh-Hans`, `zh-Hant`, `ko`). Other languages get the English one.

Entries starting with `//` are ignored, so you can use them for notes.

## What the manager checks

- **When you add a pack:** the JSON and Tiled files. It says what is wrong and where, and leaves that map out.
- **When you press Apply:** that maps, tilesets, characters and the places behind doors exist, and that everything fits: at most 60 people and 250
  people, signs and doors on one map. If something is wrong, nothing is applied and the game stays as it was.

It cannot tell whether a player can get stuck. Check that arriving places are open, that nobody blocks a narrow way, and that every map has a way out.

## Saves

The save remembers the number of the map. If a player saves on a new map and later removes the pack, the game continues on the world map of that
chapter. The manager warns before that and keeps a copy of the save.

## Not possible yet

- New party members, monsters, items, jobs or spells. (You can change the existing ones by replacing `boot_data`.)
- Treasure chests, random battles and events that remember something, such as people who appear only after you did something.
- Cutscenes.
