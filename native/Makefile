CC ?= gcc
CFLAGS := -std=c11 -O2 -Wall -Wextra -Werror -pedantic
SRC := ../src/main/c/native_math.c
HEADER := ../src/main/c/native_math.h
BUILD_DIR := build

ifeq ($(OS),Windows_NT)
	SHELL := cmd.exe
	TARGET := $(BUILD_DIR)/native_math.dll
	SHARED_FLAGS := -shared
	LDFLAGS := -lm
	MKDIR_BUILD = if not exist "$(BUILD_DIR)" mkdir "$(BUILD_DIR)"
	CLEAN_BUILD = del /Q /F "$(BUILD_DIR)\*.dll" "$(BUILD_DIR)\*.o" "$(BUILD_DIR)\*.obj" "$(BUILD_DIR)\*.lib" "$(BUILD_DIR)\*.exp" "$(BUILD_DIR)\*.pdb" 2>nul & exit /b 0
else
	UNAME_S := $(shell uname -s)
	ifeq ($(UNAME_S),Darwin)
		TARGET := $(BUILD_DIR)/libnative_math.dylib
		SHARED_FLAGS := -dynamiclib -fPIC
	else
		TARGET := $(BUILD_DIR)/libnative_math.so
		SHARED_FLAGS := -shared -fPIC
	endif
	LDFLAGS := -lm
	MKDIR_BUILD = mkdir -p "$(BUILD_DIR)"
	CLEAN_BUILD = rm -f $(BUILD_DIR)/*.dll $(BUILD_DIR)/*.so $(BUILD_DIR)/*.dylib $(BUILD_DIR)/*.o $(BUILD_DIR)/*.obj $(BUILD_DIR)/*.lib $(BUILD_DIR)/*.exp $(BUILD_DIR)/*.pdb
endif

.PHONY: all clean

all: $(TARGET)

$(TARGET): $(SRC) $(HEADER)
	@$(MKDIR_BUILD)
	$(CC) $(CFLAGS) $(SHARED_FLAGS) -I../src/main/c $(SRC) -o $(TARGET) $(LDFLAGS)

clean:
	@$(CLEAN_BUILD)
