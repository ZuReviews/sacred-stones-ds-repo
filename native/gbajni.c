/* gbajni.c - JNI bridge for Sacred Stones DS (com.zureviews.sslink.Native). After Super Mario Advance Dual's gbajni.c by Jack
 * (GPL-2.0-or-later): the Mario tracker and first-start capture are gone. */
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <android/log.h>
#include "gbacore.h"

#define J(name) Java_com_zureviews_sslink_Native_##name
#define EXPORT __attribute__((visibility("default")))

void gba_log(const char *m) { __android_log_write(ANDROID_LOG_INFO, "SSLink", m); }

static int16_t abuf[16384];
void ra_frame(void);

EXPORT jint J(init)(JNIEnv *e, jclass c, jstring sys, jstring save) {
  const char *a = (*e)->GetStringUTFChars(e, sys, 0), *b = (*e)->GetStringUTFChars(e, save, 0);
  int r = gba_init(a, b);
  (*e)->ReleaseStringUTFChars(e, sys, a); (*e)->ReleaseStringUTFChars(e, save, b);
  return r;
}
EXPORT jint J(load)(JNIEnv *e, jclass c, jstring path) {
  const char *p = (*e)->GetStringUTFChars(e, path, 0); int r = gba_load(p);
  (*e)->ReleaseStringUTFChars(e, path, p); return r;
}
EXPORT void J(unload)(JNIEnv *e, jclass c) { gba_unload(); }
EXPORT void J(reset)(JNIEnv *e, jclass c) { gba_reset(); }
EXPORT jdouble J(fps)(JNIEnv *e, jclass c) { return gba_fps(); }
EXPORT jdouble J(rate)(JNIEnv *e, jclass c) { return gba_rate(); }
EXPORT void J(setColorCorrection)(JNIEnv *e, jclass c, jboolean on) { gba_set_color_correction(on); }
EXPORT jint J(saveFlush)(JNIEnv *e, jclass c) { return gba_save_flush(); }
/* Runs one frame with the given pad bits. Copies the picture into dst (direct buffer, RGB565).
 * Returns (w << 16 | h) when a new picture was produced, else 0. */
