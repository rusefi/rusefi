MODULES_INC += $(PROJECT_DIR)/controllers/modules/vvl_controller

MODULE_VVL_CONTROLLER ?= yes
ifeq ($(MODULE_VVL_CONTROLLER),yes)
MODULES_CPPSRC += $(PROJECT_DIR)/controllers/modules/vvl_controller/vvl_controller.cpp
MODULES_INCLUDE += \#include "vvl_controller.h"\n
MODULES_LIST += VvlController,
DDEFS += -DMODULE_VVL_CONTROLLER=TRUE
else
DDEFS += -DMODULE_VVL_CONTROLLER=FALSE
endif
