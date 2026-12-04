##############################################################################
# see readme.md
# see setup_linux_environment.sh but Windows is also totally fine
#
##############################################################################
# The most advanced open source ECU has the most advanced Makefile!
# Here we do a bit of code generation, compile custom bootloader and embedded firmware and even build user artifacts!
#
# In order for Make to know which board you are trying to build for, it needs some parameters.
# BOARD_DIR - relative to the firmware dir, will be set to config/boards/f407-discovery if left empty
# SHORT_BOARD_NAME - will be set to f407-discovery if left empty
# PROJECT_BOARD - will be set to SHORT_BOARD_NAME if left empty
#
# You can set these as environment variables like this:
# source config/boards/common_script_read_meta_env.inc config/boards/f407-discovery/meta-info.env
# source config/boards/common_script_read_meta_env.inc config/boards/subaru_eg33/meta-info-subaru_eg33_f7.env
# source config/boards/common_script_read_meta_env.inc firmware/config/boards/hellen/hellen154hyundai_f7/meta-info-hellen154hyundai_f7.env
#
# There is also a script to compile the firmware to avoid messing with your environment variables.
# ./bin/compile.sh config/boards/f407-discovery/meta-info.env
# Or to package the bundles:
# ./bin/compile.sh -b config/boards/f407-discovery/meta-info.env
# If not provided with a path to a meta-info file, compile.sh will let you select a target.
#
# If you wish to call make directly, here are the available commands:
#
# make docs-enums	Generate docs and enums
# make config			Generate docs, enums, and configs
# make						Generate docs, enums, configs, and build firmware
# make bundle			Generate docs, enums, configs, build bootloader, build firmware, and package full bundle
# make autoupdate	Generate docs, enums, configs, build bootloader, build firmware, and package autoupdate bundle
# make bundles		Generate docs, enums, configs, build bootloader, build firmware, and package both full and autoupdate bundles
# make bootloader Generate docs, enums, configs, and build bootloader
# make ../simulator/build/rusefi_simulator.exe build Windows simulator (even if invoked on Linux)
# bin/compile.sh config/boards/f407-discovery/meta-info.env ../simulator/build/rusefi_simulator.linux build Linux simulator
# make ../simulator/build/rusefi_simulator.both build _both_ Windows and Linux simulator (do we need that? shall we drop that?)
#

CHIBIOS = ChibiOS
RULESPATH = $(CHIBIOS)/os/common/startup/ARMCMx/compilers/GCC/mk
RULESFILE = $(RULESPATH)/rules.mk

ifneq ("$(wildcard $(../.git))","")
$(error "../.git not found. We expect source code to be cloned not downloaded as zip file.")
endif

# Define project name here
PROJECT = rusefi
PROJECT_DIR = .

# Configure precompiled header
PCH_DIR = $(PROJECT_DIR)/pch
PCHSRC = $(PCH_DIR)/pch.h

# Imported source files and paths
CHIBIOS_CONTRIB = ChibiOS-Contrib

SUBMODULES = $(CHIBIOS) $(CHIBIOS_CONTRIB) libfirmware

