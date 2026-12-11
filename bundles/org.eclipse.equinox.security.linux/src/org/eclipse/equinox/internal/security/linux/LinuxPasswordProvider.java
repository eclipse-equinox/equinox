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
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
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

	/** As many as Linux follows when opening a file. */
	private static final int MAX_SYMBOLIC_LINKS = 40;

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
	 * The default location keeps the item it always had. It can also have an item
	 * of its own, if it was made a symbolic link to a storage created elsewhere,
	 * which then must be kept in step with what the storage is encrypted with.
	 *
	 * @param location the storage location, <code>null</code> if it has none
	 */
	private void saveMasterPassword(String password, String location, boolean isDefault)
			throws SecurityException {
		if (!isDefault) {
			saveMasterPassword(password, location);
			return;
		}
		saveMasterPassword(password, null);
		if (location != null && lookupMasterPassword(location) != null) {
			saveMasterPassword(password, location);
		}
	}

	/**
	 * @param location the storage location, <code>null</code> for the default one
	 */
	private void saveMasterPassword(String password, String location) throws SecurityException {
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
		boolean isDefault = isDefaultLocation(location);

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
			saveMasterPassword(newPasswordString, location, isDefault);
			return new PBEKeySpec(newPasswordString.toCharArray());
		} catch (SecurityException e) {
			AuthPlugin.getDefault().logError(LinuxPasswordProviderMessages.saveMasterPasswordError, e);
			return null;
		}
	}

	/**
	 * Every storage location has a master password of its own, so that creating a
	 * storage somewhere else does not replace the one of the default location.
	 * Read from the item of the location first also at the default location, as
	 * that can be a symbolic link to a storage created elsewhere.
	 *
	 * @return the path of the storage, <code>null</code> if it has none
	 */
	private static String getLocation(IPreferencesContainer container) {
		if (container == null || container.getLocation() == null) {
			return null;
		}
		return normalize(container.getLocation());
	}

	private static boolean isDefaultLocation(String location) {
		if (location == null) {
			return true;
		}
		try {
			return location.equals(normalize(StorageUtils.getDefaultLocation()));
		} catch (IOException e) {
			return false; // no default location, so this is not it
		}
	}

	/**
	 * The same file must always get the same key, and different files different
	 * ones, however the path to them is spelled. Symbolic links are therefore
	 * resolved the way the file system does when the storage is opened, so that
	 * e.g. <code>link/../storage</code> is where <code>link</code> points to.
	 */
	private static String normalize(URL url) {
		if (!"file".equals(url.getProtocol())) { //$NON-NLS-1$
			return url.toExternalForm();
		}
		Path path;
		try {
			// as is, like StorageUtils.getOutputStream() writes to it
			path = Path.of(url.getPath());
		} catch (InvalidPathException e) {
			return url.toExternalForm();
		}
		return toRealPath(path.toAbsolutePath(), getCreatedFolder(url)).toString();
	}

	/**
	 * {@link StorageUtils#getOutputStream(URL)} creates the folder of a new storage
	 * with {@link File#mkdirs()}, which creates the canonical path of the folder,
	 * so that <code>missing/../missing/storage</code> can be written to.
	 *
	 * @return the folder with all the folders it is in that a new storage creates,
	 *         <code>null</code> if none
	 */
	private static Path getCreatedFolder(URL url) {
		try {
			File parent = new File(url.getPath()).getParentFile();
			return parent == null ? null : parent.getCanonicalFile().toPath();
		} catch (IOException | InvalidPathException | SecurityException e) {
			return null; // mkdirs() fails the same way, so nothing is created
		}
	}

	/**
	 * @return whether the path is a folder when the storage is opened, which also
	 *         one that does not exist yet is if the storage creates it
	 */
	private static boolean isFolder(Path resolved, Path created) {
		if (Files.isDirectory(resolved)) {
			return true;
		}
		return created != null && !Files.exists(resolved) && created.startsWith(resolved);
	}

	/**
	 * Resolves the path one name at a time, following every symbolic link, also
	 * one to a file or folder that does not exist yet: a storage is keyed before
	 * its file is created, and that file is created where the link points to.
	 *
	 * @param created the folders a new storage creates, <code>null</code> if none
	 * @return the path without symbolic links, <code>.</code> and <code>..</code>,
	 *         or the path as is if it cannot be opened, which then still has one
	 *         of them and so never is the key of a storage that can
	 */
	private static Path toRealPath(Path path, Path created) {
		Deque<Path> names = new ArrayDeque<>();
		path.forEach(names::add);
		Path resolved = path.getRoot();
		int links = 0;
		while (!names.isEmpty()) {
			Path name = names.removeFirst();
			if (name.toString().equals(".")) { //$NON-NLS-1$
				if (!isFolder(resolved, created)) {
					return path; // a file or a folder that is not created, it has no . in it
				}
				continue;
			}
			if (name.toString().equals("..")) { //$NON-NLS-1$
				if (!isFolder(resolved, created)) {
					return path; // a file or a folder that is not created, nothing has a parent there
				}
				// resolved has no symbolic links, so its parent is the real one
				Path parent = resolved.getParent();
				if (parent != null) {
					resolved = parent;
				}
				continue;
			}
			Path next = resolved.resolve(name);
			if (!Files.isSymbolicLink(next)) {
				resolved = next;
				continue;
			}
			if (++links > MAX_SYMBOLIC_LINKS) {
				return path; // a cycle
			}
			Path target;
			try {
				target = Files.readSymbolicLink(next);
			} catch (IOException | SecurityException e) {
				return path;
			}
			List<Path> targetNames = new ArrayList<>();
			target.forEach(targetNames::add);
			for (int i = targetNames.size() - 1; i >= 0; i--) {
				names.addFirst(targetNames.get(i));
			}
			if (target.isAbsolute()) {
				resolved = target.getRoot();
			}
		}
		return resolved;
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
