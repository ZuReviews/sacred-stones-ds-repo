/* gbacore.c - minimal libretro frontend around the statically linked mGBA core.
 * mGBA's libretro.c is compiled into this file (its `core` object is static), so we can read the GBA's memory
 * directly. Calls the game's stat tracker (smatrack.c) after every frame. */
#include "libretro.c"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdarg.h>
#include <sys/stat.h>
#include "gbacore.h"
#ifdef SMA_CTR
#include <mgba/feature/video-logger.h>
#endif

/* from mgba-dual.patch */
extern int gbx_overclock;
extern unsigned gbx_vblank_waits;

static char fe_sysdir[512] = ".", fe_savedir[512] = ".", fe_savepath[600];
static uint16_t fb[240 * 160];
static int fb_w = 240, fb_h = 160, fb_new;
static int16_t abuf[16384 * 2];
static volatile int alen;
static uint16_t pad;
static int loaded;
static int fe_var_update, fe_cc, fe_blend;
static unsigned lag_frames;
static uint8_t *last_save; static size_t last_save_n;
#ifdef SMA_CTR
static int fe_threaded;
void gba_set_threaded(int on) { fe_threaded = on; }
/* where the picture goes: linear memory for the 3DS's GPU, at its own stride */
static uint16_t *fb_out; static int fb_stride = 240;
void gba_set_output(uint16_t *p, int stride) { fb_out = p; fb_stride = stride; }
#endif
#ifdef __3DS__
/* how long the main core sat waiting for the drawing core at the end of a frame, for the timing line */
#include <3ds.h>
#include <mgba/internal/gba/renderers/proxy.h>
static uint64_t fe_wait_ticks;
static void (*fe_real_wait)(struct mVideoLogger *);
static void fe_timed_wait(struct mVideoLogger *l) { uint64_t t = svcGetSystemTick(); fe_real_wait(l); fe_wait_ticks += svcGetSystemTick() - t; }
uint64_t gba_wait_ticks(void) { uint64_t t = fe_wait_ticks; fe_wait_ticks = 0; return t; }
/* 0.3: frames from the drawing core without stopping the main core. Waiting for the picture at each frame's end cost the main core about a third of its frame in Azahar, so the
   drawing core now finishes on its own: when a frame is done it copies it out itself, into one of three buffers that go round between the two cores (a triple buffer: the drawing core
   always has one to write, the main core always has one to show, and the third is the newest finished frame). GBA LCD colours and frame blend run on the main core after the frame,
   so with either of them on it goes back to waiting. */
static uint16_t *fe_lin[3]; static int fe_w, fe_s = 1, fe_async; static volatile int fe_mid = 2;
static void (*fe_real_finish)(struct GBAVideoRenderer *);
static void fe_finish(struct GBAVideoRenderer *r) {
  fe_real_finish(r);
  if (!fe_async) return;
  uint16_t *o = fe_lin[fe_w];
  memcpy(o, outputBuffer, 256 * 160 * 2);
  GSPGPU_FlushDataCache(o, 256 * 160 * 2);
  fe_w = __atomic_exchange_n(&fe_mid, fe_w | 4, __ATOMIC_ACQ_REL) & 3;
}
void gba_set_frames(uint16_t *a, uint16_t *b, uint16_t *c) { fe_lin[0] = a; fe_lin[1] = b; fe_lin[2] = c; }
/* the newest picture not yet taken, or NULL: 256 stride x 160 */
const uint16_t *gba_take_frame(void) {
  if (!fe_async) { if (!fb_new) return NULL; fb_new = 0; return fb_out; }
  if (!(__atomic_load_n(&fe_mid, __ATOMIC_ACQUIRE) & 4)) return NULL;
  fe_s = __atomic_exchange_n(&fe_mid, fe_s, __ATOMIC_ACQ_REL) & 3;
  return fe_lin[fe_s];
}
int gba_frames_async(void) { return fe_async; }
/* The drawing thread is only woken every 16 scanlines, and the frame's last packets come after the last of those. */
void gba_nudge(void) {
  struct mVideoLogger *l = core ? core->videoLogger : NULL;
  if (!l || !l->wake) return;
  l->lock(l); l->wake(l, 15); l->unlock(l);
}
#endif