ifneq ($(filter 1,$(foreach d,$(SUBMODULES),$(if $(wildcard $(d)/*),,1))),)
$(info Submodule not found. Chibios: Invoking "git submodule update --init")
DISCARD := $(shell git submodule update --init)
$(info Invoked "git submodule update --init")
endif

include $(PROJECT_DIR)/common_libfirmware.mk

include rusefi.mk

ifeq ($(DEBUG_LEVEL_OPT),)
  # Default to a release build - but leave in debug info.  It doesn't change the hex/bin output.
  DEBUG_LEVEL_OPT = -Os -ggdb -g
  # Comment the above and uncomment the line below if you want to debug the firmware (it's difficult-to-impossible
  # to debug firmware with optimization enabled).
  # DEBUG_LEVEL_OPT = -O0 -ggdb -g
  # without optimization many configurations do not fit into flash. Compiling without Lua is one of the way to get a debug image
  # DEBUG_LEVEL_OPT += -DEFI_LUA=FALSE
endif

# Compiler options here.
# yes we have two kinds of EXTRA_*PARAMS so that we can define those in two different places independently
#
# GCC reads -fno-inline-functions as "do not inline functions that are not
# declared inline". clang reads the same flag as "inline nothing except
# always_inline", which turns every trivial getter and constructor into a call;
# -finline-hint-functions is clang's spelling of the GCC behaviour. USE_OPT also
# feeds the GCC assembler and link steps of a clang build, which reject that
# spelling, so it is added to the clang command (CC/CPPC) further down instead.
ifeq ($(USE_CLANG),yes)
  RUSEFI_INLINE_OPT =
  CLANG_INLINE_OPT = -finline-hint-functions
else
  RUSEFI_INLINE_OPT = -fno-inline-functions
endif
ifeq ($(USE_OPT),)
  USE_OPT = $(EXTRA_PARAMS) $(EXTRA_2_PARAMS) $(EXTRA_3_PARAMS) $(DEBUG_LEVEL_OPT) $(RFLAGS) -fomit-frame-pointer -fsingle-precision-constant  $(RUSEFI_INLINE_OPT)
endif

# EFI_UNIT_TEST determines if we are running in a unit test (hide things from hw/sim)
# EFI_PROD_CODE determines if we are running on real hardware (hide things from tests/sim)
# EFI_SIMULATOR determines if we are running in the simulator (hide things from hw/tests)
USE_OPT += $(RUSEFI_OPT) -DEFI_UNIT_TEST=0 -DEFI_PROD_CODE=1 -DEFI_SIMULATOR=0

# signalling to libfirmware that we have criticalError() method
USE_OPT += -DWE_HAVE_CRITICAL_ERROR_METHOD

# C specific options here (added to USE_OPT).
ifeq ($(USE_COPT),)
  USE_COPT = -fgnu89-inline -std=gnu99 -Wno-error=implicit-fallthrough
endif

# C++ specific options here (added to USE_OPT).
ifeq ($(USE_CPPOPT),)
  USE_CPPOPT  = -std=c++20 -Wno-register -fno-rtti -fno-threadsafe-statics -fno-exceptions -fno-use-cxa-atexit
  # gcc-10 c++ 20 depricated uses of volatile errors
  USE_CPPOPT += -Wno-deprecated
endif

# Hellen is one of the boards which cares
USE_CPPOPT += -Wno-error=tautological-compare

# todo: move to rusefi_rules.mk? or address it in 'ChibiOS-Contrib/os/hal/src/hal_usb_msd.c'? #9203
USE_COPT += -Wno-error=unterminated-string-initialization

USE_CPPOPT += $(RUSEFI_CPPOPT)

# Enable this if you want the linker to remove unused code and data
ifeq ($(USE_LINK_GC),)
  USE_LINK_GC = yes
endif

# Linker extra options here.
ifeq ($(USE_LDOPT),)
  USE_LDOPT = --print-memory-usage
endif

# Enable this if you want link time optimizations (LTO)
ifeq ($(USE_LTO),)
  # ChibiOS has not yet migrated to gcc12 syntax of '-flto' thus some weird code here
  #
  # drama: in case of 'syntax error near unexpected token' on Windows either comment out the two lines below
  # or just more your GCC into a folder without spaces in the path like 'C:\stuff\arm-gcc-12.2'
  #
  USE_LTO = no
  USE_OPT += -flto=auto
endif

ifeq ($(OS),Windows_NT)
   USE_OPT += -DIS_WINDOWS_COMPILER=1
else
   USE_OPT += -DIS_WINDOWS_COMPILER=0
endif

# If enabled, this option allows to compile the application in THUMB mode.
ifeq ($(USE_THUMB),)
  USE_THUMB = yes
endif

# Enable this if you want to see the full log while compiling.
ifeq ($(USE_VERBOSE_COMPILE),)
  USE_VERBOSE_COMPILE = no
endif

# If enabled, this option makes the build process faster by not compiling
# modules not used in the current configuration.
# without USE_SMART_BUILD all ChibiOS (including all drivers) are built. And all drivers includes get included.
ifeq ($(USE_SMART_BUILD),)
  USE_SMART_BUILD = no
endif

ifeq ($(USE_OPENBLT),)
  USE_OPENBLT = no
endif

ifeq ($(USE_FATFS),)
  USE_FATFS = yes
endif

#
# Build global options
##############################################################################

##############################################################################
# Architecture or project specific options
#

# Stack size to be allocated to the Cortex-M process stack. This stack is
# the stack used by the main() thread.
ifeq ($(USE_PROCESS_STACKSIZE),)
  USE_PROCESS_STACKSIZE = 0x0600
endif

# Stack size to the allocated to the Cortex-M main/exceptions stack. This
# stack is used for processing interrupts and exceptions.
ifeq ($(USE_EXCEPTIONS_STACKSIZE),)
  USE_EXCEPTIONS_STACKSIZE = 0x1000
endif

# use -j4 unless some value was specified
NUMJOBS=${NUMJOBS:-" -j4 "}
MAKEFLAGS += ${NUMJOBS} -r

# less disk, more RAM
# MAKEFLAGS += -pipe

#
# Architecture or project specific options
##############################################################################

##############################################################################
# Project, sources and paths
#

BOARD_DIR := ./$(BOARD_DIR)
BOARDINC = $(BOARD_DIR)
include $(BOARD_DIR)/board.mk
BOARDCPPSRC += $(BOARDS_DIR)/board_id.cpp
ifeq (,$(filter clean,$(MAKECMDGOALS)))
ifeq ($(SHORT_BOARD_NAME),)
$(error SHORT_BOARD_NAME not set, something wrong with your meta-info.env file)
endif
endif
DDEFS += -DSHORT_BOARD_NAME=$(SHORT_BOARD_NAME)

# TS-page guard flags (see [tag:ts_page_table]) are declared once in the board's
# prepend.txt - the only input the .ini generator can see. Lift them into DDEFS here
# so the firmware compiles with the same value and the .ini page table can never
# diverge from the pages the firmware actually serves (a divergence makes the firmware
# answer reads of a page the .ini still lists with out_of_range, and TunerStudio
# retries that page until it drops the connection).
# Keep this list in sync with simulator/Makefile, VariableRegistry.TS_PAGE_GUARD_FLAGS and the
# guardFlag column of TS_PAGES in TSProjectConsumer.java.
TS_PAGE_GUARD_FLAGS = EFI_LTFT_CONTROL|EFI_LUA
TS_PAGE_GUARD_DEFS := $(shell sed -nE 's/^#define[[:space:]]+($(TS_PAGE_GUARD_FLAGS))[[:space:]]+(TRUE|FALSE)[[:space:]]*$$/-D\1=\2/p' $(BOARD_DIR)/prepend.txt $(BOARD_DIR)/prepend_$(SHORT_BOARD_NAME).txt 2>/dev/null)
DDEFS += $(TS_PAGE_GUARD_DEFS)

# Include various ChibiOS mk files
# Licensing files.
include $(CHIBIOS)/os/license/license.mk

# should be after 'board.mk'
# includes ChibiOS's platform.mk for specified CPU
include rusefi_rules.mk

# Startup files.
include $(CPU_STARTUP_DIR)
# HAL-OSAL files (optional).
include $(CHIBIOS_CONTRIB)/os/hal/hal.mk
include $(CPU_PLATFORM)
include $(CHIBIOS)/os/hal/osal/rt-nil/osal.mk
# RTOS files (optional).
include $(CHIBIOS)/os/rt/rt.mk
# RT port of the CPU core; a custom platform may select another core's port
RT_PORT_MK ?= $(CHIBIOS)/os/common/ports/ARMv7-M/compilers/GCC/mk/port.mk
include $(RT_PORT_MK)
# EX files (optional).
ifeq ($(EFI_ONBOARD_MEMS_LIS2DW12),yes)
  DDEFS += -DEFI_ONBOARD_MEMS_LIS2DW12=TRUE
  include $(CHIBIOS)/os/ex/devices/ST/lis2dw12.mk
endif
ifeq ($(EFI_ONBOARD_MEMS_LIS2DH12),yes)
  DDEFS += -DEFI_ONBOARD_MEMS_LIS2DH12=TRUE
  include $(CHIBIOS)/os/ex/devices/ST/lsm303agr.mk
endif
ifeq ($(EFI_ONBOARD_MEMS_LIS302DL),yes)
  DDEFS += -DEFI_ONBOARD_MEMS_LIS302DL=TRUE
  include $(CHIBIOS)/os/ex/devices/ST/lis302dl.mk
endif
ifeq ($(EFI_ONBOARD_MEMS_LIS3DSH),yes)
  DDEFS += -DEFI_ONBOARD_MEMS_LIS3DSH=TRUE
  include $(CHIBIOS)/os/ex/devices/ST/lis3dsh.mk
endif
include $(CHIBIOS)/os/hal/lib/streams/streams.mk
include $(CHIBIOS)/os/various/cpp_wrappers/chcpp.mk
include $(CHIBIOS)/os/hal/lib/complex/mfs/hal_mfs.mk

ifeq ($(USE_FATFS),yes)
  DDEFS += -DEFI_SUPPORT_FATFS=TRUE
  include $(CHIBIOS)/os/various/fatfs_bindings/fatfs.mk
endif

#Now include RusEFI mk files
include console/binary/tunerstudio.mk
ifeq ($(USE_FATFS),yes)
  include $(PROJECT_DIR)/ext/FatFS/fatfs.mk
endif

ifeq ($(USE_WIFI),yes)
  LWIP = yes
  include $(PROJECT_DIR)/ext/atwinc1500/atwinc1500.mk
  DDEFS += -DEFI_WIFI=1
endif

ifeq ($(EFI_ETHERNET),yes)
  LWIP = yes
  DDEFS += -DEFI_ETHERNET=TRUE
  DDEFS += -DCH_CFG_USE_DYNAMIC=TRUE
endif

ifeq ($(LWIP),yes)
  # lwip.mk already includes evtimer.c in ALLCSRC.
  include $(CHIBIOS)/os/various/lwip_bindings/lwip.mk
else
  ALLCSRC += $(CHIBIOS)/os/various/evtimer.c
endif

include $(PROJECT_DIR)/hw_layer/mass_storage/mass_storage.mk
include $(PROJECT_DIR)/common.mk
include $(PROJECT_DIR)/controllers/modules/modules.mk

ifeq ($(USE_OPENBLT),yes)
  DDEFS += -DEFI_USE_OPENBLT=TRUE
  # Reserve the start of flash for the bootloader: the linker script keys off
  # DEFINED(HAS_BOOTLOADER), which must precede --script on the ld command line.
  HAS_BOOTLOADER_DEFSYM := --defsym=HAS_BOOTLOADER=1

 ifeq ($(CPU_ARCH),ARMCMx)
  USE_OPT   += -Wl,$(HAS_BOOTLOADER_DEFSYM)
 else
  USE_LDOPT := $(USE_LDOPT),$(HAS_BOOTLOADER_DEFSYM)
 endif

endif

$(info PROJECT_BOARD: $(PROJECT_BOARD))
$(info BOARD_DIR:     $(BOARD_DIR))
$(info PROJECT_CPU:   $(PROJECT_CPU))
$(info SHORT_BOARD_NAME: $(SHORT_BOARD_NAME))
$(info CPU_HWLAYER:   $(CPU_HWLAYER))
$(info CONFDIR:       $(CONFDIR))
$(info LDSCRIPT:      $(LDSCRIPT))

# C sources that can be compiled in ARM or THUMB mode depending on the global
# setting.
# gcc_version_check.c goes first to throw error as soon as possible
CSRC =  gcc_version_check.c \
  $(ALLCSRC) \
  $(BOARDSRC) \
  $(CHIBIOS_CONTRIB)/os/various/ramdisk.c \
  $(DEV_SRC) \
  $(BOOTLOADERSRC) \
  ${HW_MASS_STORAGE_SRC_C} \
  $(HW_LAYER) \
  $(HW_LAYER_PORT) \
  $(HW_LAYER_DRIVERS_CORE) \
  $(HW_LAYER_DRIVERS) \
  $(RUSEFI_LIB_C)

ifeq ($(CPU_ARCH),ARMCMx)
  CSRC += $(PROJECT_DIR)/hw_layer/main_hardfault.c
endif

# C++ sources that can be compiled in ARM or THUMB mode depending on the global
# setting.
CPPSRC = \
  $(ALLCPPSRC) \
  $(BOARDCPPSRC) \
  $(DEV_SRC_CPP) \
  $(HW_LAYER_DRIVERS_CORE_CPP) \
  $(HW_LAYER_DRIVERS_CPP) \
  $(CONSOLE_SRC_CPP) \
  $(RUSEFI_LIB_CPP) \
  $(MODULES_CPPSRC) \
  rusefi.cpp \
  main.cpp

# C sources to be compiled in ARM mode regardless of the global setting.
# NOTE: Mixing ARM and THUMB mode enables the -mthumb-interwork compiler
#       option that results in lower performance and larger code size.
ACSRC =

# C++ sources to be compiled in ARM mode regardless of the global setting.
# NOTE: Mixing ARM and THUMB mode enables the -mthumb-interwork compiler
#       option that results in lower performance and larger code size.
ACPPSRC =

# C sources to be compiled in THUMB mode regardless of the global setting.
# NOTE: Mixing ARM and THUMB mode enables the -mthumb-interwork compiler
#       option that results in lower performance and larger code size.
TCSRC =

# C sources to be compiled in THUMB mode regardless of the global setting.
# NOTE: Mixing ARM and THUMB mode enables the -mthumb-interwork compiler
#       option that results in lower performance and larger code size.
TCPPSRC =

# List ASM source files here
ASMXSRC = $(ALLXASMSRC) \
  $(RUSEFIASM)

ifeq ($(CPU_ARCH),ARMCMx)
  ASMXSRC += $(PROJECT_DIR)/hw_layer/main_hardfault_asm.S
endif

#
# WARNING! order of variables is important here - for instance cypress own folders should go before default folders
#
INCDIR += \
  $(PCH_DIR) \
  $(BOARDINC) \
  $(ALLINC) \
  $(MODULES_INC) \
  $(TESTINC) \
  $(CHIBIOS)/os/various \
  $(RUSEFI_LIB_INC) \
  $(CONFDIR) \
  ext/FatFS \
  $(PROJECT_DIR)/hw_layer/mass_storage \
  $(HW_INC) \
  $(PROJECT_DIR)/development/hw_layer \
  development/test \
  $(CHIBIOS_CONTRIB)/os/various
# contrib/os/various must go at the end because it also contains pid.h which conflicts with our pid.h

#
# Project, sources and paths
##############################################################################

##############################################################################
# Compiler settings
#

ifeq ($(CROSS_COMPILE),)
  TRGT = arm-none-eabi-
else
  TRGT = $(CROSS_COMPILE)
endif
ifeq ($(USE_CLANG),yes)
  # Compile C and C++ with clang, plus any board-supplied CLANG_TARGET_FLAGS
  # (for example a target triple and sysroot). Assembly, linking and binutils
  # stay on the GCC toolchain.
  CC   = clang $(CLANG_TARGET_FLAGS) $(CLANG_INLINE_OPT)
  CPPC = clang++ $(CLANG_TARGET_FLAGS) $(CLANG_INLINE_OPT)
  LD   = $(TRGT)gcc
  AS   = $(TRGT)gcc -x assembler-with-cpp
  ASXC = $(TRGT)gcc
else
  CC   = $(TRGT)gcc
  CPPC = $(TRGT)g++
  # Enable loading with g++ only if you need C++ runtime support.
  # NOTE: You can use C++ even without C++ support if you are careful. C++
  #       runtime support makes code size explode.
  LD   = $(CC)
  #LD   = $(CPPC)
  AS   = $(CC) -x assembler-with-cpp
endif
CP   = $(TRGT)objcopy
AR   = $(TRGT)ar
OD   = $(TRGT)objdump
SZ   = $(TRGT)size
HEX  = $(CP) -O ihex
BIN  = $(CP) -O binary
ifneq ($(BOARD_IMAGE_SCRIPT),)
PYTHON ?= python3
# Addressed images only: a raw binary cannot preserve holes between CRC domains.
HEX = $(PYTHON) $(BOARD_IMAGE_SCRIPT) --format hex
BIN = $(PYTHON) $(BOARD_IMAGE_SCRIPT) --format bin
override OUTFILES = $(BUILDDIR)/$(PROJECT).elf $(BUILDDIR)/$(PROJECT).hex \
  $(BUILDDIR)/$(PROJECT).srec $(BUILDDIR)/$(PROJECT).dmp $(BUILDDIR)/$(PROJECT).list
endif
# for srec files see bundle.mk

# ARM-specific options here
AOPT =

# THUMB-specific options here
ifeq ($(CPU_ARCH),ARMCMx)
  TOPT = -mthumb -DTHUMB
else
  TOPT =
endif

# Define C warning options here
CWARN = -Wall -Wextra -Wstrict-prototypes

# Define C++ warning options here
CPPWARN = -Wall -Wextra

#
# Compiler settings
##############################################################################

##############################################################################
# Start of user section
#

# List all user C define here, like -D_DEBUG=1
UDEFS =

# Define ASM defines here
UADEFS =

# List all user directories here
UINCDIR =

# List the user directory to look for the libraries here
ULIBDIR =

# List all user libraries here
# a custom platform whose libc has no nano.specs sets its own ULIBS
ULIBS ?= -lm --specs=nano.specs -Wl,--sort-section=alignment

#
# End of user defines
##############################################################################

include $(RULESFILE)

$(BUILDDIR)/$(PROJECT).elf: $(LDSCRIPT_DEPS)
ifneq ($(BOARD_IMAGE_SCRIPT),)
$(BUILDDIR)/$(PROJECT).hex $(BUILDDIR)/$(PROJECT).srec: $(BOARD_IMAGE_SCRIPT)
endif

include target_sentinel.mk

# this one would include ../java_tools/java_tools.mk for gradlew for config and console and plugin jars
include rusefi_config.mk

include docs_enums.mk

# Enable precompiled header
include rusefi_pch.mk

include bundle.mk

.PHONY: CLEAN_RULE_HOOK CLEAN_PCH_HOOK CLEAN_BUNDLE_HOOK

CLEAN_RULE_HOOK: CLEAN_PCH_HOOK CLEAN_BUNDLE_HOOK

CLEAN_PCH_HOOK:

CLEAN_BUNDLE_HOOK:

POST_MAKE_ALL_RULE_HOOK: $(BUILDDIR)/$(PROJECT).elf $(GCC_MAP_READER_JAR)
	@java -jar $(GCC_MAP_READER_JAR) $(BUILDDIR)/$(PROJECT).map | grep Total
ifeq ($(CPU_ARCH),ARMCMx)
	@$(TRGT)objdump -h $(BUILDDIR)/$(PROJECT).elf | grep -w ram4
endif

VPATH     = $(patsubst ./%,%,$(SRCPATHS))
