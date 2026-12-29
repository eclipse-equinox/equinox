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
package org.eclipse.equinox.internal.security.storage;

import java.io.*;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import org.eclipse.equinox.internal.security.auth.AuthPlugin;
import org.eclipse.equinox.internal.security.auth.nls.SecAuthMessages;

/**
 * PLEASE READ BEFORE CHANGING THIS FILE
 *
 * At present most of the methods expect only file URLs. The API methods take
 * URLs for possible future expansion, and there is some code below that would
 * work with some other URL types, but the only supported URL types at this time
 * are file URLs. Also note that URL paths should not be encoded (spaces should
 * be spaces, not "%x20").
 *
 * On encoding: Java documentation recommends using File.toURI().toURL().
 * However, in this process non-alphanumeric characters (including spaces) get
 * encoded and can not be used with the rest of Eclipse methods that expect
 * non-encoded strings.
 */
public class StorageUtils {

	/**
	 * Default name of the storage file
	 */
	private static final String PROPERTIES_FILENAME = ".eclipse/org.eclipse.equinox.security/secure_storage"; //$NON-NLS-1$

	private static final Set<PosixFilePermission> OWNER_ONLY = Set.of(PosixFilePermission.OWNER_READ,
			PosixFilePermission.OWNER_WRITE);

	/**
	 * Default locations: 1) user.home 2) Eclipse config location
	 */
	public static URL getDefaultLocation() throws IOException {
		String userHome = System.getProperty("user.home"); //$NON-NLS-1$
		if (userHome != null) {
			File file = new File(userHome, PROPERTIES_FILENAME);
			// NOTE: Don't use File.toURI().toURL() as it will escape space characters and
			// such.
			// The escaped sequence will fail later when we try to open a stream on it.
			return file.toURL();
		}
		// use install location
		URL installLocation = AuthPlugin.getDefault().getConfigURL();
		if (installLocation != null && isFile(installLocation)) {
			File file = new File(installLocation.getPath(), PROPERTIES_FILENAME);
			// NOTE: Same thing about toURI() as above
			return file.toURL();
		}
		// practically, we never should reach this point but just in case:
		throw new IOException(SecAuthMessages.loginNoDefaultLocation);
	}

	public static OutputStream getOutputStream(URL url) throws IOException {
		if (isFile(url)) {
			File file = new File(url.getPath());
			if (!file.exists()) {
				File parent = file.getParentFile();
				if (parent != null && !parent.exists()) {
					parent.mkdirs();
				}
			}
			restrictAccess(file);
			return new FileOutputStream(file);
		}
		// note that code below does not work for File URLs - "by design" Java
		// does not support creating output streams on file URLs. Code below should work
		// for HTTP URLs; no idea as to the other types of URLs
		URLConnection connection = url.openConnection();
		connection.setDoOutput(true);
		return connection.getOutputStream();
	}

	/**
	 * Allows only the owner to read the storage file. This is done for new files
	 * and for the file at the default location. Other existing files may be shared
	 * on purpose.
	 *
	 * Does nothing on Windows, where files in the user profile are not readable for
	 * other users by default.
	 */
	private static void restrictAccess(File file) {
		Path path = file.toPath();
		if (Files.getFileAttributeView(path, PosixFileAttributeView.class) == null) {
			return;
		}
		try {
			if (!file.exists()) {
				Files.createFile(path, PosixFilePermissions.asFileAttribute(OWNER_ONLY));
			} else if (file.equals(new File(getDefaultLocation().getPath()))
					&& !Files.getPosixFilePermissions(path).equals(OWNER_ONLY)) {
				Files.setPosixFilePermissions(path, OWNER_ONLY);
			}
		} catch (IOException | UnsupportedOperationException e) {
			// not supported by the file system or not the owner: go on, opening the file
			// reports real problems
		}
	}

	public static InputStream getInputStream(URL url) throws IOException {
		if (url == null) {
			return null;
		}
		try {
			return url.openStream();
		} catch (FileNotFoundException e) {
			return null; // this is all right, means new file
		}
	}

	public static boolean delete(URL url) {
		if (isFile(url)) {
			File file = new File(url.getPath());
			return file.delete();
		}
		return false;
	}

	public static boolean exists(URL url) {
		if (isFile(url)) {
			File file = new File(url.getPath());
			return file.exists();
		}
		return true;
	}

	public static boolean isFile(URL url) {
		return "file".equals(url.getProtocol()); //$NON-NLS-1$
	}

	/**
	 * The {@link String#getBytes()} truncates non-ASCII chars. As a result new
	 * String(string.getBytes()) is not the same as the original string. Moreover,
	 * the default Java encoding can be changed via system variables or startup
	 * conditions.
	 */
	public static byte[] getBytes(String string) {
		if (string == null) {
			return null;
		}
		return string.getBytes(StandardCharsets.UTF_8);
	}

	/**
	 * The new String(byte[]) method uses default system encoding which might not
	 * properly process non-ASCII characters.
	 *
	 * Pairing {@link #getBytes(String)} and {@link #getString(byte[])} methods
	 * allows round trip of non-ASCII characters.
	 */
	public static String getString(byte[] bytes) {
		if (bytes == null) {
			return null;
		}
		return new String(bytes, StandardCharsets.UTF_8);
	}

}
