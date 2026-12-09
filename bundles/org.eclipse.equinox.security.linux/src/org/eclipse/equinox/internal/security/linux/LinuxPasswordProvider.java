/*******************************************************************************
 * Copyright (c) 2017, 2026 IBM Corporation and others.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *     Julien HENRY - Linux implementation
 *     Red Hat Inc. - add validation method to handle KDE failures
 *     Red Hat Inc. - modified to make JNA version
 *     Aleksandar Kurtakov - modified to make Java FFM version
 *******************************************************************************/
package org.eclipse.equinox.internal.security.linux;

import java.io.File;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.net.URL;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.spec.PBEKeySpec;

import org.eclipse.equinox.internal.security.auth.AuthPlugin;
import org.eclipse.equinox.internal.security.storage.Base64;
import org.eclipse.equinox.internal.security.storage.StorageUtils;
import org.eclipse.equinox.internal.security.storage.provider.IValidatingPasswordProvider;
import org.eclipse.equinox.security.storage.provider.IPreferencesContainer;
import org.eclipse.equinox.security.storage.provider.PasswordProvider;

public class LinuxPasswordProvider extends PasswordProvider implements IValidatingPasswordProvider {

	/**
	 * The length of the randomly generated password in bytes
	 */
	private static final int PASSWORD_LENGTH = 64;

	private static final String SECRET_COLLECTION_DEFAULT = "default"; //$NON-NLS-1$

	private static final String LOCATION_ATTRIBUTE = "location"; //$NON-NLS-1$

	/** Backs the schemas; lives as long as this provider. */
	private final Arena fSchemaArena = Arena.ofAuto();

	/**
	 * The master password of the default storage location, a single item per user
	 * without attributes. Kept as is for compatibility.
	 */
	private final SecretSchema fEquinoxSchema = new SecretSchema(fSchemaArena, "org.eclipse.equinox", //$NON-NLS-1$
			SecretSchemaFlags.SECRET_SCHEMA_NONE);

	/**
	 * The master passwords of all other storage locations, one item per location.
	 * A schema of its own, as a lookup without attributes would match every item
	 * of {@link #fEquinoxSchema}.
	 */
	private final SecretSchema fLocationSchema = new SecretSchema(fSchemaArena, "org.eclipse.equinox.storage", //$NON-NLS-1$
			SecretSchemaFlags.SECRET_SCHEMA_NONE, LOCATION_ATTRIBUTE);
	private LibSecret fLibSecret;
	private LibGio fLibGio;

	private void unlockSecretService() {

		fLibGio = LibGio.getInstance();
		fLibSecret = LibSecret.getInstance();

		// GObject references owned by this method, released on every exit path
		List<MemorySegment> owned = new ArrayList<>(3);
		try (Arena arena = Arena.ofConfined()) {
			MemorySegment gerror = arena.allocate(ValueLayout.ADDRESS);
			owned.add(fLibGio.busGetSync(GBusType.G_BUS_TYPE_SESSION, MemorySegment.NULL, gerror));
			requireNoError(gerror, "Unable to get DBus session bus: "); //$NON-NLS-1$

			MemorySegment secretService = fLibSecret.serviceGetSync(SecretServiceFlags.SECRET_SERVICE_LOAD_COLLECTIONS,
					MemorySegment.NULL, gerror);
			owned.add(secretService);
			requireNoError(gerror, "Unable to get secret service: "); //$NON-NLS-1$

			MemorySegment defaultCollection = fLibSecret.collectionForAliasSync(secretService,
					arena.allocateFrom(SECRET_COLLECTION_DEFAULT), SecretCollectionFlags.SECRET_COLLECTION_NONE,
					MemorySegment.NULL, gerror);
			owned.add(defaultCollection);
			requireNoError(gerror, "Unable to get secret collection: "); //$NON-NLS-1$
			if (MemorySegment.NULL.equals(defaultCollection)) {
				throw new SecurityException("Unable to find default secret collection"); //$NON-NLS-1$
			}
			if (fLibSecret.collectionGetLocked(defaultCollection)) {
				MemorySegment list = fLibGio.listAppend(MemorySegment.NULL, defaultCollection);
				MemorySegment unlocked = arena.allocate(ValueLayout.ADDRESS);
				try {
					fLibSecret.serviceUnlockSync(secretService, list, MemorySegment.NULL, unlocked, gerror);
				} finally {
					// the out list holds a reference to each object it names
					fLibGio.listFreeFullUnref(unlocked.get(ValueLayout.ADDRESS, 0));
					fLibGio.listFree(list);
				}

				requireNoError(gerror, "Unable to unlock: "); //$NON-NLS-1$
			}
		} finally {
			owned.forEach(fLibGio::objectUnref);
		}

	}

	/**
	 * @param location the storage location, <code>null</code> for the default one
	 */
	private String getMasterPassword(String location) throws SecurityException {
		unlockSecretService();
		if (location != null) {
			String password = lookupMasterPassword(location);
			if (password != null) {
				return password;
			}
			/*
			 * Created before master passwords were kept per location, with the one
			 * of the default location.
			 */
		}
		String password = lookupMasterPassword(null);
		if (password == null) {
			throw new SecurityException("Unable to find password"); //$NON-NLS-1$
		}
		return password;
	}

