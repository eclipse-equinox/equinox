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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.stream.Stream;
import org.eclipse.core.tests.harness.FileSystemHelper;
import org.eclipse.equinox.internal.security.storage.StorageUtils;
import org.eclipse.equinox.internal.security.tests.SecurityTestsActivator;
import org.eclipse.equinox.security.storage.ISecurePreferences;
import org.junit.Before;
import org.junit.Test;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;

/**
 * Uses linux module
 */
public class LinuxPreferencesTest extends SecurePreferencesTest {

	final private static String MODULE_ID = "org.eclipse.equinox.security.linux";

	@Before
	public void setUp() {
		assumeTrue(hasBundle(MODULE_ID));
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

	/**
	 * Creating a storage at one location must not replace the master password of
	 * a storage at another location.
	 */
	@Test
	public void testMasterPasswordPerLocation() throws Exception {
		URL first = getStorageLocation();
		URL second = getStorageLocation("second_" + defaultFileName);
		try {
			ISecurePreferences preferences = newPreferences(first, getOptions());
			preferences.put("key", "first", true);
			preferences.flush();
			closePreferences(preferences);

			// a new storage generates a new master password
			ISecurePreferences other = newPreferences(second, getOptions());
			other.put("key", "second", true);
			other.flush();
			closePreferences(other);

			preferences = newPreferences(first, getOptions());
			assertEquals("first", preferences.get("key", null));
		} finally {
			StorageUtils.delete(second);
		}
	}

	/**
	 * A storage opened through a symbolic link is the same storage, so it must
	 * find the master password it was created with.
	 */
	@Test
	public void testMasterPasswordThroughSymbolicLink() throws Exception {
		Path dir = getTempPath("symlink_test");
		try {
			Files.createDirectories(dir.resolve("real"));
			Files.createSymbolicLink(dir.resolve("alias"), Path.of("real"));

			ISecurePreferences preferences = newPreferences(getStorageLocation("symlink_test/real/storage"),
					getOptions());
			preferences.put("key", "value", true);
			preferences.flush();
			closePreferences(preferences);

			preferences = newPreferences(getStorageLocation("symlink_test/alias/storage"), getOptions());
			assertEquals("value", preferences.get("key", null));
		} finally {
			deleteTree(dir);
		}
	}

	/**
	 * <code>link/../storage</code> is next to where <code>link</code> points to,
	 * not next to <code>link</code>, so it is a storage of its own.
	 */
	@Test
	public void testMasterPasswordThroughParentOfSymbolicLink() throws Exception {
		Path dir = getTempPath("symlink_parent_test");
		try {
			Files.createDirectories(dir.resolve("a"));
			Files.createDirectories(dir.resolve("b/sub"));
			Files.createSymbolicLink(dir.resolve("a/link"), Path.of("../b/sub"));

			ISecurePreferences preferences = newPreferences(getStorageLocation("symlink_parent_test/a/storage"),
					getOptions());
			preferences.put("key", "a", true);
			preferences.flush();
			closePreferences(preferences);

			// creates b/storage
			ISecurePreferences other = newPreferences(getStorageLocation("symlink_parent_test/a/link/../storage"),
					getOptions());
			other.put("key", "b", true);
			other.flush();
			closePreferences(other);

			preferences = newPreferences(getStorageLocation("symlink_parent_test/a/storage"), getOptions());
			assertEquals("a", preferences.get("key", null));
			closePreferences(preferences);
			other = newPreferences(getStorageLocation("symlink_parent_test/b/storage"), getOptions());
			assertEquals("b", other.get("key", null));
		} finally {
			deleteTree(dir);
		}
	}

	/**
	 * A storage created through a symbolic link to a file that does not exist yet
	 * is created where the link points to, and must be found there.
	 */
	@Test
	public void testMasterPasswordThroughDanglingSymbolicLink() throws Exception {
		Path dir = getTempPath("dangling_symlink_test");
		try {
			Files.createDirectories(dir);
			Files.createSymbolicLink(dir.resolve("alias"), Path.of("storage"));

			ISecurePreferences preferences = newPreferences(getStorageLocation("dangling_symlink_test/alias"),
					getOptions());
			preferences.put("key", "value", true);
			preferences.flush();
			closePreferences(preferences);
			assertTrue(Files.isRegularFile(dir.resolve("storage")));

			preferences = newPreferences(getStorageLocation("dangling_symlink_test/alias"), getOptions());
			assertEquals("value", preferences.get("key", null));
			closePreferences(preferences);
			preferences = newPreferences(getStorageLocation("dangling_symlink_test/storage"), getOptions());
			assertEquals("value", preferences.get("key", null));
		} finally {
			deleteTree(dir);
		}
	}

	/**
	 * Symbolic links that point to each other cannot be resolved, which must not
	 * keep the storage from failing as it would without them.
	 */
	@Test(timeout = 60000)
	public void testSymbolicLinkCycle() throws Exception {
		Path dir = getTempPath("symlink_cycle_test");
		try {
			Files.createDirectories(dir);
			Files.createSymbolicLink(dir.resolve("a"), Path.of("b"));
			Files.createSymbolicLink(dir.resolve("b"), Path.of("a"));

			ISecurePreferences preferences = newPreferences(getStorageLocation("symlink_cycle_test/a"), getOptions());
			preferences.put("key", "value", true);
			assertThrows(IOException.class, preferences::flush);
		} finally {
			deleteTree(dir);
		}
	}

	/**
	 * <code>file/../storage</code>, <code>missing/../storage</code> and
	 * <code>storage/.</code> cannot be opened, so creating a storage there must not
	 * replace the master password of <code>storage</code>.
	 */
	@Test
	public void testMasterPasswordThroughParentOfNoDirectory() throws Exception {
		Path dir = getTempPath("parent_of_no_directory_test");
		try {
			Files.createDirectories(dir);
			Files.writeString(dir.resolve("file"), "");

			ISecurePreferences preferences = newPreferences(getStorageLocation("parent_of_no_directory_test/storage"),
					getOptions());
			preferences.put("key", "value", true);
			preferences.flush();
			closePreferences(preferences);

			for (String invalid : new String[] { "file/../storage", "missing/../storage", "storage/." }) {
				ISecurePreferences other = newPreferences(
						getStorageLocation("parent_of_no_directory_test/" + invalid), getOptions());
				other.put("key", "other", true);
				assertThrows(invalid, IOException.class, other::flush);
				closePreferences(other);
			}

			preferences = newPreferences(getStorageLocation("parent_of_no_directory_test/storage"), getOptions());
			assertEquals("value", preferences.get("key", null));
		} finally {
			deleteTree(dir);
		}
	}

	/**
	 * A folder that does not exist yet is created with the storage, so
	 * <code>missing/./storage</code> is <code>missing/storage</code>, before and
	 * after it is created.
	 */
	@Test
	public void testMasterPasswordThroughDotOfMissingFolder() throws Exception {
		Path dir = getTempPath("dot_of_missing_folder_test");
		try {
			ISecurePreferences preferences = newPreferences(
					getStorageLocation("dot_of_missing_folder_test/missing/./storage"), getOptions());
			preferences.put("key", "value", true);
			preferences.flush();
			closePreferences(preferences);

			preferences = newPreferences(getStorageLocation("dot_of_missing_folder_test/missing/storage"),
					getOptions());
			assertEquals("value", preferences.get("key", null));
		} finally {
			deleteTree(dir);
		}
	}

	/**
	 * A storage creates its missing folder, so
	 * <code>missing/../missing/storage</code> can be written to, and must find its
	 * master password again once <code>missing</code> exists.
	 */
	@Test
	public void testMasterPasswordThroughParentOfMissingFolder() throws Exception {
		Path dir = getTempPath("parent_of_missing_folder_test");
		try {
			String location = "parent_of_missing_folder_test/missing/../missing/storage";
			ISecurePreferences preferences = newPreferences(getStorageLocation(location), getOptions());
			preferences.put("key", "value", true);
			preferences.flush();
			closePreferences(preferences);

			preferences = newPreferences(getStorageLocation(location), getOptions());
			assertEquals("value", preferences.get("key", null));
			closePreferences(preferences);

			preferences = newPreferences(getStorageLocation("parent_of_missing_folder_test/missing/storage"),
					getOptions());
			assertEquals("value", preferences.get("key", null));
		} finally {
			deleteTree(dir);
		}
	}

	/**
	 * A storage created elsewhere keeps its master password when the default
	 * location is made a symbolic link to it.
	 */
	@Test
	public void testDefaultLocationLinkedToOtherStorage() throws Exception {
		Path dir = getTempPath("default_location_link_test");
		String userHome = System.getProperty("user.home");
		try {
			URL storage = getStorageLocation("default_location_link_test/storage");
			ISecurePreferences preferences = newPreferences(storage, getOptions());
			preferences.put("key", "value", true);
			preferences.flush();
			closePreferences(preferences);

			System.setProperty("user.home", dir.resolve("home").toString());
			Path defaultLocation = Path.of(StorageUtils.getDefaultLocation().getPath());
			Files.createDirectories(defaultLocation.getParent());
			Files.createSymbolicLink(defaultLocation, dir.resolve("storage"));

			preferences = newPreferences(storage, getOptions());
			assertEquals("value", preferences.get("key", null));
		} finally {
			System.setProperty("user.home", userHome);
			deleteTree(dir);
		}
	}

	private static Path getTempPath(String name) throws IOException {
		Path path = FileSystemHelper.getTempDir().toFile().toPath().resolve(name);
		deleteTree(path);
		return path;
	}

	/**
	 * Deletes symbolic links, not what they point to.
	 */
	private static void deleteTree(Path path) throws IOException {
		if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
			return;
		}
		try (Stream<Path> paths = Files.walk(path)) {
			for (Path each : paths.sorted(Comparator.reverseOrder()).toList()) {
				Files.delete(each);
			}
		}
	}

	static private boolean hasBundle(String symbolicID) {
		BundleContext context = SecurityTestsActivator.getDefault().getBundleContext();
		Bundle[] bundles = context.getBundles();
		for (Bundle bundle : bundles) {
			String bundleName = bundle.getSymbolicName();
			if (!symbolicID.equals(bundleName)) {
				continue;
			}
			int bundleState = bundle.getState();
			return (bundleState != Bundle.INSTALLED) && (bundleState != Bundle.UNINSTALLED);
		}
		return false;
	}
}
