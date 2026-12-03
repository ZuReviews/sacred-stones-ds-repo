# Builds mGBA (libretro, static) + glue for a target.
#   make TARGET=android   -> out/android/libsslink.so
#   make TARGET=host      -> out/host/test (desktop test driver, tests/native_test.c)
# MGBA = mGBA checkout (libretro/mgba @ 7a12d6d) with mgba-dual.patch applied (tools/setup_toolchain.sh does both).
# After Jack's native/Makefile (SMBA-Dual-Screen-Mods, GPL-2.0-or-later).
TARGET ?= android
ROOT := $(abspath ..)
OBJDIR := $(ROOT)/out/$(TARGET)/obj
SRCS := $(filter-out src/platform/libretro/libretro.c,$(shell cat mgba_sources.txt))
DEFS := -DCOLOR_16_BIT -DCOLOR_5_6_5 -DDISABLE_THREADING -DENABLE_DIRECTORIES -DENABLE_VFS -DENABLE_VFS_FD \
  -DHAVE_FREELOCALE -DHAVE_FUTIMENS -DHAVE_LOCALE -DHAVE_LOCALTIME_R -DHAVE_NEWLOCALE -DHAVE_PTHREAD_CREATE \
  -DHAVE_REALPATH -DHAVE_SETLOCALE -DHAVE_STRDUP -DHAVE_STRLCPY -DHAVE_STRNDUP -DHAVE_USELOCALE -DHAVE_VASPRINTF \
  -DMGBA_STANDALONE -DMINIMAL_CORE=2 -DM_CORE_GB -DM_CORE_GBA -DM_PI=3.14159265358979323846 -DUSE_PTHREADS \
  -D_GNU_SOURCE -D__LIBRETRO__ -DNDEBUG
INCS := -I$(ROOT)/native/mgba_include -I$(MGBA)/src -I$(MGBA)/include -I$(MGBA)/src/platform/libretro
ifeq ($(TARGET),android)
CC := clang --target=aarch64-linux-android23 --sysroot=$(ROOT)/out/sysroot
CFLAGS := -O2 -fPIC -ffunction-sections -fdata-sections -fvisibility=hidden -DANDROID -DHAVE_STRTOF_L
else
CC := clang
CFLAGS := -O2 -g -fPIC -DGBX_TRACE
endif
CFLAGS += $(DEFS) $(INCS) -fwrapv -std=gnu11 -Wno-everything
OBJS := $(patsubst %.c,$(OBJDIR)/%.o,$(SRCS)) $(OBJDIR)/mgba_version.o
$(OBJDIR)/mgba_version.o: mgba_version.c
	@mkdir -p $(dir $@)
	@$(CC) $(CFLAGS) -c $< -o $@
$(OBJDIR)/%.o: $(MGBA)/%.c
	@mkdir -p $(dir $@)
	@$(CC) $(CFLAGS) -c $< -o $@
$(ROOT)/out/$(TARGET)/libmgba.a: $(OBJS)
	@llvm-ar rcs $@ $^
RC := rcheevos/src
RCSRC := $(RC)/api/rc_api_common.c $(RC)/api/rc_api_info.c $(RC)/api/rc_api_runtime.c $(RC)/api/rc_api_user.c \
  $(RC)/client/rc_client.c $(RC)/client/rc_client_async.c $(RC)/client/rc_client_do_frame.c $(RC)/client/rc_client_external.c \
  $(RC)/client/rc_client_game.c $(RC)/client/rc_client_info.c $(RC)/client/rc_client_load.c $(RC)/client/rc_client_server.c \
  $(RC)/client/rc_client_user.c $(RC)/client/rc_client_raintegration.c \
  $(RC)/hash/rc_hash.c $(RC)/hash/rc_hash_rom.c $(RC)/hash/rc_hash_disc.c $(RC)/hash/rc_hash_zip.c $(RC)/hash/rc_hash_encrypted.c $(RC)/hash/rc_cdreader.c $(RC)/hash/aes.c \
  $(RC)/runtime/rc_alloc.c $(RC)/runtime/rc_condition.c $(RC)/runtime/rc_condset.c $(RC)/runtime/rc_consoleinfo.c $(RC)/runtime/rc_format.c \
  $(RC)/runtime/rc_lboard.c $(RC)/runtime/rc_memref.c $(RC)/runtime/rc_operand.c $(RC)/runtime/rc_richpresence.c $(RC)/runtime/rc_runtime.c \
  $(RC)/runtime/rc_runtime_progress.c $(RC)/runtime/rc_trigger.c $(RC)/runtime/rc_typed_value.c $(RC)/runtime/rc_value.c \
  $(RC)/util/md5.c $(RC)/util/rc_compat.c $(RC)/util/rc_util.c $(RC)/util/rc_version.c
RCFLAGS := -DRC_CLIENT_SUPPORTS_HASH -DRC_NO_THREADS -DRC_HASH_NO_DISC -DRC_HASH_NO_ENCRYPTED -Ircheevos/include -Ircheevos/src
GLUE := gbacore.c fe8stubs.c
AGLUE := ra.c $(RCSRC)
android: $(ROOT)/out/android/libmgba.a gbajni.c $(GLUE) $(AGLUE)
	$(CC) $(CFLAGS) $(RCFLAGS) -shared -nostdlib -fuse-ld=lld -Wl,--gc-sections -Wl,-soname,libsslink.so \
	  -Wl,--version-script=jni.map -Wl,-z,max-page-size=16384 -Wl,-s \
	  gbajni.c $(GLUE) $(AGLUE) $(ROOT)/out/android/libmgba.a -L$(ROOT)/out/sysroot/usr/lib -lbuiltins -lm -llog -ldl -lc \
	  -o $(ROOT)/out/android/libsslink.so
host: $(ROOT)/out/host/libmgba.a ../tests/native_test.c $(GLUE)
	$(CC) $(CFLAGS) -I. ../tests/native_test.c $(GLUE) $(ROOT)/out/host/libmgba.a -lm -o $(ROOT)/out/host/test
