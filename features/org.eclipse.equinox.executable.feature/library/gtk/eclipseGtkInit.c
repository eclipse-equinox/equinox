/*******************************************************************************
 * Copyright (c) 2007, 2026 IBM Corporation and others.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at 
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 * 
 * Contributors:
 *     IBM Corporation - initial API and implementation
 *******************************************************************************/

#include "eclipseGtk.h"
#include "eclipseCommon.h"
#include <dlfcn.h>
#include <elf.h>
#include <stdio.h>
#include <string.h>
#include <stdlib.h>

struct GTK_PTRS gtk = { 1 }; /* initialize the first field "not_initialized" so we can tell when we've loaded the pointers */

static _TCHAR* minVerMsg1 = _T_ECLIPSE("Starting from the Eclipse 4.16 release, \nGTK+ versions below");
static _TCHAR* minVerMsg2 = _T_ECLIPSE("are not supported.\nGTK+ version found is");
static _TCHAR* minVerTitle = _T_ECLIPSE("Unsupported GTK+ version");
static _TCHAR* gtkInitFail = _T_ECLIPSE("Unable to initialize GTK+\n");
static _TCHAR* upgradeWarning1 = _T_ECLIPSE("\nPlease upgrade GTK+ to minimum version");
static _TCHAR* upgradeWarning2 = _T_ECLIPSE("\nor use an older version of Eclipse.\nClick OK to Exit.");
static int minGtkMajorVersion = 3;
static int minGtkMinorVersion = 22;
static int minGtkMicroVersion = 0;

static gboolean isGTK4 = 0;

/* tables to help initialize the function pointers */
/* functions from libgtk-3.so.0*/
static FN_TABLE gtkFunctions[] = {
	FN_TABLE_ENTRY(gtk_container_add, 0),
	FN_TABLE_ENTRY(gtk_dialog_run, 0),
	FN_TABLE_ENTRY(gtk_image_new_from_pixbuf, 1),
	FN_TABLE_ENTRY(gtk_picture_new_for_pixbuf, 0),
	FN_TABLE_ENTRY(gtk_init_check, 1),
	FN_TABLE_ENTRY(gtk_init_with_args, 0),
	FN_TABLE_ENTRY(gtk_message_dialog_new, 1),
	FN_TABLE_ENTRY(gtk_widget_destroy, 0),
	FN_TABLE_ENTRY(gtk_widget_destroyed, 0),
	FN_TABLE_ENTRY(gtk_widget_show_all, 0),
	FN_TABLE_ENTRY(gtk_window_new, 1),
	FN_TABLE_ENTRY(gtk_window_present, 0),
	FN_TABLE_ENTRY(gtk_window_resize, 0),
	FN_TABLE_ENTRY(gtk_window_set_child, 0),
	FN_TABLE_ENTRY(gtk_window_set_title, 1),
	FN_TABLE_ENTRY(gtk_window_set_decorated, 1),
	FN_TABLE_ENTRY(gtk_window_set_type_hint, 0),
	FN_TABLE_ENTRY(gtk_window_set_position, 0),
	FN_TABLE_ENTRY(gtk_dialog_new_with_buttons, 1),
	FN_TABLE_ENTRY(gtk_window_set_resizable, 1),
	FN_TABLE_ENTRY(gtk_window_set_default_size, 1),
	FN_TABLE_ENTRY(gtk_scrolled_window_new, 1),
	FN_TABLE_ENTRY(gtk_text_view_new, 1),
	FN_TABLE_ENTRY(gtk_text_view_get_buffer, 1),
	FN_TABLE_ENTRY(gtk_text_buffer_set_text, 1),
	FN_TABLE_ENTRY(gtk_text_view_set_editable, 1),
	FN_TABLE_ENTRY(gtk_dialog_get_content_area, 1),
	FN_TABLE_ENTRY(gtk_box_pack_start, 0),
	FN_TABLE_ENTRY(gtk_box_append, 0),
	FN_TABLE_ENTRY(gtk_scrolled_window_set_child, 0),
	FN_TABLE_ENTRY(gtk_widget_set_vexpand, 0),
	FN_TABLE_ENTRY(gtk_window_destroy, 0),
	{ NULL, NULL }
};
/* functions from libgdk-3.so.0*/
static FN_TABLE gdkFunctions[] = {
	FN_TABLE_ENTRY(gdk_screen_get_default, 0),
	FN_TABLE_ENTRY(gdk_screen_get_resolution, 0),
	{ NULL, NULL }
};
/* functions from libgio-2.0.so.0*/
static FN_TABLE gioFunctions[] = {
	FN_TABLE_ENTRY(g_dbus_proxy_new_for_bus_sync, 1),
	FN_TABLE_ENTRY(g_dbus_proxy_call_sync, 1),
	{ NULL, NULL }
};
/* functions from libglib-2.0.so.0*/
static FN_TABLE glibFunctions[] = {
	FN_TABLE_ENTRY(g_variant_builder_new, 1),
	FN_TABLE_ENTRY(g_variant_builder_add, 1),
	FN_TABLE_ENTRY(g_variant_new, 1),
	FN_TABLE_ENTRY(g_variant_builder_unref, 1),
	FN_TABLE_ENTRY(g_variant_unref, 1),
	{ NULL, NULL }
};
/* functions from libgdk_pixbuf-2.0 */
static FN_TABLE pixFunctions[] = {
	FN_TABLE_ENTRY(gdk_pixbuf_new_from_file, 1),
	FN_TABLE_ENTRY(gdk_pixbuf_get_width, 1),
	FN_TABLE_ENTRY(gdk_pixbuf_get_height, 1),
	FN_TABLE_ENTRY(gdk_pixbuf_scale_simple, 1),
	{ NULL, NULL }
};
/* functions from libgobject-2.0 */
static FN_TABLE gobjFunctions[] = {
	FN_TABLE_ENTRY(g_signal_connect_data, 1),
	FN_TABLE_ENTRY(g_main_context_iteration, 1),
	FN_TABLE_ENTRY(g_object_ref, 1),
	FN_TABLE_ENTRY(g_object_unref, 1),
	FN_TABLE_ENTRY(g_timeout_add, 1),
	FN_TABLE_ENTRY(g_error_free, 1),
	FN_TABLE_ENTRY(g_type_init, 1),
	{ NULL, NULL }
};