	/**
	 * @param location the storage location, <code>null</code> for the default one
	 * @return the master password, <code>null</code> if there is none
	 */
	private String lookupMasterPassword(String location) throws SecurityException {
		try (Arena arena = Arena.ofConfined()) {
			MemorySegment gerror = arena.allocate(ValueLayout.ADDRESS);
			MemorySegment password;
			if (location == null) {
				password = fLibSecret.passwordLookupSync(fEquinoxSchema.segment(), MemorySegment.NULL, gerror);
			} else {
				password = fLibSecret.passwordLookupSync(fLocationSchema.segment(), MemorySegment.NULL, gerror,
						arena.allocateFrom(LOCATION_ATTRIBUTE), arena.allocateFrom(location));
			}

			requireNoError(gerror, ""); //$NON-NLS-1$
			if (MemorySegment.NULL.equals(password)) {
				return null;
			}
			try {
				return Foreign.readString(password);
			} finally {
				fLibSecret.passwordFree(password);
			}
		}
	}

	/**
	 * @param location the storage location, <code>null</code> for the default one
	 */
	private void saveMasterPassword(String password, String location) throws SecurityException {
		unlockSecretService();
		try (Arena arena = Arena.ofConfined()) {
			MemorySegment gerror = arena.allocate(ValueLayout.ADDRESS);
			MemorySegment collection = arena.allocateFrom(SECRET_COLLECTION_DEFAULT);
			MemorySegment passwordSegment = arena.allocateFrom(password);

			boolean stored;
			if (location == null) {
				stored = fLibSecret.passwordStoreSync(fEquinoxSchema.segment(), collection,
						arena.allocateFrom("Equinox master password"), passwordSegment, MemorySegment.NULL, gerror); //$NON-NLS-1$
			} else {
				stored = fLibSecret.passwordStoreSync(fLocationSchema.segment(), collection,
						arena.allocateFrom("Equinox master password for " + location), passwordSegment, //$NON-NLS-1$
						MemorySegment.NULL, gerror, arena.allocateFrom(LOCATION_ATTRIBUTE),
						arena.allocateFrom(location));
			}

			requireNoError(gerror, ""); //$NON-NLS-1$
			if (!stored) {
				// libsecret can refuse the call without setting the error, and a
				// password that was never stored must not be handed out as valid
				throw new SecurityException("Unable to store password"); //$NON-NLS-1$
			}
		}
	}

	private void requireNoError(MemorySegment gerror, String details) {
		MemorySegment error = gerror.get(ValueLayout.ADDRESS, 0);
		if (!MemorySegment.NULL.equals(error)) {
			String message = GError.readMessage(error);
			fLibGio.errorFree(error);
			throw new SecurityException(details + message);
		}
	}

	@Override
	public PBEKeySpec getPassword(IPreferencesContainer container, int passwordType) {

		boolean newPassword = (passwordType & CREATE_NEW_PASSWORD) != 0;
		boolean passwordChange = (passwordType & PASSWORD_CHANGE) != 0;
		String location = getLocation(container);

		if (!newPassword && !passwordChange) {
			try {
				return new PBEKeySpec(getMasterPassword(location).toCharArray());
			} catch (SecurityException e) {
				AuthPlugin.getDefault().logError(LinuxPasswordProviderMessages.getMasterPasswordError, e);
				return null;
			}
		}

		byte[] rawPassword = new byte[PASSWORD_LENGTH];
		new SecureRandom().nextBytes(rawPassword);
		String newPasswordString = Base64.encode(rawPassword);

		// add info message in the log
		AuthPlugin.getDefault().logMessage(LinuxPasswordProviderMessages.newMasterPasswordGenerated);

		try {
			saveMasterPassword(newPasswordString, location);
			return new PBEKeySpec(newPasswordString.toCharArray());
		} catch (SecurityException e) {
			AuthPlugin.getDefault().logError(LinuxPasswordProviderMessages.saveMasterPasswordError, e);
			return null;
		}
	}

	/**
	 * Every storage location other than the default one has a master password of
	 * its own, so that creating a storage there does not replace the one of the
	 * default location.
	 *
	 * @return the canonical path of the storage, <code>null</code> for the default
	 *         location
	 */
	private static String getLocation(IPreferencesContainer container) {
		if (container == null || container.getLocation() == null) {
			return null;
		}
		String location = normalize(container.getLocation());
		try {
			if (location.equals(normalize(StorageUtils.getDefaultLocation()))) {
				return null;
			}
		} catch (IOException e) {
			// no default location, so this is not it
		}
		return location;
	}

	/**
	 * The same file must get the same master password also when the path to it is
	 * spelled differently, e.g. through a symbolic link.
	 */
	private static String normalize(URL url) {
		if (!"file".equals(url.getProtocol())) { //$NON-NLS-1$
			return url.toExternalForm();
		}
		try {
			// as is, like StorageUtils.getOutputStream() writes to it
			return new File(url.getPath()).getCanonicalPath();
		} catch (IOException e) {
			return url.toExternalForm();
		}
	}

	@Override
	public boolean isValid() {
		try {
			unlockSecretService();
			return true;
		} catch (SecurityException e) {
			return false;
		}
	}

}
