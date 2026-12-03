@ A tiny GBA program for tests/native_test.c: mode 3, paints the screen blue, then every vblank bumps a counter at 0202BCFE
@ (where Fire Emblem keeps part of gPlaySt) and copies KEYINPUT to 03000000. No game data.
.arm
.global _start
_start:  b main
.space 188
main:
  ldr r0, =0x04000000
  ldr r1, =0x0403
  str r1, [r0]
  ldr r2, =0x06000000
  ldr r3, =0x7C00
  ldr r4, =38400
fill:
  strh r3, [r2], #2
  subs r4, r4, #1
  bne fill
  ldr r5, =0x0202BCFE
  ldr r8, =0x03000000
  mov r6, #0
frame:
  ldrh r7, [r0, #6]
  cmp r7, #160
  bne frame
  add r6, r6, #1
  strb r6, [r5]
  ldr r9, =0x04000130
  ldrh r9, [r9]
  strh r9, [r8]
wait:
  ldrh r7, [r0, #6]
  cmp r7, #160
  beq wait
  b frame
.ltorg