static void fe_log(enum retro_log_level l, const char *fmt, ...) {
  char b[512]; va_list ap; va_start(ap, fmt); vsnprintf(b, sizeof b, fmt, ap); va_end(ap);
  if (l >= RETRO_LOG_WARN) gba_log(b);
}
static bool fe_env(unsigned cmd, void *d) {
  switch (cmd) {
  case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: ((struct retro_log_callback *)d)->log = fe_log; return true;
  case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY: *(const char **)d = fe_sysdir; return true;
  case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY: *(const char **)d = fe_savedir; return true;
  case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: return *(enum retro_pixel_format *)d == RETRO_PIXEL_FORMAT_RGB565;
  case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS: return true;
  case RETRO_ENVIRONMENT_GET_VARIABLE: {
    struct retro_variable *v = d; v->value = NULL;
    if (!strcmp(v->key, "mgba_use_bios")) v->value = "OFF";             /* built-in HLE BIOS, no file needed */
    else if (!strcmp(v->key, "mgba_skip_bios")) v->value = "ON";
    else if (!strcmp(v->key, "mgba_idle_optimization")) v->value = "Remove Known";
    else if (!strcmp(v->key, "mgba_frameskip")) v->value = "disabled";
    else if (!strcmp(v->key, "mgba_color_correction")) v->value = fe_cc ? "GBA" : "OFF";
    else if (!strcmp(v->key, "mgba_interframe_blending")) v->value = fe_blend ? "mix_smart" : "OFF";
    else if (!strcmp(v->key, "mgba_audio_low_pass_filter")) v->value = "disabled";
    else if (!strcmp(v->key, "mgba_allow_opposing_directions")) v->value = "no";
    else if (!strcmp(v->key, "mgba_force_gbp")) v->value = "OFF";
    return v->value != NULL;
  }
  case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE: *(bool *)d = fe_var_update; fe_var_update = 0; return true;
  case RETRO_ENVIRONMENT_GET_CAN_DUPE: *(bool *)d = true; return true;
  case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION: *(unsigned *)d = 0; return true;
  case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO: return true;
  default: return false;
  }
}
static void fe_video(const void *d, unsigned w, unsigned h, size_t pitch) {
  if (!d) return;
  if (w > 240) w = 240; if (h > 160) h = 160;
  fb_w = w; fb_h = h;
#ifdef SMA_CTR
#ifdef __3DS__
  if (fe_async) return;                 /* the drawing core copies it out itself: see fe_finish */
#endif
  if (fb_out) { for (unsigned y = 0; y < h; y++) memcpy(fb_out + y * fb_stride, (const uint8_t *)d + y * pitch, w * 2); fb_new = 1; return; }
#endif
  for (unsigned y = 0; y < h; y++) memcpy(fb + y * w, (const uint8_t *)d + y * pitch, w * 2);
  fb_new = 1;
}
static size_t fe_audio_batch(const int16_t *d, size_t frames) {
  int n = (int)frames * 2;
  if (alen + n > (int)(sizeof abuf / 2)) n = (int)(sizeof abuf / 2) - alen;
  if (n > 0) { memcpy(abuf + alen, d, n * 2); alen += n; }
  return frames;
}
static void fe_audio(int16_t l, int16_t r) { int16_t s[2] = {l, r}; fe_audio_batch(s, 1); }
static void fe_poll(void) {}
static int16_t fe_input(unsigned port, unsigned dev, unsigned idx, unsigned id) {
  if (port || dev != RETRO_DEVICE_JOYPAD) return 0;
  if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return pad;
  return (pad >> id) & 1;
}

