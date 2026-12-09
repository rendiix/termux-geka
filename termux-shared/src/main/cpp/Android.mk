LOCAL_PATH:= $(call my-dir)
include $(CLEAR_VARS)
LOCAL_LDLIBS := -llog
LOCAL_CPPFLAGS := -Os -fno-exceptions -fno-rtti -ffunction-sections -fdata-sections -fvisibility=hidden
LOCAL_LDFLAGS := -Wl,--gc-sections -Wl,-z,max-page-size=16384
LOCAL_MODULE := local-socket
LOCAL_SRC_FILES := local-socket.cpp
include $(BUILD_SHARED_LIBRARY)