static int loadGtkSymbols( void * library, FN_TABLE * table) {
	int i = 0;
	void * fn;
	for (i = 0; table[i].fnName != NULL; i++) {
		fn = findSymbol(library, table[i].fnName);
		if (fn != 0) {
			*(table[i].fnPtr) = fn;
		} else {
			if (table[i].required) return -1;
		}
	}
	return 0;
}

/* Reads the ELF header of path up to and including e_machine. Returns 0 on success. */
static int readElfHeader(const char *path, unsigned char header[EI_NIDENT + 4]) {
	FILE *file = fopen(path, "rb");
	if (file == NULL) return -1;
	size_t count = fread(header, 1, EI_NIDENT + 4, file);
	fclose(file);
	if (count != EI_NIDENT + 4 || memcmp(header, ELFMAG, SELFMAG) != 0) return -1;
	return 0;
}

/* Returns whether path is a 64-bit library with the byte order and machine of the ELF header self. */
static int isCompatible(const char *path, const unsigned char *self) {
	unsigned char header[EI_NIDENT + 4];
	if (readElfHeader(path, header) != 0) return 0;
	/* e_type (2 bytes) follows e_ident, then e_machine (2 bytes) */
	return header[EI_CLASS] == ELFCLASS64 && header[EI_DATA] == self[EI_DATA]
			&& header[EI_NIDENT + 2] == self[EI_NIDENT + 2] && header[EI_NIDENT + 3] == self[EI_NIDENT + 3];
}

/*
 * Returns whether the dynamic linker finds the shared library soname in LD_LIBRARY_PATH or
 * /etc/ld.so.cache, built as 64-bit for the architecture of this process (self is the ELF
 * header of its executable). The library is not loaded: WebKitGTK for GTK 3 would load GTK 3.
 */