void gba_set_overclock(int on) { gbx_overclock = on ? 1 : 0; }
void gba_set_color_correction(int on) { fe_cc = on; fe_var_update = 1; }
void gba_set_frame_blend(int on) { fe_blend = on; fe_var_update = 1; }
unsigned gba_lag_frames(void) { return lag_frames; }
/* The next frame isn't drawn (the 3DS's FRAME SKIP): the scanlines aren't rendered, everything else runs. */
void gba_skip_next_render(void) { if (loaded) ((struct GBA *)core->board)->video.frameskipCounter = 1; }
/* A layer left out of the picture (0-3 BG0-BG3, 4 sprites). The game doesn't know. */
void gba_enable_layer(int id, int on) { if (loaded) core->enableVideoLayer(core, (size_t)id, on != 0); }

void gba_set_savedir(const char *save) {
  snprintf(fe_savedir, sizeof fe_savedir, "%s", save);
  snprintf(fe_savepath, sizeof fe_savepath, "%s/game.sav", fe_savedir);
}
int gba_init(const char *sys, const char *save) {
  snprintf(fe_sysdir, sizeof fe_sysdir, "%s", sys); snprintf(fe_savedir, sizeof fe_savedir, "%s", save);
  snprintf(fe_savepath, sizeof fe_savepath, "%s/game.sav", fe_savedir);
  retro_set_environment(fe_env);
  retro_set_video_refresh(fe_video);
  retro_set_audio_sample(fe_audio);
  retro_set_audio_sample_batch(fe_audio_batch);
  retro_set_input_poll(fe_poll);
  retro_set_input_state(fe_input);
  retro_init();
  return 0;
}
static void save_load(void) {
  uint8_t *s = retro_get_memory_data(RETRO_MEMORY_SAVE_RAM); size_t n = retro_get_memory_size(RETRO_MEMORY_SAVE_RAM);
  if (!s || !n) return;
  FILE *f = fopen(fe_savepath, "rb");
  if (f) { fread(s, 1, n, f); fclose(f); }
  free(last_save); last_save = malloc(n); memcpy(last_save, s, n); last_save_n = n;
}
int gba_save_flush(void) {
  if (!loaded) return 0;
  uint8_t *s = retro_get_memory_data(RETRO_MEMORY_SAVE_RAM); size_t n = retro_get_memory_size(RETRO_MEMORY_SAVE_RAM);
  if (!s || !n) return 0;
  if (last_save && last_save_n == n && !memcmp(last_save, s, n)) return 0;
  char tmp[640]; snprintf(tmp, sizeof tmp, "%s.tmp", fe_savepath);
  FILE *f = fopen(tmp, "wb"); if (!f) return -1;
  fwrite(s, 1, n, f); fclose(f);
#ifdef SMA_CTR
  remove(fe_savepath);        /* the 3DS's SD card won't rename over a file that exists */
#endif
  rename(tmp, fe_savepath);
  free(last_save); last_save = malloc(n); memcpy(last_save, s, n); last_save_n = n;
  return 1;
}
int gba_load_mem(const void *buf, size_t n, const char *path) {
  struct retro_game_info gi = { path, buf, n, NULL };
  if (loaded) { gba_save_flush(); retro_unload_game(); }
  loaded = retro_load_game(&gi);     /* mGBA copies the ROM */
#ifdef SMA_CTR
  /* mGBA's threaded video: the renderer on another core, fed from a queue. Read at the core's first reset, inside the first retro_run. */
  if (loaded && fe_threaded) mCoreConfigSetDefaultIntValue(&core->config, "threadedVideo", 1);
#endif
  if (loaded) { retro_set_controller_port_device(0, RETRO_DEVICE_JOYPAD); save_load(); }
  lag_frames = 0;
  sma_track_clear();
  return loaded ? 0 : -3;
}
int gba_load(const char *path) {
  FILE *f = fopen(path, "rb"); if (!f) return -1;
  fseek(f, 0, SEEK_END); long n = ftell(f); fseek(f, 0, SEEK_SET);
  void *buf = malloc(n);
  if (fread(buf, 1, n, f) != (size_t)n) { fclose(f); free(buf); return -2; }
  fclose(f);
  int r = gba_load_mem(buf, (size_t)n, path);
  free(buf);
  return r;
}
void gba_unload(void) { if (loaded) { gba_save_flush(); retro_unload_game(); } loaded = 0; }
void gba_reset(void) { if (loaded) retro_reset(); sma_track_clear(); }
void gba_set_pad(unsigned bits) { pad = bits; }
void gba_run(void) {
  if (!loaded) return;
#ifdef SMA_CTR
  /* The game's main loop spins on the vblank flag (03001178 bit 0) from 08001CDE, reading nothing else and never halting, which is half
     of a frame's work. mGBA halts until the next interrupt when the CPU keeps branching to its idle loop address. Set here, not in
     mGBA's table of known games, so the Android build's emulation stays as it is. */
  ((struct GBA *)core->board)->idleLoop = 0x08001CDE;
#ifdef __3DS__
  if (core->videoLogger) {
    struct mVideoLogger *vl = core->videoLogger;
    struct GBAVideoProxyRenderer *px = (struct GBAVideoProxyRenderer *)((struct GBA *)core->board)->video.renderer;
    if (vl->wait != fe_timed_wait) { fe_real_wait = vl->wait; vl->wait = fe_timed_wait; }
    if (px->backend->finishFrame != fe_finish) { fe_real_finish = px->backend->finishFrame; px->backend->finishFrame = fe_finish; }
    fe_async = fe_lin[0] && !fe_cc && !fe_blend;
    vl->waitOnFlush = !fe_async;                    /* with no copy on the other core, the picture must be whole when retro_run hands it over */
  } else fe_async = 0;
#endif
#endif
  unsigned w0 = gbx_vblank_waits;
  retro_run();
  if (gbx_vblank_waits == w0) lag_frames++;
#ifdef __3DS__
  if (fe_async) gba_nudge();
#endif
  sma_track();
}
const uint16_t *gba_frame(int *w, int *h, int *fresh) {
#ifdef SMA_CTR
#ifdef __3DS__
  if (fe_async) { *w = 256; *h = 160; *fresh = 1; return fe_lin[fe_s]; }
#endif
  if (fb_out) { *w = fb_stride; *h = fb_h; *fresh = fb_new; return fb_out; }   /* *w is the stride here */
#endif
  *w = fb_w; *h = fb_h; *fresh = fb_new; fb_new = 0; return fb;
}
int gba_audio(int16_t *out, int max) { int n = alen < max ? alen : max; memcpy(out, abuf, n * 2);
  memmove(abuf, abuf + n, (alen - n) * 2); alen -= n; return n; }
