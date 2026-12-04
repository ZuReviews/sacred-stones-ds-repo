# Sacred Stones DS 0.42: what's added since 0.28

Everything below was added between 0.28 and 0.42. Install `Sacred Stones DS 0.42.apk` over the old version; your ROM, saves and settings carry over. No game files are included in the app.

A note on testing: map graphics, portraits and the game fonts have been checked on an AYN Thor. The cheats, fast forward speeds, save-state thumbnails and battle-card auto-open have only been tried against a test page, not yet confirmed on the device.

## Lower screen

**Real map graphics (0.31).** The DANGER map now draws the chapter's actual map art instead of flat colors, with the danger overlay on top. Can be turned off in the gear menu.

**Unit portraits (0.31 to 0.35).** The cursor card shows the unit's face next to their stats. The faces are read from your own ROM and put together the same way the game does it, so nothing from the game ships in the app.

**Battle card auto-open (0.38).** When you pick an attack target (one of your units is active and the cursor is on an enemy), the page jumps to the cursor card with the battle forecast, then goes back to the tab you were on. Gear menu: BATTLE CARD: AUTO / OFF.

## Emulator and play

**Fast forward 2x to 6x (0.29, 0.37).** The FF button cycles 2x, 3x, 4x, 5x and 6x. The speed carries over between launches.

**Save-state thumbnails (0.36).** Each save now stores a small screenshot. The STATES screen shows eight slots, four per page (2x2 grid), each with its picture and date and time, plus PREV and NEXT. Slots saved before 0.36 show "no picture" until saved again.

**Cheat menu (0.30).** Under the gear menu: a list of toggles and one-tap options, including an "all cheats" switch. Using any cheat switches RetroAchievements off until the next restart.

## Look and feel

**Game fonts (0.36 to 0.42).** Two new FONT options, GAME MENU FONT and GAME DIALOGUE FONT, built on the fly from the letters stored in your own ROM. Both are 10% larger as of 0.42.

**New icon (0.36).** A sword over a shield.

## Under the hood

- The game-font scan reads the ROM in Java, with crash markers: if the app ever dies while building a game font, the next launch resets the font and turns game fonts off, and DEBUG shows the step that failed (0.40, 0.41).
- DEBUG now shows the portrait table, chosen layout and check numbers, the game-font status and the map-graphics status.
- Build tooling and the toolchain notes are unchanged. Build with `tools/build_apk.sh`.

## Version by version

| Version | Added |
|---|---|
| 0.29 | Fast forward 2x to 5x |
| 0.30 | Cheat menu |
| 0.31 | Real map graphics, first portraits attempt |
| 0.32 to 0.34 | Portrait table and layout work |
| 0.35 | Portraits fixed (layout rows are stored bottom-up) |
| 0.36 | Save-state thumbnails, game fonts, new icon |
| 0.37 | Fast forward 6x |
| 0.38 | Battle card auto-open |
| 0.39 to 0.41 | Game-font scan made more tolerant, then moved to Java with crash markers |
| 0.42 | Game fonts 10% larger |

Built on Super Mario Advance Dual/Link by Jack (Nihilspire), GPL-2.0-or-later. Playtester: Jack.