static int isLibraryInstalled(const char *soname, const unsigned char *self) {
	char path[4096];
	const char *libraryPath = getenv("LD_LIBRARY_PATH");
	if (libraryPath != NULL) {
		const char *dir = libraryPath;
		while (*dir != '\0') {
			size_t length = strcspn(dir, ":");
			if (length > 0 && snprintf(path, sizeof(path), "%.*s/%s", (int) length, dir, soname) < (int) sizeof(path)
					&& isCompatible(path, self)) {
				return 1;
			}
			dir += length;
			if (*dir == ':') dir++;
		}
	}

	/* The cache lists the full path of each library, 32-bit ones too */
	int found = 0;
	FILE *file = fopen("/etc/ld.so.cache", "rb");
	if (file == NULL) return 0;
	char *cache = NULL;
	long size = 0;
	if (fseek(file, 0, SEEK_END) == 0 && (size = ftell(file)) > 0 && fseek(file, 0, SEEK_SET) == 0
			&& (cache = malloc(size)) != NULL && fread(cache, 1, size, file) == (size_t) size) {
		size_t nameLength = strlen(soname) + 2;
		char name[256];
		if (snprintf(name, sizeof(name), "/%s", soname) < (int) sizeof(name)) {
			/* name followed by its terminating '\0', as in the cache */
			for (long end = 0; !found && end + (long) nameLength <= size; end++) {
				if (memcmp(cache + end, name, nameLength) != 0) continue;
				long start = end;
				while (start > 0 && cache[start - 1] != '\0') start--;
				char *slash = memchr(cache + start, '/', end - start + 1);
				found = isCompatible(slash, self);
			}
		}
	}
	free(cache);
	fclose(file);
	return found;
}

/*
 * Returns whether WebKitGTK is installed only for GTK 4, e.g. on GNOME 52, which no longer
 * has WebKitGTK for GTK 3. SWT then uses GTK 4 so that the Browser works, and the splash
 * screen has to use GTK 4 as well.
 */
static int isWebKitOnlyForGtk4() {
	unsigned char self[EI_NIDENT + 4];
	if (readElfHeader("/proc/self/exe", self) != 0) return 0;
	return !isLibraryInstalled("libwebkit2gtk-4.1.so.0", self) && !isLibraryInstalled("libwebkit2gtk-4.0.so.37", self)
			&& isLibraryInstalled("libwebkitgtk-6.0.so.4", self);
}