double gba_fps(void) { struct retro_system_av_info av; retro_get_system_av_info(&av); return av.timing.fps; }
double gba_rate(void) { struct retro_system_av_info av; retro_get_system_av_info(&av); return av.timing.sample_rate; }

static uint8_t *region(uint32_t a, uint32_t *mask) {
  if (!loaded) return NULL;
  struct GBA *g = core->board;
  switch (a >> 24) {
  case 0x02: *mask = 0x3FFFF; return (uint8_t *)g->memory.wram;
  case 0x03: *mask = 0x7FFF;  return (uint8_t *)g->memory.iwram;
  case 0x04: if ((a & 0xFFFFFF) >= 0x400) return NULL; *mask = 0x3FF; return (uint8_t *)g->memory.io;
  case 0x05: *mask = 0x3FF;   return (uint8_t *)g->video.palette;
  case 0x06: { uint32_t o = a & 0x1FFFF; if (o >= 0x18000) return NULL; *mask = 0x1FFFF; return (uint8_t *)g->video.vram; }
  case 0x07: *mask = 0x3FF;   return (uint8_t *)g->video.oam.raw;
  case 0x08: case 0x09: { uint32_t o = a & 0x1FFFFFF; if (o >= g->memory.romSize) return NULL; *mask = 0x1FFFFFF; return (uint8_t *)g->memory.rom; }
  default: return NULL;
  }
}
int gba_peek(uint32_t a) { uint32_t m; uint8_t *p = region(a, &m); return p ? p[a & m] : 0; }
void gba_read(uint32_t a, uint8_t *out, size_t n) {
  uint32_t m; uint8_t *p = region(a, &m);
  if (!p) { memset(out, 0, n); return; }
  uint32_t o = a & m;
  if (o + n <= m + 1) { memcpy(out, p + o, n); return; }
  for (size_t i = 0; i < n; i++) out[i] = gba_peek(a + i);
}
void gba_poke(uint32_t a, unsigned v) {
  uint32_t m; uint8_t *p = region(a, &m);
  if (p && (a >> 24) >= 2 && (a >> 24) <= 3) p[a & m] = v;
}

