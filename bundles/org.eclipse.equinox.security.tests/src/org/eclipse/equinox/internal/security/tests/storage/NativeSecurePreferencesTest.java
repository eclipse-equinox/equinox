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
 *     Hannes Wellmann - Unify native secure preferences tests
 *******************************************************************************/
package org.eclipse.equinox.internal.security.tests.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.file.*;
import java.util.Base64;
import java.util.Map;
import org.eclipse.equinox.internal.security.auth.AuthPlugin;
import org.eclipse.equinox.security.storage.ISecurePreferences;
import org.eclipse.equinox.security.storage.StorageException;
import org.eclipse.osgi.service.environment.Constants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the native password provider for the current platform
 * <p>
 * On macOS a dedicated account or isolated keychain search list is required to
 * not alter the users active keychain. On Linux location tests require a
 * reachable Secret Service and one that is disposable, because deleting storage
 * files does not remove their master-password entries.<br>
 * For both OS it's therefore required to opt-in to the execution of this test's
 * cases, by setting the environment variable
 * {@link #EQUINOX_SECURITY_TESTS_ISOLATED_KEYCHAIN} to {@code true}. Users
 * opting in are expected to have their test environment set up suitably.
 */
public class NativeSecurePreferencesTest extends SecurePreferencesTest {

	private static final String EQUINOX_SECURITY_TESTS_ISOLATED_KEYCHAIN = "EQUINOX_SECURITY_TESTS_ISOLATED_KEYCHAIN";

	@BeforeEach
	public void checkKeychainIsolation() {
		assumeTrue(
				isOS(Constants.OS_WIN32)
						|| Boolean.parseBoolean(System.getenv(EQUINOX_SECURITY_TESTS_ISOLATED_KEYCHAIN)),
				"Set " + EQUINOX_SECURITY_TESTS_ISOLATED_KEYCHAIN
						+ "=true only with a dedicated account or isolated keychain search list");
	}

	@Override
	protected String getModuleID() {
		String os = AuthPlugin.getDefault().getEnvironmentInfoService().getOS();
		return switch (os) {
		case Constants.OS_LINUX -> "org.eclipse.equinox.security.LinuxKeystoreIntegrationJNA";
		case Constants.OS_WIN32 -> "org.eclipse.equinox.security.WindowsPasswordProvider64bit";
		case Constants.OS_MACOSX -> "org.eclipse.equinox.security.OSXKeystoreIntegration";
		case null, default -> throw new IllegalStateException("Unexpected operating system: " + os);
		};
	}

	@Override
	protected Map<String, Object> getOptions() {
		// Don't specify default password when testing specific password provider
		return getOptions(null);
	}

	/** Where the location tests create their storages and links. */
	@TempDir
	private Path dir;

	/**
	 * @param path relative to {@link #dir}, taken as is
	 * @return the location as a URL that is not escaped, which the secure storage
	 *         expects
	 */
	@SuppressWarnings("deprecation")
	private URL location(String path) throws IOException {
		return new File(dir.toFile(), path).toURL();
	}

	private void write(URL location, String value) throws Exception {
		ISecurePreferences preferences = newPreferences(location, getOptions());
		try {
			preferences.put("key", value, true);
			preferences.flush();
		} finally {
			closePreferences(preferences);
		}
	}

	private void assertValue(String expected, URL location) throws Exception {
		ISecurePreferences preferences = newPreferences(location, getOptions());
		try {
			assertEquals(expected, preferences.get("key", null), location.toString());
		} finally {
			closePreferences(preferences);
		}
	}

	/**
	 * Creating a storage at one location must not replace the master password of a
	 * storage at another location.
	 */
	@Test
	public void testMasterPasswordPerLocation() throws Exception {
		assumeTrue(!isOS(Constants.OS_MACOSX), "macOS uses a single password per account");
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
		Files.createDirectories(dir.resolve("real"));
		try {
			Files.createSymbolicLink(dir.resolve("alias"), dir.resolve("real"));
		} catch (FileSystemException | UnsupportedOperationException e) {
			assumeFalse(isOS(Constants.OS_WIN32), "Symbolic links are unavailable: " + e.getMessage());
			throw e;
		}
		write(location("real/storage"), "value");
		assertValue("value", location("alias/storage"));
	}

	/**
	 * A password that Windows can't decrypt, e.g. one stored by another user, must
	 * be reported as a {@link StorageException}.
	 */
	@Test
	public void testUndecryptablePassword() throws Exception {
		assumeTrue(isOS(Constants.OS_WIN32), "Only Windows keeps the encrypted password in the storage");
		URL location = location("storage");
		write(location, "value");

		ISecurePreferences preferences = newPreferences(location, getOptions());
		preferences.node("/org.eclipse.equinox.secure.storage/windows64").put("encryptedPassword",
				Base64.getEncoder().encodeToString(new byte[] { 1, 2, 3, 4 }), false);

		assertThrows(StorageException.class, () -> preferences.get("key", null));
	}

	// --- utilities ---

	private static boolean isOS(String expectedOS) {
		return expectedOS.equals(AuthPlugin.getDefault().getEnvironmentInfoService().getOS());
	}

}
