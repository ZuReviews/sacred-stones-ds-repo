/* Desktop check of the built-in emulator path: boots a ROM, runs frames, reads memory, sends buttons, round-trips a state.
 * Usage: test synth.gba   (the tiny program in synth_rom.s) */
#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#include "gbacore.h"
void gba_log(const char *m) { fputs(m, stderr); }
static int fails;
#define CHECK(c, msg) do { if (!(c)) { printf("FAIL: %s\n", msg); fails++; } else printf("ok:   %s\n", msg); } while (0)
int main(int argc, char **argv) {
  static int16_t au[16384]; int w, h, fresh;
  CHECK(gba_init(".", ".") == 0, "init");
  CHECK(gba_load(argv[1]) == 0, "load");
  for (int i = 0; i < 120; i++) gba_run();
  int c1 = gba_peek(0x0202BCFE);
  for (int i = 0; i < 10; i++) gba_run();
  int c2 = gba_peek(0x0202BCFE);
  printf("      counter %d -> %d (10 frames later)\n", c1, c2);
  CHECK(((c2 - c1) & 255) == 10, "EWRAM counter advances one per frame");
  const uint16_t *fb = gba_frame(&w, &h, &fresh);
  CHECK(w == 240 && h == 160 && fb[0] == 0x001F && fb[240 * 80 + 120] == 0x001F, "frame is 240x160 and blue (RGB565)");
  gba_set_pad(1 << 8);                                  /* RETRO A */
  for (int i = 0; i < 5; i++) gba_run();
  int key = gba_peek(0x03000000);
  printf("      KEYINPUT low byte with A held: %02x\n", key);
  CHECK((key & 1) == 0, "A button reaches the game (KEYINPUT bit 0 low)");
  gba_set_pad(0);
  for (int i = 0; i < 5; i++) gba_run();
  CHECK((gba_peek(0x03000000) & 1) == 1, "released again");
  uint8_t buf[16]; gba_read(0x08000000, buf, 4);
  CHECK(buf[3] == 0xEA, "ROM readable at 08000000 (branch opcode)");
  int n = gba_audio(au, 16384);
  printf("      audio samples: %d, rate %.0f, fps %.3f\n", n, gba_rate(), gba_fps());
  CHECK(n > 0, "audio produced");
  size_t sn = gba_state_size(); void *st = malloc(sn);
  CHECK(sn > 0 && gba_state_save(st, sn), "state save");
  for (int i = 0; i < 30; i++) gba_run();
  int moved = gba_peek(0x0202BCFE);
  CHECK(gba_state_load(st, sn), "state load");
  CHECK(gba_peek(0x0202BCFE) != moved, "state load rewinds the counter");
  gba_unload();
  printf(fails ? "%d FAILED\n" : "all passed\n", fails);
  return fails != 0;
}