/* ---- cheats: held effects, applied once per frame after the emulated frame (unit layouts as read by the page; EU addresses) ---- */
static uint32_t cheat_mask;
void gba_set_cheats(uint32_t m) { cheat_mask = m; }
#define CH_PLAY 0x0202BCF0u
#define CH_BLUE 0x0202BE4Cu
#define CH_RED  0x0202CFBCu
#define CH_GREEN 0x0202DDCCu
#define CH_UNIT 0x48u
#define CH_ITEM 0x08F05DACu
static int ch_unit_ok(const uint8_t *u) {               /* character and class pointers into ROM, max HP set, alive */
  uint32_t pc = u[0] | u[1] << 8 | u[2] << 16 | (uint32_t)u[3] << 24, pk = u[4] | u[5] << 8 | u[6] << 16 | (uint32_t)u[7] << 24;
  return (pc >> 24) == 8 && (pk >> 24) == 8 && (int8_t)u[18] > 0 && (int8_t)u[19] > 0 && !(u[12] & 0xC);
}
void gba_cheat_frame(void) {
  if (!cheat_mask || !loaded) return;
  struct GBA *g = core->board; uint8_t *w = (uint8_t *)g->memory.wram; const uint8_t *rom = (const uint8_t *)g->memory.rom;
  if (cheat_mask & 1) {                                  /* GOD MODE: player and ally units stay at full HP */
    for (int f = 0; f < 2; f++) { uint32_t base = f ? CH_GREEN : CH_BLUE; int n = f ? 20 : 62;
      for (int i = 0; i < n; i++) { uint8_t *u = w + ((base - 0x02000000u) + i * CH_UNIT); if (ch_unit_ok(u) && u[19] < u[18]) u[19] = u[18]; } }
  }
  for (int i = 0; i < 62; i++) {
    uint8_t *u = w + ((CH_BLUE - 0x02000000u) + i * CH_UNIT); if (!ch_unit_ok(u)) continue;
    if (cheat_mask & 2) {                                /* INFINITE DURABILITY: keep every used weapon/item at its max uses */
      for (int k = 0; k < 5; k++) { int id = u[30 + 2 * k], uses = u[31 + 2 * k]; if (!id || !uses) continue;
        uint32_t off = (CH_ITEM - 0x08000000u) + 0x24u * id + 0x14; if (off >= g->memory.romSize) continue;
        int mx = rom[off]; if (mx && uses < mx) u[31 + 2 * k] = (uint8_t)mx; }
    }
    if (cheat_mask & 4) u[12] &= (uint8_t)~0x42;         /* UNLIMITED ACTIONS: clear "waited" and "has moved" so the unit can be selected again */
  }
  if (cheat_mask & 8)                                    /* ENEMIES AT 1 HP */
    for (int i = 0; i < 50; i++) { uint8_t *u = w + ((CH_RED - 0x02000000u) + i * CH_UNIT); if (ch_unit_ok(u) && u[19] > 1) u[19] = 1; }
  if (cheat_mask & 16) {                                 /* INFINITE GOLD */
    uint8_t *gp = w + (CH_PLAY - 0x02000000u + 8); uint32_t v = gp[0] | gp[1] << 8 | gp[2] << 16 | (uint32_t)gp[3] << 24;
    if (v != 999999u) { gp[0] = 999999u & 255; gp[1] = (999999u >> 8) & 255; gp[2] = (999999u >> 16) & 255; gp[3] = 0; }
  }
}

