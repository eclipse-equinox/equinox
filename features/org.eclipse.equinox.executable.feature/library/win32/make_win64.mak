#******************************************************************************
# Copyright (c) 2007, 2026 IBM Corporation and others.
#
# This program and the accompanying materials
# are made available under the terms of the Eclipse Public License 2.0
# which accompanies this distribution, and is available at 
# https://www.eclipse.org/legal/epl-2.0/
#
# SPDX-License-Identifier: EPL-2.0
# 
# Contributors:
#     IBM Corporation - initial API and implementation
#*******************************************************************************

# Makefile for creating the eclipse launcher program.

# This makefile expects the following environment variables set:
#
# PROGRAM_OUTPUT  - the filename of the output executable
# DEFAULT_OS      - the default value of the "-os" switch
# DEFAULT_OS_ARCH - the default value of the "-arch" switch
# DEFAULT_WS      - the default value of the "-ws" switch
# JAVA_HOME       - the location of the JDK for JNI includes

!include <..\make_version.mak>

!IFNDEF PROGRAM_OUTPUT
PROGRAM_OUTPUT = eclipse.exe
!ENDIF
# Separate filename from extention
PROGRAM_NAME=$(PROGRAM_OUTPUT:.exe=)
PROGRAM_LIBRARY = eclipse_$(LIB_VERSION).dll

# Define the object modules to be compiled and flags.
MAIN_OBJS = eclipseMain.obj
MAIN_CONSOLE_OBJS = eclipseMainConsole.obj
COMMON_OBJS = eclipseConfig.obj eclipseCommon.obj   eclipseWinCommon.obj
DLL_OBJS	= eclipse.obj  eclipseWin.obj  eclipseUtil.obj  eclipseJNI.obj eclipseShm.obj

LIBS   = kernel32.lib user32.lib comctl32.lib libcmt.lib \
	libvcruntime.lib libucrt.lib ole32.lib windowscodecs.lib
DLL_LIBS = kernel32.lib user32.lib comctl32.lib gdi32.lib Advapi32.lib libcmt.lib version.lib \
	libvcruntime.lib libucrt.lib ole32.lib windowscodecs.lib
# Linker flags
LFLAGS = /DYNAMICBASE /NXCOMPAT /HIGHENTROPYVA /guard:cf /NODEFAULTLIB /INCREMENTAL:NO /RELEASE /NOLOGO
RES	= $(PROGRAM_NAME).res
EXEC	= $(PROGRAM_OUTPUT)
CONSOLE = $(PROGRAM_NAME)c.exe
DLL    = $(PROGRAM_LIBRARY)
# Compiler flags
CFLAGS = -DDEFAULT_OS="\"$(DEFAULT_OS)\"" \
	-DDEFAULT_OS_ARCH="\"$(DEFAULT_OS_ARCH)\"" \
	-DDEFAULT_WS="\"$(DEFAULT_WS)\"" \
	-I.. \
	-I"$(JAVA_HOME)\include" -I"$(JAVA_HOME)\include\win32" \
	-Ox -DNDEBUG \
	-DUNICODE -D_UNICODE -DWIN64 -D_WIN64 \
	-MT -GS /guard:cf -DCOBJMACROS

all: $(EXEC) $(DLL) $(CONSOLE)

eclipseMain.obj: ../eclipseUnicode.h ../eclipseCommon.h ../eclipseMain.c 
	cl $(CFLAGS) -c ../eclipseMain.c

eclipseMainConsole.obj: ../eclipseUnicode.h ../eclipseCommon.h ../eclipseMain.c 
	cl $(CFLAGS) -c -D_WIN32_CONSOLE /Fo$@ ../eclipseMain.c

eclipseCommon.obj: ../eclipseCommon.h ../eclipseUnicode.h ../eclipseCommon.c
	cl $(CFLAGS) -c ../eclipseCommon.c

eclipse.obj: ../eclipseOS.h ../eclipseUnicode.h ../eclipse.c
	cl $(CFLAGS) -c ../eclipse.c

eclipseUtil.obj: ../eclipseUtil.h ../eclipseUnicode.h ../eclipseUtil.c
	cl $(CFLAGS) -c ../eclipseUtil.c

eclipseConfig.obj: ../eclipseConfig.h ../eclipseUnicode.h ../eclipseConfig.c
	cl $(CFLAGS) -c ../eclipseConfig.c

eclipseWin.obj: ../eclipseOS.h ../eclipseUnicode.h eclipseWin.c
	cl $(CFLAGS) -c eclipseWin.c

eclipseWinCommon.obj: ../eclipseCommon.h eclipseWinCommon.c
	cl $(CFLAGS) -c eclipseWinCommon.c

eclipseJNI.obj: ../eclipseCommon.h ../eclipseOS.h ../eclipseJNI.c
	cl $(CFLAGS) -c ../eclipseJNI.c

eclipseShm.obj: ../eclipseShm.h ../eclipseUnicode.h ../eclipseShm.c
	cl $(CFLAGS) -c ../eclipseShm.c

$(EXEC): $(MAIN_OBJS) $(COMMON_OBJS) $(RES)
	link $(LFLAGS) -subsystem:windows -entry:wmainCRTStartup \
		-out:$(PROGRAM_OUTPUT) $(MAIN_OBJS) $(COMMON_OBJS) $(RES) $(LIBS)

$(CONSOLE): $(MAIN_CONSOLE_OBJS) $(COMMON_OBJS)
	link $(LFLAGS) -subsystem:console -entry:wmainCRTStartup \
		-out:$(CONSOLE) $(MAIN_CONSOLE_OBJS) $(COMMON_OBJS) $(LIBS)

$(DLL): $(DLL_OBJS) $(COMMON_OBJS)
	link $(LFLAGS) /PDB:NONE /DLL /BASE:0x140000000 \
		-out:$(PROGRAM_LIBRARY) $(DLL_OBJS) $(COMMON_OBJS) $(DLL_LIBS)

$(RES): eclipse.rc
	rc -r -fo $@ eclipse.rc
