/*******************************************************************************
 * Copyright (c) 2026 Ievgen Bondarenko and others.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *     Ievgen Bondarenko - initial API and implementation
 *******************************************************************************/
package org.eclipse.equinox.internal.security.tests.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import org.eclipse.equinox.internal.security.storage.StorageUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests who can read the storage file.
 */
public class StoragePermissionsTest {

	private static final String USER_HOME = "user.home";

	@TempDir
	Path directory;

	private String userHome;

	@BeforeEach
	public void setUp() {
		assumeTrue(Files.getFileAttributeView(directory, PosixFileAttributeView.class) != null);
		userHome = System.getProperty(USER_HOME);
		System.setProperty(USER_HOME, directory.toString());
	}

	@AfterEach
	public void tearDown() {
		if (userHome != null) {
			System.setProperty(USER_HOME, userHome);
		}
	}

	@Test
	public void testNewFile() throws IOException {
		Path file = directory.resolve("new/storage");
		write(file.toUri().toURL());
		assertEquals("rw-------", getPermissions(file));
	}

	@Test
	public void testDefaultLocation() throws IOException {
		URL location = StorageUtils.getDefaultLocation();
		Path file = Path.of(location.getPath());
		write(location);
		assertEquals("rw-------", getPermissions(file));

		// created by an older version
		Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
		write(location);
		assertEquals("rw-------", getPermissions(file));
	}

	@Test
	public void testExistingFile() throws IOException {
		Path file = Files.createFile(directory.resolve("shared"));
		Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-rw----"));
		write(file.toUri().toURL());
		assertEquals("rw-rw----", getPermissions(file));
	}

	private static void write(URL location) throws IOException {
		try (OutputStream stream = StorageUtils.getOutputStream(location)) {
			stream.write(1);
		}
		assertEquals(1, Files.size(Path.of(location.getPath())));
	}

	private static String getPermissions(Path file) throws IOException {
		return PosixFilePermissions.toString(Files.getPosixFilePermissions(file));
	}
}