/* Finds the portrait table (struct FaceData, 0x1C bytes each: img, chibi, pal, mouth, card pointers, then small mouth/eye numbers) by its shape:
 * the longest run of entries that look like that. Returns the ROM address of its first entry, or 0. */
static int fd_ok(const uint8_t *e, uint32_t rs) {
  uint32_t p[5]; for (int i = 0; i < 5; i++) p[i] = e[4 * i] | e[4 * i + 1] << 8 | e[4 * i + 2] << 16 | (uint32_t)e[4 * i + 3] << 24;
  #define RP(v) (((v) >> 24) == 8 && ((v) & 0x1FFFFFF) < rs)
  if (!(RP(p[0]) || (p[0] == 0 && RP(p[4])))) return 0;
  if (!(RP(p[1]) || p[1] == 0) || !(RP(p[2]) || p[2] == 0) || !(RP(p[3]) || p[3] == 0) || !(p[4] == 0 || RP(p[4]))) return 0;
  if (p[0] && !RP(p[2])) return 0;
  if (e[0x14] < 1 || e[0x14] > 5 || e[0x15] < 3 || e[0x15] > 8 || e[0x16] < 1 || e[0x16] > 5 || e[0x17] < 1 || e[0x17] > 6 || e[0x18] < 1 || e[0x18] > 8) return 0;
  return 1;
}
uint32_t gba_find_portraits(void) {
  if (!loaded) return 0;
  struct GBA *g = core->board; const uint8_t *rom = (const uint8_t *)g->memory.rom; uint32_t rs = g->memory.romSize;
  uint32_t best = 0, bestn = 0, run = 0, start = 0;
  for (uint32_t ph = 0; ph < 0x1C; ph += 4) {
    run = 0; start = 0;
    for (uint32_t o = ph; o + 0x1C <= rs; o += 0x1C) {
      if (fd_ok(rom + o, rs)) { if (!run) start = o; run++; if (run > bestn) { bestn = run; best = start; } } else run = 0;
    }
  }
  return bestn >= 40 ? (0x08000000u + best) : 0;
}

/* The portrait layout tables ("TSA": width-1, height-1 bytes, then 10x9 u16 tile numbers), standard and raised, one after the other, 0xB8 bytes each.
 * Found by shape. Returns the ROM address of the standard one, or 0. */
uint32_t gba_find_face_tsa(void) {
  if (!loaded) return 0;
  struct GBA *g = core->board; const uint8_t *rom = (const uint8_t *)g->memory.rom; uint32_t rs = g->memory.romSize;
  for (uint32_t o = 0; o + 0x170 <= rs; o += 2) {
    if (rom[o] != 9 || rom[o + 1] != 8 || rom[o + 0xB8] != 9 || rom[o + 0xB9] != 8) continue;
    int good = 0;
    for (int b = 0; b < 2; b++) for (int k = 0; k < 90; k++) { const uint8_t *q = rom + o + b * 0xB8 + 2 + 2 * k; if (((q[0] | q[1] << 8) & 0x3FF) < 0x80 && !(q[1] & 0xF0)) good++; }
    if (good >= 170) return 0x08000000u + o;
  }
  return 0;
}

/* Every place that looks like a 10x9 tile layout table (bytes 9, 8, then u16 tile numbers below 0x80, plenty of distinct ones). The page tries them
 * on real portraits and keeps the one whose tile edges line up. Writes up to max ROM addresses. */
int gba_face_tsa_list(uint32_t *out, int max) {
  if (!loaded) return 0;
  struct GBA *g = core->board; const uint8_t *rom = (const uint8_t *)g->memory.rom; uint32_t rs = g->memory.romSize; int n = 0;
  for (uint32_t o = 0; o + 0xBC <= rs && n < max; o += 2) {
    if (rom[o] != 9 || rom[o + 1] != 8) continue;
    for (int st = 2; st <= 4; st += 2) {
      int good = 0; uint32_t seen[4] = { 0, 0, 0, 0 }, dist = 0;
      for (int k = 0; k < 90; k++) { const uint8_t *q = rom + o + st + 2 * k; unsigned e = q[0] | q[1] << 8; unsigned t = e & 0x3FF;
        if (t < 0x80 && !(e & 0xF000)) { good++; if (!(seen[t >> 5] & (1u << (t & 31)))) { seen[t >> 5] |= 1u << (t & 31); dist++; } } }
      if (good >= 86 && dist >= 30) { out[n++] = 0x08000000u + o; break; }
    }
  }
  return n;
}

