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

import static org.junit.Assume.assumeTrue;

import java.util.Map;
import org.eclipse.equinox.internal.security.storage.PasswordProviderSelector;
import org.junit.Before;

/**
 * Uses linux module
 */
public class LinuxPreferencesTest extends SecurePreferencesTest {

	@Before
	public void setUp() {
		assumeTrue("Linux password provider is not available", isAvailable(getModuleID()));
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
}