int loadGtk() {
#define DLFLAGS RTLD_LAZY

	void *gioLib = NULL, *glibLib = NULL, *gdkLib = NULL, *gtkLib = NULL, *objLib = NULL, *pixLib = NULL;
	
	char *gtk4 = getenv("SWT_GTK4");
	if (gtk4 == NULL && isWebKitOnlyForGtk4()) {
		/* The same choice as SWT makes without SWT_GTK4 */
		setenv("SWT_GTK4", "1", 1);
		gtk4 = "1";
	}
	if (gtk4 != NULL && strcmp(gtk4,"1") == 0) {
		gdkLib = dlopen(GDK4_LIB, DLFLAGS);
		gtkLib = dlopen(GTK4_LIB, DLFLAGS);
	}

	if (!gtkLib || !gdkLib) {
		gdkLib = dlopen(GDK3_LIB, DLFLAGS);
		gtkLib = dlopen(GTK3_LIB, DLFLAGS);
		setenv("SWT_GTK4","0",1);
		isGTK4 = 0;
		const char * (*func)(int, int, int);
		dlerror();

		*(void**) (&func) = dlsym(gtkLib, "gtk_check_version");
		if (dlerror() == NULL && func) {
			const char *check = (*func)(minGtkMajorVersion, minGtkMinorVersion, minGtkMicroVersion);
			if (check != NULL) {
				GtkWidget* dialog;
				int gtkMajorVersion, gtkMinorVersion, gtkMicroVersion;
				void *gtkMajorPtr, *gtkMinorPtr, *gtkMicroPtr;

				/* this code is applicable for GTK+ 3 only*/
				dlerror();
				gtkMajorPtr = dlsym(gtkLib, "gtk_major_version");
				if ((dlerror() != NULL) || (gtkMajorPtr == NULL)) return -1;
				gtkMajorVersion = *(int *)gtkMajorPtr;

				gtkMinorPtr = dlsym(gtkLib, "gtk_minor_version");
				if ((dlerror() != NULL) || (gtkMinorPtr == NULL)) return -1;
				gtkMinorVersion = *(int *)gtkMinorPtr;

				gtkMicroPtr = dlsym(gtkLib, "gtk_micro_version");
				if ((dlerror() != NULL) || (gtkMicroPtr == NULL)) return -1;
				gtkMicroVersion = *(int *)gtkMicroPtr;

				objLib = dlopen(GOBJ_LIB, DLFLAGS);
				pixLib = dlopen(PIXBUF_LIB, DLFLAGS);
				gioLib = dlopen(GIO_LIB, DLFLAGS);
				glibLib= dlopen(GLIB_LIB, DLFLAGS);

				memset(&gtk, 0, sizeof(struct GTK_PTRS));

				if ( gtkLib == NULL || loadGtkSymbols(gtkLib, gtkFunctions)  != 0) return -1;
				if ( gdkLib == NULL || loadGtkSymbols(gdkLib, gdkFunctions)  != 0) return -1;
				if ( gioLib == NULL || loadGtkSymbols(gdkLib, gioFunctions)  != 0) return -1;
				if ( glibLib == NULL || loadGtkSymbols(gdkLib, glibFunctions)  != 0) return -1;
				if ( pixLib == NULL || loadGtkSymbols(pixLib, pixFunctions)  != 0) return -1;
				if ( objLib == NULL || loadGtkSymbols(objLib, gobjFunctions) != 0) return -1;

				/* Initialize GTK. */
				if (gtk.gtk_init_with_args) {
					GError *error = NULL;
					if (!gtk.gtk_init_with_args(0, NULL, NULL, NULL, NULL, &error)) {
						printf("%s", gtkInitFail);
						exit (1);
					}
				} else if (gtk.gtk_init_check) {
					if (!gtk.gtk_init_check()) {
						printf("%s", gtkInitFail);
						exit(1);
					}
				}
				dialog = gtk.gtk_message_dialog_new(NULL, GTK_DIALOG_DESTROY_WITH_PARENT,
						GTK_MESSAGE_ERROR, GTK_BUTTONS_OK,
						"%s %d.%d.%d %s %d.%d.%d.\n%s %d.%d.%d %s", minVerMsg1, minGtkMajorVersion,
						minGtkMinorVersion, minGtkMicroVersion, minVerMsg2, gtkMajorVersion,
						gtkMinorVersion, gtkMicroVersion, upgradeWarning1, minGtkMajorVersion,
						minGtkMinorVersion, minGtkMicroVersion, upgradeWarning2);
				gtk.gtk_window_set_title((GtkWindow*)dialog, minVerTitle);
				gtk.gtk_dialog_run((GtkDialog*)dialog);
				gtk.gtk_widget_destroy(dialog);
				dlclose(gdkLib);
				dlclose(gtkLib);
				gdkLib = gtkLib = NULL;
				exit (1);
			}
		}
	} else {
		isGTK4 = 1;
	}


	objLib = dlopen(GOBJ_LIB, DLFLAGS);
	pixLib = dlopen(PIXBUF_LIB, DLFLAGS);
	gioLib = dlopen(GIO_LIB, DLFLAGS);
	glibLib= dlopen(GLIB_LIB, DLFLAGS);

	/* initialize ptr struct to 0's */
	memset(&gtk, 0, sizeof(struct GTK_PTRS));

	if ( gtkLib == NULL || loadGtkSymbols(gtkLib, gtkFunctions)  != 0) return -1;
	if ( gdkLib == NULL || loadGtkSymbols(gdkLib, gdkFunctions)  != 0) return -1;
	if ( gioLib == NULL || loadGtkSymbols(gioLib, gioFunctions)  != 0) return -1;
	if ( glibLib == NULL || loadGtkSymbols(glibLib, glibFunctions)  != 0) return -1;
	if ( pixLib == NULL || loadGtkSymbols(pixLib, pixFunctions)  != 0) return -1;
	if ( objLib == NULL || loadGtkSymbols(objLib, gobjFunctions) != 0) return -1;

	return 0;
}

gboolean isGtk4() {
	return isGTK4;
}