/* The game's letter tables: 256 pointers indexed by character code (the first 31 empty), each to a glyph (u32 next, u8 sjis, u8 width, 2 pad, then
 * 16 rows of 16 two-bit pixels). Finds them by shape: a run of valid glyph pointers for codes 0x1F-0x7E after 31 empty words. Fills in table addresses. */
static int glyph_ok(const uint8_t *rom, uint32_t rs, uint32_t p) {
  if ((p & 3) || p < 0x08000000u || p + 0x48 > 0x08000000u + rs) return 0;
  const uint8_t *q = rom + (p - 0x08000000u);
  return q[5] <= 16 && q[4] == 0;
}
/* Runs of consecutive glyph pointers (>= minlen) that mostly step by one glyph (0x48 bytes). Returns the count; fills start address and length. */
static int glyph_runs(uint32_t *st, int *len, int max, int minlen) {
  struct GBA *g = core->board; const uint8_t *rom = (const uint8_t *)g->memory.rom; uint32_t rs = g->memory.romSize; int n = 0;
  for (uint32_t o = 0; o + 4 <= rs && n < max;) {
    uint32_t w = *(const uint32_t *)(rom + o);
    if (!glyph_ok(rom, rs, w)) { o += 4; continue; }
    uint32_t e = o; int cnt = 0, step = 0;
    while (e + 4 <= rs) { uint32_t v = *(const uint32_t *)(rom + e); if (!glyph_ok(rom, rs, v)) break; if (cnt && v - *(const uint32_t *)(rom + e - 4) == 0x48) step++; cnt++; e += 4; }
    if (cnt >= minlen && step * 10 >= (cnt - 1) * 7) { st[n] = 0x08000000u + o; len[n] = cnt; n++; }
    o = e + 4;
  }
  return n;
}
/* The run starts at code 31 (an empty zero-width glyph) or at 0x20 (the space); the table is 256 words from code 0. */
int gba_font_tables(uint32_t *out, int max) {
  if (!loaded) return 0;
  uint32_t st[16]; int len[16]; int n = glyph_runs(st, len, 16, 60), m = 0;
  struct GBA *g = core->board; const uint8_t *rom = (const uint8_t *)g->memory.rom;
  for (int i = 0; i < n && m < max; i++) {
    uint32_t p = *(const uint32_t *)(rom + (st[i] - 0x08000000u)); const uint8_t *q = rom + (p - 0x08000000u);
    int idx = q[5] == 0 ? 31 : 32;
    if (st[i] - 0x08000000u < (uint32_t)idx * 4) continue;
    out[m++] = st[i] - (uint32_t)idx * 4;
  }
  return m;
}
/* For the debug screen when nothing is found: the biggest runs of glyph-like pointers, loosely. */
int gba_font_probe(char *out, int cap) {
  if (!loaded) return snprintf(out, cap, "core not loaded");
  uint32_t st[16]; int len[16]; int n = glyph_runs(st, len, 16, 20), o = 0;
  o += snprintf(out + o, cap - o, "%d runs of 20+:", n);
  for (int i = 0; i < n && o < cap - 30; i++) o += snprintf(out + o, cap - o, " %x(%d)", (unsigned)st[i], len[i]);
  return o;
}
/* One table as hex: for each non-empty code, 1 byte code, 1 byte width, 64 bytes of rows. */
int gba_font_dump(uint32_t table, char *out, int cap) {
  if (!loaded || table < 0x08000000u) return 0;
  struct GBA *g = core->board; const uint8_t *rom = (const uint8_t *)g->memory.rom; uint32_t rs = g->memory.romSize; int o = 0;
  uint32_t t = table - 0x08000000u; if (t + 1024 > rs) return 0;
  const uint32_t *w = (const uint32_t *)(rom + t);
  for (int i = 0; i < 256; i++) {
    if (!glyph_ok(rom, rs, w[i])) continue;
    if (o + 132 + 1 > cap) break;
    const uint8_t *q = rom + (w[i] - 0x08000000u); static const char H[] = "0123456789abcdef";
    out[o++] = H[i >> 4]; out[o++] = H[i & 15]; out[o++] = H[q[5] >> 4]; out[o++] = H[q[5] & 15];
    for (int k = 0; k < 64; k++) { out[o++] = H[q[8 + k] >> 4]; out[o++] = H[q[8 + k] & 15]; }
  }
  out[o] = 0; return o;
}
size_t gba_state_size(void) { return loaded ? retro_serialize_size() : 0; }
int gba_state_save(void *buf, size_t n) { return loaded && retro_serialize(buf, n); }
int gba_state_load(const void *buf, size_t n) { sma_track_reset(); return loaded && retro_unserialize(buf, n); }