EXPORT jint J(runFrame)(JNIEnv *e, jclass c, jint pad, jobject dst) {
  gba_set_pad((unsigned)pad);
  gba_run();
  gba_cheat_frame();
  ra_frame();
  int w, h, fresh; const uint16_t *fb = gba_frame(&w, &h, &fresh);
  if (!fresh || !dst) return 0;
  void *d = (*e)->GetDirectBufferAddress(e, dst); jlong cap = (*e)->GetDirectBufferCapacity(e, dst);
  if (!d || cap < (jlong)w * h * 2) return 0;
  memcpy(d, fb, (size_t)w * h * 2);
  return (w << 16) | h;
}
EXPORT jint J(audio)(JNIEnv *e, jclass c, jshortArray out) {
  int max = (*e)->GetArrayLength(e, out); if (max > 16384) max = 16384;
  int n = gba_audio(abuf, max);
  if (n > 0) (*e)->SetShortArrayRegion(e, out, 0, n, abuf);
  return n;
}
EXPORT jint J(portraits)(JNIEnv *e, jclass c) { return (jint)gba_find_portraits(); }
EXPORT jint J(faceTsa)(JNIEnv *e, jclass c) { return (jint)gba_find_face_tsa(); }
EXPORT jstring J(faceTsaList)(JNIEnv *e, jclass c) {
  uint32_t a[160]; int n = gba_face_tsa_list(a, 160); static char b[160 * 10]; int o = 0;
  for (int i = 0; i < n; i++) o += snprintf(b + o, sizeof b - o, "%s%x", i ? "," : "", (unsigned)a[i]);
  b[o] = 0; return (*e)->NewStringUTF(e, b);
}
EXPORT jstring J(fontTables)(JNIEnv *e, jclass c) {
  uint32_t a[8]; int n = gba_font_tables(a, 8); char b[96]; int o = 0;
  for (int i = 0; i < n; i++) o += snprintf(b + o, sizeof b - o, "%s%x", i ? "," : "", (unsigned)a[i]);
  b[o] = 0; return (*e)->NewStringUTF(e, b);
}
EXPORT jstring J(fontProbe)(JNIEnv *e, jclass c) { char b[300]; gba_font_probe(b, sizeof b); return (*e)->NewStringUTF(e, b); }
EXPORT jstring J(fontDump)(JNIEnv *e, jclass c, jint t) {
  static char b[256 * 132 + 8]; gba_font_dump((uint32_t)t, b, sizeof b - 1); return (*e)->NewStringUTF(e, b);
}
EXPORT void J(setCheats)(JNIEnv *e, jclass c, jint m) { gba_set_cheats((uint32_t)m); }
/* Writes hex bytes at a GBA RAM address (EWRAM/IWRAM only). */
EXPORT void J(poke)(JNIEnv *e, jclass c, jint a, jstring hex) {
  const char *s = (*e)->GetStringUTFChars(e, hex, 0); uint32_t ad = (uint32_t)a;
  for (int i = 0; s[i] && s[i + 1]; i += 2) { char t[3] = { s[i], s[i + 1], 0 }; gba_poke(ad++, (unsigned)strtoul(t, NULL, 16)); }
  (*e)->ReleaseStringUTFChars(e, hex, s);
}
EXPORT jint J(peek)(JNIEnv *e, jclass c, jint a) { return gba_peek((uint32_t)a); }
/* Reads memory ranges "addr:len,addr:len" (hex GBA address, decimal len) and returns them as one hex string. */
#define MEM_MAX 0x30000
EXPORT jstring J(mem)(JNIEnv *e, jclass c, jstring spec) {
  const char *s = (*e)->GetStringUTFChars(e, spec, 0);
  static char out[MEM_MAX * 2 + 8]; static uint8_t tmp[MEM_MAX]; int o = 0; const char *p = s;
  static const char hx[] = "0123456789abcdef";
  while (*p) {
    char *end; uint32_t a = strtoul(p, &end, 16); unsigned n = 1;
    if (*end == ':') n = strtoul(end + 1, &end, 10);
    if (n > (unsigned)(MEM_MAX - o / 2)) n = MEM_MAX - o / 2;
    gba_read(a, tmp, n);
    for (unsigned i = 0; i < n; i++) { out[o++] = hx[tmp[i] >> 4]; out[o++] = hx[tmp[i] & 15]; }
    p = *end ? end + 1 : end;
  }
  out[o] = 0;
  (*e)->ReleaseStringUTFChars(e, spec, s);
  return (*e)->NewStringUTF(e, out);
}
EXPORT void J(read)(JNIEnv *e, jclass c, jint a, jbyteArray out, jint off, jint n) {
  jbyte *b = (*e)->GetByteArrayElements(e, out, 0);
  gba_read((uint32_t)a, (uint8_t *)b + off, (size_t)n);
  (*e)->ReleaseByteArrayElements(e, out, b, 0);
}
EXPORT jint J(stateSave)(JNIEnv *e, jclass c, jstring path) {
  size_t n = gba_state_size(); if (!n) return -1;
  void *buf = malloc(n); int ok = gba_state_save(buf, n);
  const char *p = (*e)->GetStringUTFChars(e, path, 0);
  FILE *f = ok ? fopen(p, "wb") : NULL; int r = -2;
  if (f) { r = fwrite(buf, 1, n, f) == n ? 0 : -3; fclose(f); }
  (*e)->ReleaseStringUTFChars(e, path, p); free(buf); return r;
}
EXPORT jint J(stateLoad)(JNIEnv *e, jclass c, jstring path) {
  const char *p = (*e)->GetStringUTFChars(e, path, 0);
  FILE *f = fopen(p, "rb"); (*e)->ReleaseStringUTFChars(e, path, p);
  if (!f) return -1;
  fseek(f, 0, SEEK_END); long n = ftell(f); fseek(f, 0, SEEK_SET);
  void *buf = malloc(n); int r = -2;
  if (fread(buf, 1, n, f) == (size_t)n) r = gba_state_load(buf, n) ? 0 : -3;
  fclose(f); free(buf); return r;
}

/* music engine tempo (see gba_music_tempo): u > 0 sets, 0 just probes. Returns the number of players found. */
EXPORT jint J(musicTempo)(JNIEnv *e, jclass c, jint u) { return gba_music_tempo(u, NULL, 0); }
EXPORT jstring J(musicProbe)(JNIEnv *e, jclass c) {
  char b[200]; int n = gba_music_tempo(0, b, sizeof b);
  if (!n) snprintf(b, sizeof b, "music engine not found");
  else { size_t l = strlen(b); snprintf(b + l, sizeof b - l, " (%d players)", n); }
  return (*e)->NewStringUTF(e, b);
}
