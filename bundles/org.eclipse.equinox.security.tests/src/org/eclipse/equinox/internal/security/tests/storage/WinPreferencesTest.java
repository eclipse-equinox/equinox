/*******************************************************************************
 * Copyright (c) 2008, 2026 IBM Corporation and others.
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

import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.util.Base64;
import java.util.Map;
import org.eclipse.equinox.internal.security.tests.SecurityTestsActivator;
import org.eclipse.equinox.security.storage.ISecurePreferences;
import org.eclipse.equinox.security.storage.StorageException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;

/**
 * Tests Windows module, if available.
 */
public class WinPreferencesTest extends SecurePreferencesTest {

	final private static String WIN_BUNDLE = "org.eclipse.equinox.security.win32";

	@BeforeEach
	public void setUp() {
		assumeTrue(hasBundle(WIN_BUNDLE));
	}

	/**
	 * Unique ID of the Windows module.
	 */
	static private final String WIN_64BIT_MODULE_ID = "org.eclipse.equinox.security.WindowsPasswordProvider64bit"; //$NON-NLS-1$

	@Override
	protected String getModuleID() {
		return WIN_64BIT_MODULE_ID;
	}

	@Override
	protected Map<String, Object> getOptions() {
		// Don't specify default password when testing specific password provider
		return getOptions(null);
	}

	/**
	 * A password that Windows can't decrypt, e.g. one stored by another user, must
	 * be reported as a {@link StorageException}.
	 */
	@Test
	public void testUndecryptablePassword() throws IOException, StorageException {
		{
			ISecurePreferences preferences = newPreferences(getStorageLocation(), getOptions());
			preferences.put("key", "value", true);
			preferences.node("/org.eclipse.equinox.secure.storage/windows64").put("encryptedPassword",
					Base64.getEncoder().encodeToString(new byte[] { 1, 2, 3, 4 }), false);
			preferences.flush();
			closePreferences(preferences);
		}
		ISecurePreferences preferences = newPreferences(getStorageLocation(), getOptions());
		try {
			preferences.get("key", null);
			fail("Expected a StorageException");
		} catch (StorageException e) {
			// expected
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
