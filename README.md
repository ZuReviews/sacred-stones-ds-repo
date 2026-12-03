# Sacred Stones DS

A second-screen companion for **Fire Emblem: The Sacred Stones (Europe)** (game code BE8P, CRC32 `B3005195`, the RetroAchievements
version). It plays the game in its own built-in emulator (mGBA) on the top screen and puts a live companion page on the lower screen,
aimed at the **AYN Thor**. A RetroArch mode (reading the game over RetroArch's network commands) remains as a fallback.
Nothing from the game ships: the player picks their own ROM.

## What the lower screen shows
Tabs along the top (built-in mode):

| Tab | What it does |
|---|---|
| CURSOR | The unit under the game's cursor: stats, growths, items, and a battle forecast against it |
| ROSTER | Your units: stats, growths (STATS / GROWTHS), items |
| ENEMIES | Enemies on the map, nearest first, with their weapon, drop and distance |
| DANGER | Where enemies can reach, from each enemy's class movement. Tap an enemy or SHOW RANGE; FIT / zoom with finger scrolling |
| SUPPORT | Support points and levels per pair, with the gain per turn and who is adjacent |
| GUIDE | The current chapter (opens on THIS), the next chapters and both routes: goal, boss, recruits, missables, loot, shop, who you must bring |
| gear | Settings and tools (below) |

The header line shows the real chapter name, turn and gold.

**Battle forecast** (enemy cards, against the unit you last selected in the game): damage, hits, hit and crit chance, and the
counter-attack. It is an estimate: it ignores terrain, weapon stat bonuses and skills. Compare it with the game's own forecast.

**Gear menu:** ACHIEVEMENTS (RetroAchievements), SCREEN FILTER (off / LCD3x / LCD grid v2 / CRT), GBA COLORS (raw or the original handheld's
palette), AMBIENT FILL (blurred glow in the side bars), FF MUSIC (experimental: music at normal speed while fast-forwarding), FONT, DEBUG.

## Setting up
**Built-in emulator (default).** Install the APK, tap **CHOOSE ROM** and pick your Fire Emblem: The Sacred Stones (Europe) file
(CRC32 `B3005195`). Every launch opens a start screen (**CONTINUE**, or START on the controller; **CHANGE ROM** to pick another file).
Buttons are mapped by label by default (A/B setting at the bottom). **L2** saves state slot 1, **R2** loads it, **L3** toggles
fast-forward; the STATES button opens 8 save-state slots. Battery saves live in the app's storage. A controller or the handheld's own
buttons are needed (no on-screen pad).

**RetroArch mode.** Tap "use RetroArch instead" at the bottom. RetroArch (Nightly is best) needs Settings > Network > **Network
Commands: ON**, **Network Command Port: 55355**, the mGBA core, and the same ROM loaded. RetroAchievements then runs in RetroArch.

## RetroAchievements (built-in mode, softcore)
Gear > ACHIEVEMENTS > SIGN IN opens a login dialog (the password is sent once; only a login token is kept on the device). The ROM is
identified by its hash and its achievements run every frame through [rcheevos](https://github.com/RetroAchievements/rcheevos) (MIT,
vendored in `native/rcheevos/`). Unlocks appear as a toast. Softcore only, since save states stay on. The European ROM's hash may not
be registered with RetroAchievements; the tab says so if it is not recognised.

## FF button and FF music
Built-in: 4 frames per refresh. With FF MUSIC off the sound is muted. With it on, the music engine's tempo is cut to a quarter while the
fast audio is time-stretched back to real time (pitch kept). It is experimental and can run slightly fast. RetroArch mode: sends
`FAST_FORWARD`, which RetroArch cannot report back, so the label is a best guess.

## What it reads
Memory is read from the emulator (or RetroArch's mirror): gBmSt/gPlaySt `0202BCB0`, player units `0202BE4C` (62 x `0x48`), enemy and NPC
units `0202CFBC` / `0202DDCC`, gActiveUnit `03004E60`, the map `0202E4D4`; names and data from the ROM's character, class and item tables
(`08F00000`, `08F033AC`, `08F05DAC`) and its compressed text. `window.Native.mem("202bcf0:32")` returns hex. Support thresholds
(C 80, B 160, A 240) are the FE Wiki's Sacred Stones totals. Chapter guide data comes from fireemblemwiki.org chapter pages; a blank field
means the page did not say. Guide information is based on the Fire Emblem Wiki (https://fireemblemwiki.org).

## Build and test
```
bash ~/work/SMBA-Dual-Screen-Mods/tools/setup_toolchain.sh   # Jack's script: android.jar (API 33) to ~/src/platforms, sysroot, patched mGBA
sudo apt-get install aapt zipalign apksigner dalvik-exchange  # plus a JDK 17+
bash tools/build_apk.sh                                      # -> out/Sacred Stones DS <VERSION>.apk (VERSION in LinkActivity.java)
```
The native library (`libsslink.so`, arm64 only) is rebuilt when a file in `native/` changes. The signing key is made on the first build
(`tools/sslink.keystore` + `.pass`, git-ignored). Page checks: `tests/mock/` (Playwright with a fake bridge; see its README). They test the
page only, not the emulator, the native code or the network.

## Credits and licence
Licensed **GPL-2.0-or-later** (see `LICENSE`), like the project it is built on.
Built on **Super Mario Advance Dual and Link** from [SMBA-Dual-Screen-Mods](https://github.com/Nihilspire/SMBA-Dual-Screen-Mods) by Jack
(Nihilspire), used with his permission: the RetroArch network reader, the WebView/ROM-picker shell, the emulator thread, audio,
second-screen window and build scripts are his work, adapted here. **Playtester: Jack.**
Emulation is **mGBA** (MPL-2.0, github.com/libretro/mgba commit `7a12d6d4` with Jack's `native/mgba-dual.patch`) and the compiler-rt builtins
(Apache-2.0 with LLVM exception). Achievements use **rcheevos** (MIT).
Fan-made, not affiliated with Nintendo or Intelligent Systems. The launcher icon is original.

## Fonts
Embedded in `assets/index.html` as base64: Pixelify Sans, Lora and Belleza (SIL Open Font License 1.1) and a digits-only subset of Roboto
(Apache License 2.0). The "Optima-style" option is Belleza, an open font with a similar look; Optima itself is not included.
