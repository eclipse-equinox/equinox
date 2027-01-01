/*******************************************************************************
 * Copyright (c) 2027 Jinwoo Kwon and others.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *     Jinwoo Kwon - initial API and implementation
 *******************************************************************************/
package org.eclipse.equinox.internal.security.tests.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import javax.crypto.spec.PBEKeySpec;
import org.eclipse.equinox.internal.security.storage.*;
import org.eclipse.equinox.security.storage.StorageException;
import org.junit.jupiter.api.Test;

/**
 * Tests the iteration count that is stored with the encrypted entries.
 */
public class EncryptionIterationsTest {

	/**
	 * Encrypted with 10 iterations, as all entries were before the count was stored
	 */
	private static final String ENTRY_WITHOUT_COUNT = "module\tsRwovXb3umRGEoDiGplRaw==;AQIDBAUGBwg=,EHwKQuZbwhxW46eUbx1sDQ==";

	private static final PasswordExt PASSWORD = new PasswordExt(new PBEKeySpec("password1".toCharArray()), "module");

	@Test
	public void testNewEntryStoresCount() throws Exception {
		String entry = new JavaEncryption().encrypt(PASSWORD, StorageUtils.getBytes("value")).toString();

		assertTrue(entry.startsWith("module\t220000:"), entry);
		assertEquals("value", decrypt(entry));
	}

	@Test
	public void testEntryWithoutCount() throws Exception {
		assertEquals("value", decrypt(ENTRY_WITHOUT_COUNT));
		assertEquals(ENTRY_WITHOUT_COUNT, new CryptoData(ENTRY_WITHOUT_COUNT).toString());
	}

	@Test
	public void testInvalidCount() {
		for (String count : new String[] { "", "0", "-1", "abc", "99999999999" }) {
			String entry = ENTRY_WITHOUT_COUNT.replace("\t", "\t" + count + ":");
			try {
				new CryptoData(entry);
				fail("Expected a StorageException for the count '" + count + "'");
			} catch (StorageException e) {
				assertEquals(StorageException.DECRYPTION_ERROR, e.getErrorCode(), count);
			}
		}
	}

	private static String decrypt(String entry) throws Exception {
		return StorageUtils.getString(new JavaEncryption().decrypt(PASSWORD, new CryptoData(entry)));
	}
}
