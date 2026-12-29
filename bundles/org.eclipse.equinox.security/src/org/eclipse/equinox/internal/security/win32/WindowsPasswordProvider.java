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
 *     Hannes Wellmann - Migrate to JNA as CPU-architecture independent access to Windows' Crypt32 native library
 *     Lars Vogel - Replace JNA with java.lang.foreign
 *******************************************************************************/
package org.eclipse.equinox.internal.security.win32;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.spec.PBEKeySpec;
import org.eclipse.equinox.internal.security.auth.AuthPlugin;
import org.eclipse.equinox.internal.security.auth.nls.SecAuthMessages;
import org.eclipse.equinox.security.storage.ISecurePreferences;
import org.eclipse.equinox.security.storage.StorageException;
import org.eclipse.equinox.security.storage.provider.IPreferencesContainer;
import org.eclipse.equinox.security.storage.provider.PasswordProvider;

/**
 * Provides interface with native Windows data protection API. This provider
 * auto-generates separate passwords for each secure preferences tree.
 */
public class WindowsPasswordProvider extends PasswordProvider {

	/** Description stored with the encrypted password, as earlier versions did. */
	private static final String DESCRIPTION = "Equinox"; //$NON-NLS-1$

	private static final String WIN_PROVIDER_NODE = "/org.eclipse.equinox.secure.storage/windows64"; //$NON-NLS-1$
	private static final String PASSWORD_KEY = "encryptedPassword"; //$NON-NLS-1$

	/**
	 * The length of the randomly generated password in bytes
	 */
	private static final int PASSWORD_LENGTH = 250;

	@Override
	public PBEKeySpec getPassword(IPreferencesContainer container, int passwordType) {
		byte[] encryptedPassword;
		if ((passwordType & CREATE_NEW_PASSWORD) == 0) {
			encryptedPassword = getEncryptedPassword(container);
		} else {
			encryptedPassword = null;
		}

		if (encryptedPassword != null) {
			try {
				String password = new String(Crypt32.unprotectData(encryptedPassword));
				return new PBEKeySpec(password.toCharArray());
			} catch (SecurityException e) {
				AuthPlugin.getDefault().logError(WinCryptoMessages.decryptPasswordFailed,
						new StorageException(StorageException.ENCRYPTION_ERROR, e));
				return null;
			}
		}

		// add info message in the log
		AuthPlugin.getDefault().logMessage(WinCryptoMessages.newPasswordGenerated);

		byte[] rawPassword = new byte[PASSWORD_LENGTH];
		new SecureRandom().nextBytes(rawPassword);
		String password = Base64.getEncoder().encodeToString(rawPassword);
		if (savePassword(password, container)) {
			return new PBEKeySpec(password.toCharArray());
		}
		return null;
	}

	private byte[] getEncryptedPassword(IPreferencesContainer container) {
		ISecurePreferences node = container.getPreferences().node(WIN_PROVIDER_NODE);
		try {
			String passwordHint = node.get(PASSWORD_KEY, null);
			if (passwordHint != null) {
				return Base64.getMimeDecoder().decode(passwordHint);
			}
		} catch (StorageException | IllegalArgumentException e) { // should never happen in this scenario
			AuthPlugin.getDefault().logError(WinCryptoMessages.decryptPasswordFailed, e);
		}
		return null;
	}

	private boolean savePassword(String password, IPreferencesContainer container) {
		byte[] data;
		try {
			data = Crypt32.protectData(password.getBytes(), DESCRIPTION);
		} catch (SecurityException e) {
			AuthPlugin.getDefault().logError(WinCryptoMessages.encryptPasswordFailed,
					new StorageException(StorageException.ENCRYPTION_ERROR, e));
			return false;
		}
		String encodedEncryptyedPassword = Base64.getEncoder().encodeToString(data);
		ISecurePreferences node = container.getPreferences().node(WIN_PROVIDER_NODE);
		try {
			node.put(PASSWORD_KEY, encodedEncryptyedPassword, false); // note we don't recursively try to encrypt
		} catch (StorageException e) { // should never happen in this scenario
			AuthPlugin.getDefault().logError(SecAuthMessages.errorOnSave, e);
			return false;
		}
		try {
			node.flush(); // save right away
		} catch (IOException e) {
			AuthPlugin.getDefault().logError(SecAuthMessages.errorOnSave, e);
			return false;
		}
		return true;
	}

	@Override
	public boolean retryOnError(Exception e, IPreferencesContainer container) {
		// It would be rather dangerous to allow this password to be changed
		// as it would permanently trash all entries in the secure storage.
		// Rather applications using get...() should handle exceptions and offer to
		// overwrite
		// data on an entry-by-entry scale.
		return false;
	}

}
