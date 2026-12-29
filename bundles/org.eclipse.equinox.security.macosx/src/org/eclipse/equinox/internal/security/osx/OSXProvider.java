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
 *     Hannes Wellmann - Migrate JNI code to FFM
 *******************************************************************************/
package org.eclipse.equinox.internal.security.osx;

import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static org.eclipse.equinox.internal.security.osx.KeychainBindings.CFRelease;
import static org.eclipse.equinox.internal.security.osx.KeychainBindings.C_POINTER;
import static org.eclipse.equinox.internal.security.osx.KeychainBindings.C_UINT;
import static org.eclipse.equinox.internal.security.osx.KeychainBindings.SecKeychainAddGenericPassword;
import static org.eclipse.equinox.internal.security.osx.KeychainBindings.SecKeychainFindGenericPassword;
import static org.eclipse.equinox.internal.security.osx.KeychainBindings.SecKeychainItemFreeContent;
import static org.eclipse.equinox.internal.security.osx.KeychainBindings.SecKeychainItemModifyAttributesAndData;
import static org.eclipse.equinox.internal.security.osx.KeychainBindings.errSecDuplicateItem;
import static org.eclipse.equinox.internal.security.osx.KeychainBindings.noErr;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.spec.PBEKeySpec;
import org.eclipse.equinox.internal.security.auth.AuthPlugin;
import org.eclipse.equinox.security.storage.provider.IPreferencesContainer;
import org.eclipse.equinox.security.storage.provider.PasswordProvider;

public class OSXProvider extends PasswordProvider {

	static {
		KeychainBindings.load();
	}

	private static final String SERVICE_NAME = "equinox.secure.storage"; //$NON-NLS-1$

	private final String accountName = System.getProperty("user.name"); //$NON-NLS-1$

	/**
	 * Returns the password stored for the given service and account in the default
	 * keychain.
	 *
	 * @throws SecurityException if the password cannot be obtained
	 */
	private static String getPassword(String service, String account) throws SecurityException {
		try (Arena arena = Arena.ofConfined()) { // frees the UTF strings when closed
			MemorySegment passwordLength = arena.allocate(C_UINT);
			MemorySegment passwordData = arena.allocate(C_POINTER);
			MemorySegment serviceNameUTF = arena.allocateFrom(service);
			MemorySegment accountNameUTF = arena.allocateFrom(account);

			int status = SecKeychainFindGenericPassword(MemorySegment.NULL, //
					length(serviceNameUTF), serviceNameUTF, //
					length(accountNameUTF), accountNameUTF, //
					passwordLength, passwordData, //
					MemorySegment.NULL);

			// throw an exception if we have an error
			if (status != noErr) {
				throw new SecurityException("Could not obtain password.  Result: " + status); //$NON-NLS-1$
			}
			// massage the string into a Java-friendly UTF-8 string
			long passwordByteLength = Integer.toUnsignedLong(passwordLength.get(C_UINT, 0));
			MemorySegment truncatedPassword = passwordData.get(C_POINTER, 0).reinterpret(passwordByteLength);
			byte[] passwordBytes = truncatedPassword.toArray(JAVA_BYTE);
			String result = new String(passwordBytes, StandardCharsets.UTF_8);
			// don't leave copies of the password in memory
			Arrays.fill(passwordBytes, (byte) 0);
			truncatedPassword.fill((byte) 0);
			// free the returned password data
			SecKeychainItemFreeContent(MemorySegment.NULL, truncatedPassword);
			return result;
		}
	}

	/**
	 * Stores the password for the given service and account in the default
	 * keychain, replacing an existing one.
	 *
	 * @throws SecurityException if the password cannot be stored
	 */
	private static void setPassword(String serviceName, String account, String password) throws SecurityException {
		try (Arena arena = Arena.ofConfined()) { // frees the UTF strings when closed
			MemorySegment serviceNameUTF = arena.allocateFrom(serviceName);
			MemorySegment accountNameUTF = arena.allocateFrom(account);
			MemorySegment passwordUTF = arena.allocateFrom(password);
			try {
				// attempt to add the password
				int status = SecKeychainAddGenericPassword(MemorySegment.NULL, //
						length(serviceNameUTF), serviceNameUTF, //
						length(accountNameUTF), accountNameUTF, //
						length(passwordUTF), passwordUTF, //
						MemorySegment.NULL);

				// it already exists, try to change it
				if (status == errSecDuplicateItem) {
					MemorySegment itemRef = arena.allocate(C_POINTER);

					// find the ItemRef corresponding to the item
					status = SecKeychainFindGenericPassword(MemorySegment.NULL, //
							length(serviceNameUTF), serviceNameUTF, //
							length(accountNameUTF), accountNameUTF, //
							MemorySegment.NULL, MemorySegment.NULL, //
							itemRef);

					// this should rarely happen - we're in this state because it exists.
					if (status != noErr) {
						throw new SecurityException("Could not obtain password.  Result: " + status); //$NON-NLS-1$
					}

					// modify the data based on the item we've gotten above
					MemorySegment item = itemRef.get(C_POINTER, 0);
					status = SecKeychainItemModifyAttributesAndData(item, MemorySegment.NULL, length(passwordUTF), passwordUTF);

					// release the pointer to the item (only reached if found, CFRelease(NULL) would crash)
					CFRelease(item);

					// throw an exception if it didnt work
					if (status != noErr) {
						throw new SecurityException("Could not change password.  Result: " + status); //$NON-NLS-1$
					}
				} else if (status != noErr) {
					throw new SecurityException("Could not add password.  Result: " + status); //$NON-NLS-1$
				}
			} finally {
				// don't leave the password in memory
				passwordUTF.fill((byte) 0);
			}
		}
	}

	/** Returns the length of the NUL-terminated UTF string in bytes, without the NUL. */
	private static int length(MemorySegment utfString) {
		return (int) utfString.byteSize() - 1;
	}

	@Override
	public PBEKeySpec getPassword(IPreferencesContainer container, int passwordType) {
		if (accountName == null) {
			return null;
		}
		boolean newPassword = ((passwordType & CREATE_NEW_PASSWORD) != 0);
		boolean passwordChange = ((passwordType & PASSWORD_CHANGE) != 0);

		// simple auth
		if (!newPassword && !passwordChange) {
			try {
				return new PBEKeySpec(getPassword(SERVICE_NAME, accountName).toCharArray());
			} catch (SecurityException e) {
				AuthPlugin.getDefault().logError(OSXProviderMessages.getPasswordError, e);
				return null;
			}
		}

		try {
			byte[] rawPassword = new byte[64];
			new SecureRandom().nextBytes(rawPassword);
			String newPasswordString = Base64.getEncoder().encodeToString(rawPassword);
			// checking again in the retrieval case to minimize possible collisions
			if (!newPassword && !passwordChange) {
				try {
					return new PBEKeySpec(getPassword(SERVICE_NAME, accountName).toCharArray());
				} catch (SecurityException e) {
					// ignore - we have already logged it above
				}
			}
			// encode the data to ensure it's ascii
			setPassword(SERVICE_NAME, accountName, newPasswordString);
			return new PBEKeySpec(newPasswordString.toCharArray());
		} catch (SecurityException e) {
			AuthPlugin.getDefault().logError(OSXProviderMessages.setPasswordError, e);
			return null;
		}
	}
}
