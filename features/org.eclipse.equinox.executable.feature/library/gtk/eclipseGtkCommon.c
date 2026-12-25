/*******************************************************************************
 * Copyright (c) 2006, 2026 IBM Corporation and others.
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
 *     Andrew Niefer
 *******************************************************************************/
 
#include "eclipseCommon.h"
#include "eclipseOS.h"
#include "eclipseGtk.h"

#include <locale.h>
#include <dlfcn.h>
#include <stdio.h>

#define ECLIPSE_ICON  401

char   dirSeparator  = '/';
char   pathSeparator = ':';

/* Define local variables for the main window. */
static int          saveArgc   = 0;		/* arguments after they were parsed, for window system */
static char**       saveArgv   = 0;

gboolean     gtkInitialized = FALSE;

/* GTK 4 has no gtk_dialog_run: displayMessage waits for this response instead */
static void dialogResponse(GtkDialog* dialog, gint response, gpointer done) {
	*(gboolean*) done = TRUE;
}

/* Display a Message */
void displayMessage(char* title, char* message)
{
	GtkWidget* dialog;
	
    /* If GTK has not been initialized yet, do it now. */
    if (initWindowSystem( &saveArgc, saveArgv) != 0
    		|| (isGtk4() && (gtk.gtk_box_append == NULL || gtk.gtk_scrolled_window_set_child == NULL
    				|| gtk.gtk_widget_set_vexpand == NULL || gtk.gtk_window_destroy == NULL || gtk.gtk_window_present == NULL))) {
		printf("%s:\n%s\n", title, message);
    	return;
    }

    if (strlen(message) < 500) {
        dialog = gtk.gtk_message_dialog_new(
            NULL,// parent window
            GTK_DIALOG_DESTROY_WITH_PARENT,
            GTK_MESSAGE_ERROR, GTK_BUTTONS_CLOSE,
            "%s", message);
            gtk.gtk_window_set_title((GtkWindow*)dialog, title);
    } else {
        dialog = gtk.gtk_dialog_new_with_buttons(
            title,
            NULL, // parent window
            (GtkDialogFlags)(GTK_DIALOG_DESTROY_WITH_PARENT),
            "Close", GTK_RESPONSE_CLOSE,
            NULL);

        gtk.gtk_window_set_resizable ((GtkWindow*) dialog, TRUE);
        gtk.gtk_window_set_default_size((GtkWindow*) dialog, 400, 300);

        GtkWidget* scrolled_window = gtk.gtk_scrolled_window_new (NULL, NULL);

        GtkWidget* view = gtk.gtk_text_view_new ();
        GtkTextBuffer* buffer = gtk.gtk_text_view_get_buffer ((GtkTextView*) view);

        gtk.gtk_text_buffer_set_text (buffer, message, -1);
        gtk.gtk_text_view_set_editable((GtkTextView*) view, FALSE);

        GtkWidget* content_area = gtk.gtk_dialog_get_content_area ((GtkDialog*) dialog);
        if (isGtk4()) {
            gtk.gtk_widget_set_vexpand (scrolled_window, TRUE);
            gtk.gtk_box_append ((GtkBox*) content_area, scrolled_window);
            gtk.gtk_scrolled_window_set_child ((GtkScrolledWindow*) scrolled_window, view);
        } else {
            gtk.gtk_box_pack_start ((GtkBox*) content_area, scrolled_window, TRUE, TRUE, 0);
            gtk.gtk_container_add ((GtkContainer*) scrolled_window, view);
            gtk.gtk_widget_show_all (content_area);
        }
    }
    if (isGtk4()) {
        /* Closing the window also emits "response", and GTK then destroys the window itself */
        gboolean done = FALSE;
        (gtk.g_object_ref) (dialog); /* parentheses: g_object_ref is also a GLib macro */
        gtk.g_signal_connect_data (dialog, "response", (GCallback) dialogResponse, &done, NULL, 0);
        gtk.gtk_window_present ((GtkWindow*) dialog);
        while (!done) gtk.g_main_context_iteration (NULL, TRUE);
        gtk.gtk_window_destroy ((GtkWindow*) dialog);
        gtk.g_object_unref (dialog);
    } else {
        gtk.gtk_dialog_run((GtkDialog*)dialog);
        gtk.gtk_widget_destroy(dialog);
    }
}

/* Initialize the Window System */
int initWindowSystem(int* pArgc, char* argv[])
{
	int defaultArgc = 1;
	char * defaultArgv [] = { "", 0 };
	
    if(gtkInitialized)
    	return 0;
    
    /* load the GTK libraries and initialize function pointers */
    if (loadGtk() != 0)
    	return -1;
    
    if (getOfficialName() != NULL) 
		defaultArgv[0] = getOfficialName();
    
	if (argv == NULL) {
		/* gtk_init_check on Solaris 9 doesn't like NULL or empty argv */
		pArgc = &defaultArgc;
		argv = defaultArgv;
	}
	
    /* Save the arguments in case displayMessage() is called in the main launcher. */ 
    if (saveArgv == 0)
    {
    	saveArgc = *pArgc;
    	saveArgv =  argv;
    }  

	/* Initialize GTK. */
    GError *error = NULL;
    if (gtk.gtk_init_with_args) {
		if (!gtk.gtk_init_with_args(0, NULL, NULL, NULL, NULL, &error)) {
			if (error) {
				fprintf(stderr, "%s: %s\n", getOfficialName(), error->message);
				gtk.g_error_free(error);
			}
			return -1;
		}
    } else if (gtk.gtk_init_check) {
    	if (!gtk.gtk_init_check()) {
    		return -1;
    	}
    }

	/*_gdk_set_program_class(getOfficialName());*/
	gtkInitialized = TRUE;
	return 0;
}

/* Load the specified shared library
 */
void * loadLibrary( char * library ){
	void * result= dlopen(library, RTLD_LAZY);
	if(result == 0) 
		printf("%s\n",dlerror());
	return result;
}

/* Unload the shared library
 */
void unloadLibrary( void * handle ){
	dlclose(handle);
}
 
/* Find the given symbol in the shared library
 */
void * findSymbol( void * handle, char * symbol ){
	return dlsym(handle, symbol);
}

_TCHAR* getOSUserDataDirectory() {
	const char* home = getenv("HOME");
	if (home != NULL) {
		return strdup(home);
	}
	return NULL;
}

_TCHAR* getOSUserDataSharedDirectory() {
	return strdup("/srv");
}

_TCHAR* getOSUserDocumentsDirectory() {
	const char* home = getenv("HOME");
	if (home != NULL) {
		return strdup(home);
	}
	return NULL;
}