/* ---- m4a (the game's music engine): find its SoundInfo ("Smsh" ident at offset 0) and walk the music player chain ----
 * SoundInfo: +6 maxChans, +36 musicPlayerHead. MusicPlayerInfo: +30 tempoU (256 = normal), +52 ident, +60 musicPlayerNext. */
static uint32_t rd32(uint32_t a) { uint8_t b[4]; gba_read(a, b, 4); return b[0] | b[1] << 8 | b[2] << 16 | (uint32_t)b[3] << 24; }
static int is_smsh(uint32_t w) { return w == 0x68736D53 || w == 0x68736D54; }
static uint32_t snd_at;
static int si_valid(uint32_t a) {
  if (!is_smsh(rd32(a))) return 0;
  int mc = gba_peek(a + 6); if (mc == 0 || mc > 12) return 0;
  uint32_t h = rd32(a + 36); return (h >> 24) == 3 || (h >> 24) == 2;
}
static int si_find(void) {
  if (snd_at && si_valid(snd_at)) return 1;
  snd_at = 0;
  static uint8_t m[0x8000]; gba_read(0x03000000, m, sizeof m);
  for (uint32_t i = 0; i + 4 <= sizeof m; i += 4) {
    uint32_t w = m[i] | m[i + 1] << 8 | m[i + 2] << 16 | (uint32_t)m[i + 3] << 24;
    if (w == 0x68736D53 && si_valid(0x03000000 + i)) { snd_at = 0x03000000 + i; return 1; }
  }
  return 0;
}
/* u > 0: write tempoU = u to every music player. Always returns how many players were found (0 = engine not found); info gets a summary. */
int gba_music_tempo(int u, char *info, size_t cap) {
  if (info && cap) info[0] = 0;
  if (!loaded || !si_find()) return 0;
  int n = 0; uint32_t mp = rd32(snd_at + 36); size_t o = 0;
  if (info && cap) o += snprintf(info, cap, "SoundInfo %08X, tempoU/tempoI:", snd_at);
  while (n < 16 && ((mp >> 24) == 3 || (mp >> 24) == 2) && is_smsh(rd32(mp + 52))) {
    if (u > 0) {                                   /* tempoU is only read when a tempo is set, so refresh tempoI (+32) = tempoD (+28) * tempoU / 256 too */
      int d = gba_peek(mp + 28) | gba_peek(mp + 29) << 8, ti = (d * u + 128) >> 8;
      gba_poke(mp + 30, u & 0xFF); gba_poke(mp + 31, (u >> 8) & 0xFF);
      gba_poke(mp + 32, ti & 0xFF); gba_poke(mp + 33, (ti >> 8) & 0xFF);
    }
    if (info && cap && o + 24 < cap) o += snprintf(info + o, cap - o, " %d/%d", gba_peek(mp + 30) | gba_peek(mp + 31) << 8, gba_peek(mp + 32) | gba_peek(mp + 33) << 8);
    n++; mp = rd32(mp + 60);
  }
  return n;
}
