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
 *     Red Hat Inc. - initial API and implementation
 *******************************************************************************/
package org.eclipse.equinox.internal.security.tests.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.List;
import org.eclipse.equinox.internal.security.storage.friends.InternalExchangeUtils;
import org.eclipse.equinox.internal.security.storage.friends.PasswordProviderDescription;
import org.eclipse.osgi.service.environment.Constants;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class ObsoletesTest {

	final private static String LINUX_PASSWORD_PROVIDER = "org.eclipse.equinox.security.linuxkeystoreintegrationjna"; //$NON-NLS-1$

	@BeforeAll
	public static void setUp() {
		// Only the provider on Linux obsoletes another one
		assumeTrue(NativeSecurePreferencesTest.isOS(Constants.OS_LINUX));
	}

	@Test
	public void testObsoletes() {
		List<PasswordProviderDescription> descs = InternalExchangeUtils
				.passwordProvidersFind("org.eclipse.equinox.security.linuxkeystoreintegration");
		assertNotNull(descs);
		assertEquals(1, descs.size());
		PasswordProviderDescription desc = descs.get(0);
		assertEquals(LINUX_PASSWORD_PROVIDER, desc.getId());
	}

}
