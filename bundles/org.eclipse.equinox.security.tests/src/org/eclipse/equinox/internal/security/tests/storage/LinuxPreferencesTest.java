/*******************************************************************************
 * Copyright (c) 2021, 2026 Red Hat Inc. and others.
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
package org.eclipse.equinox.internal.security.tests.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.stream.Stream;
import org.eclipse.core.tests.harness.FileSystemHelper;
import org.eclipse.equinox.internal.security.storage.PasswordProviderSelector;
import org.eclipse.equinox.security.storage.ISecurePreferences;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Uses linux module
 */
public class LinuxPreferencesTest extends SecurePreferencesTest {

	@BeforeEach
	public void setUp() {
		assumeTrue(isAvailable(getModuleID()), "Linux password provider is not available");
	}

	/**
	 * The password provider is only offered if its fragment is installed and it
	 * can reach a secret service, as there is none e.g. on a build server without a
	 * desktop session.
	 */
	private static boolean isAvailable(String moduleID) {
		try {
			return !PasswordProviderSelector.getInstance().findAvailableModules(moduleID.toLowerCase()).isEmpty();
		} catch (RuntimeException | LinkageError e) {
			return false; // e.g. libsecret is not installed
		}
	}

	@Override
	protected String getModuleID() {
		return "org.eclipse.equinox.security.LinuxKeystoreIntegrationJNA";
	}

	@Override
	protected Map<String, Object> getOptions() {
		// Don't specify default password when testing specific password provider
		return getOptions(null);
	}

	/** Where the location tests create their storages and links. */
	private Path dir;

	@AfterEach
	public void deleteDir() throws IOException {
		if (dir == null || !Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
			return;
		}
		// deletes symbolic links, not what they point to
		try (Stream<Path> paths = Files.walk(dir)) {
			for (Path each : paths.sorted(Comparator.reverseOrder()).toList()) {
				Files.delete(each);
			}
		}
	}

	private Path dir() throws IOException {
		if (dir == null) {
			dir = FileSystemHelper.getTempDir().toFile().toPath().resolve("linux_location_test");
			deleteDir();
			Files.createDirectories(dir);
		}
		return dir;
	}

	/**
	 * @param path relative to {@link #dir()}, taken as is
	 * @return the location as a URL that is not escaped, which the secure storage
	 *         expects
	 */
	@SuppressWarnings("deprecation")
	private URL location(String path) throws IOException {
		return new File(dir().toFile(), path).toURL();
	}

	private void write(URL location, String value) throws Exception {
		ISecurePreferences preferences = newPreferences(location, getOptions());
		preferences.put("key", value, true);
		preferences.flush();
		closePreferences(preferences);
	}

	private void assertValue(String expected, URL location) throws Exception {
		ISecurePreferences preferences = newPreferences(location, getOptions());
		assertEquals(expected, preferences.get("key", null), location.toString());
		closePreferences(preferences);
	}

	/**
	 * Creating a storage at one location must not replace the master password of
	 * a storage at another location.
	 */
	@Test
	public void testMasterPasswordPerLocation() throws Exception {
		write(location("first"), "first");
		write(location("second"), "second"); // generates a new master password
		assertValue("first", location("first"));
	}

	/**
	 * A storage reached through a symbolic link is the same storage and finds the
	 * master password it was created with.
	 */
	@Test
	public void testMasterPasswordThroughSymbolicLink() throws Exception {
		Files.createDirectories(dir().resolve("real"));
		Files.createSymbolicLink(dir().resolve("alias"), dir().resolve("real"));
		write(location("real/storage"), "value");
		assertValue("value", location("alias/storage"));
	}
}
