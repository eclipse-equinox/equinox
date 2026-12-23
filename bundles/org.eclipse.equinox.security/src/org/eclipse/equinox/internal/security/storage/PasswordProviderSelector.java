/*******************************************************************************
 * Copyright (c) 2008, 2021 IBM Corporation and others.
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
package org.eclipse.equinox.internal.security.storage;

import java.util.*;
import java.util.function.Supplier;
import org.eclipse.core.runtime.*;
import org.eclipse.core.runtime.preferences.*;
import org.eclipse.equinox.internal.security.auth.AuthPlugin;
import org.eclipse.equinox.internal.security.auth.nls.SecAuthMessages;
import org.eclipse.equinox.internal.security.linux.LinuxPasswordProvider;
import org.eclipse.equinox.internal.security.linux.LinuxPasswordProviderMessages;
import org.eclipse.equinox.internal.security.osx.OSXProvider;
import org.eclipse.equinox.internal.security.osx.OSXProviderMessages;
import org.eclipse.equinox.internal.security.storage.friends.IStorageConstants;
import org.eclipse.equinox.internal.security.storage.provider.IValidatingPasswordProvider;
import org.eclipse.equinox.internal.security.win32.WinCryptoMessages;
import org.eclipse.equinox.internal.security.win32.WindowsPasswordProvider;
import org.eclipse.equinox.security.storage.StorageException;
import org.eclipse.equinox.security.storage.provider.PasswordProvider;
import org.eclipse.osgi.service.environment.Constants;
import org.eclipse.osgi.util.NLS;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;

//XXX add validation on module IDs - AZaz09 and dots, absolutely no tabs
// XXX reserved name DEFAULT_PASSWORD_ID

/**
 * Finds appropriate password provider module to use.
 */
public class PasswordProviderSelector implements IRegistryEventListener {

	final private static String EXTENSION_POINT = "org.eclipse.equinox.security.secureStorage"; //$NON-NLS-1$
	final private static String STORAGE_MODULE = "provider";//$NON-NLS-1$
	final private static String MODULE_PRIORITY = "priority";//$NON-NLS-1$
	final private static String MODULE_DESCRIPTION = "description";//$NON-NLS-1$
	final private static String OBSOLETES_ID = "obsoletes"; //$NON-NLS-1$
	final private static String CLASS_NAME = "class";//$NON-NLS-1$
	final private static String HINTS_NAME = "hint";//$NON-NLS-1$
	final private static String HINT_VALUE = "value";//$NON-NLS-1$

	private final Map<String, PasswordProviderModuleExt> modules = new HashMap<>(5); // cache of modules found

	public static sealed abstract class StorageModule {
		public String moduleID;
		public String obsoleteID;
		public int priority;
		public String name;
		public String description;
		public List<String> hints;

		StorageModule(String id, String obsoleteID, int priority, String name, String description, List<String> hints) {
			this.moduleID = id.toLowerCase(Locale.ROOT);
			this.obsoleteID = obsoleteID;
			this.priority = priority;
			this.name = name;
			this.description = description;
			this.hints = hints;
		}
	}

	private static final class ExtStorageModule extends StorageModule {
		private IConfigurationElement element;

		public ExtStorageModule(String id, String obsoleteID, IConfigurationElement element, int priority, String name,
				String description, List<String> hints) {
			super(id, obsoleteID, priority, name, description, hints);
			this.element = element;
		}
	}

	private static final class SuppliedStorageModule extends StorageModule {
		private final Supplier<PasswordProvider> supplier;

		public SuppliedStorageModule(Supplier<PasswordProvider> supplier, String id, int priority, String name,
				String description, List<String> hints, String obsoleteID) {
			super(id, obsoleteID, priority, name, description, hints);
			this.supplier = supplier;
		}
	}

	static private PasswordProviderSelector instance = null;

	static public PasswordProviderSelector getInstance() {
		if (instance == null) {
			instance = new PasswordProviderSelector();
			IExtensionRegistry registry = RegistryFactory.getRegistry();
			if (registry != null) {
				registry.addListener(instance, EXTENSION_POINT);
			}
		}
		return instance;
	}

	static public void stop() {
		if (instance != null) {
			IExtensionRegistry registry = RegistryFactory.getRegistry();
			if (registry != null) {
				registry.removeListener(instance);
			}
			instance = null;
		}
	}

	private PasswordProviderSelector() {
		// hides default constructor; use getInstance()
	}

	private static StorageModule getOSDefaultProvider() {
		String os = AuthPlugin.getDefault().getEnvironmentInfoService().getOS();
		int priority = 5; // Same priority for all default providers
		List<String> hints = List.of("AutomaticPasswordGeneration"); //$NON-NLS-1$
		return switch (os) {
		case Constants.OS_LINUX -> new SuppliedStorageModule(LinuxPasswordProvider::new,
				"org.eclipse.equinox.security.LinuxKeystoreIntegrationJNA", priority, //$NON-NLS-1$
				LinuxPasswordProviderMessages.linuxModuleName, LinuxPasswordProviderMessages.providerDescription, hints,
				"org.eclipse.equinox.security.linuxkeystoreintegration"); //$NON-NLS-1$
		case Constants.OS_MACOSX -> new SuppliedStorageModule(OSXProvider::new,
				"org.eclipse.equinox.security.OSXKeystoreIntegration", priority, //$NON-NLS-1$
				OSXProviderMessages.macModuleName, OSXProviderMessages.providerDescription, hints, null);
		case Constants.OS_WIN32 -> new SuppliedStorageModule(WindowsPasswordProvider::new,
				"org.eclipse.equinox.security.WindowsPasswordProvider64bit", priority, //$NON-NLS-1$
				WinCryptoMessages.windowsModuleName, WinCryptoMessages.providerDescription, hints, null);
		default -> null;
		};
	}

	public List<StorageModule> findAvailableModules(String expectedID) {

		IExtensionRegistry registry = RegistryFactory.getRegistry();
		IExtensionPoint point = registry.getExtensionPoint(EXTENSION_POINT);
		IExtension[] extensions = point.getExtensions();

		List<StorageModule> allAvailableModules = new ArrayList<>(extensions.length + 1);

		StorageModule defaultProvider = getOSDefaultProvider();
		if (defaultProvider != null) {
			if (isActive(expectedID, defaultProvider.moduleID, defaultProvider.obsoleteID)) {
				// check if old id has been replaced by newer one (Bug 573950)
				allAvailableModules.add(defaultProvider);
			}
		}

		for (IExtension extension : extensions) {
			String moduleID = extension.getUniqueIdentifier();
			if (moduleID == null) { // IDs on those extensions are mandatory; if not specified, ignore the extension
				continue;
			}
			IConfigurationElement[] elements = extension.getConfigurationElements();
			if (elements.length == 0) {
				continue;
			}
			IConfigurationElement element = elements[0]; // only one module is allowed per extension
			if (!STORAGE_MODULE.equals(element.getName())) {
				reportError(SecAuthMessages.unexpectedConfigElement, element.getName(), element, null);
				continue;
			}
			String obsoletes = element.getAttribute(OBSOLETES_ID);
			// check if old id has been replaced by newer one (Bug 573950)
			if (!isActive(expectedID, moduleID, obsoletes)) {
				continue;
			}
			String attribute = element.getAttribute(MODULE_PRIORITY);
			int priority = -1;
			if (attribute != null) {
				priority = Integer.parseInt(attribute);
				if (priority < 0) {
					priority = 0;
				}
				if (priority > 10) {
					priority = 10;
				}
			}
			String name = extension.getLabel();
			String description = element.getAttribute(MODULE_DESCRIPTION);
			List<String> suppliedHints = null;
			IConfigurationElement[] hints = element.getChildren(HINTS_NAME);
			if (hints.length != 0) {
				suppliedHints = new ArrayList<>(hints.length);
				for (IConfigurationElement h : hints) {
					String hint = h.getAttribute(HINT_VALUE);
					if (hint != null) {
						suppliedHints.add(hint);
					}
				}
			}
			Object clazz;
			try {
				clazz = element.createExecutableExtension(CLASS_NAME);
				// Bug 537833 - on some systems, the password provider does not work (e.g. Linux
				// with KDE desktop) so these
				// providers will request validation
				if (clazz instanceof IValidatingPasswordProvider && !((IValidatingPasswordProvider) clazz).isValid()) {
					continue;
				}
			} catch (CoreException e) {
				continue;
			}
			allAvailableModules.add(
					new ExtStorageModule(moduleID, obsoletes, element, priority, name, description, suppliedHints));
		}

		Collections.sort(allAvailableModules, Comparator.<StorageModule>comparingInt(o -> o.priority).reversed());
		return allAvailableModules;
	}

	/// A module is active, if it has the expected id, none is expected or if it is
	/// a replacement for the expected module (obsoletes it).
	private static boolean isActive(String expectedID, String moduleID, String obsoletes) {
		return expectedID == null || expectedID.equalsIgnoreCase(moduleID)
				|| (obsoletes != null && expectedID.equalsIgnoreCase(obsoletes));
	}

	public PasswordProviderModuleExt findStorageModule(String expectedID) throws StorageException {
		if (expectedID != null) {
			expectedID = expectedID.toLowerCase(); // ID is case-insensitive
		}
		synchronized (modules) {
			if (modules.containsKey(expectedID)) {
				return modules.get(expectedID);
			}
		}

		List<StorageModule> allAvailableModules = findAvailableModules(expectedID);
		Set<String> disabledModules = getDisabledModules();

		for (StorageModule module : allAvailableModules) {

			if (expectedID == null && disabledModules != null && disabledModules.contains(module.moduleID)) {
				continue;
			}
			PasswordProvider provider = switch (module) {
			case SuppliedStorageModule suppliedModule -> suppliedModule.supplier.get();
			case ExtStorageModule extModule -> {
				try {
					Object clazz = extModule.element.createExecutableExtension(CLASS_NAME);
					if (clazz instanceof PasswordProvider pwProvider) {
						yield pwProvider;
					}
				} catch (CoreException e) {
					reportError(SecAuthMessages.instantiationFailed, extModule.element.getAttribute(CLASS_NAME),
							extModule.element, e);
				}
				yield null;
			}
			};
			if (provider == null) {
				continue;
			}
			PasswordProviderModuleExt result = new PasswordProviderModuleExt(provider, module.moduleID,
					module.obsoleteID);

			// cache the result
			synchronized (modules) {
				if (expectedID == null) {
					modules.put(null, result);
				}
				modules.put(module.moduleID, result);
			}

			return result;
		}

		// the secure storage module was not found - error in app's configuration
		String msg;
		if (expectedID == null) {
			msg = SecAuthMessages.noSecureStorageModules;
		} else {
			msg = NLS.bind(SecAuthMessages.noSecureStorageModule, expectedID);
		}
		throw new StorageException(StorageException.NO_SECURE_MODULE, msg);
	}

	private void reportError(String template, String arg, IConfigurationElement element, Throwable e) {
		String supplier = element.getContributor().getName();
		String message = NLS.bind(template, arg, supplier);
		AuthPlugin.getDefault().logError(message, e);
	}

	//////////////////////////////////////////////////////////////////////////////////////////////
	// Synch local cache with the registry
	@Override
	public void added(IExtension[] extensions) {
		clearCaches();
	}

	@Override
	public void added(IExtensionPoint[] extensionPoints) {
		clearCaches();
	}

	@Override
	public void removed(IExtension[] extensions) {
		clearCaches();
	}

	@Override
	public void removed(IExtensionPoint[] extensionPoints) {
		clearCaches();
	}

	/**
	 * Clear whole cache as priorities might have changed after new modules were
	 * added.
	 */
	public void clearCaches() {
		synchronized (modules) {
			modules.clear();
			// If module was removed, clear its entry from the password cache.
			// The code below clears all entries for simplicity, in future this
			// can be made more limiting if a scenario exists where module
			// removal/addition is a frequent event.
			SecurePreferencesMapper.clearPasswordCache();
		}
	}

	public boolean isLoggedIn() {
		synchronized (modules) {
			return (modules.size() != 0);
		}
	}

	protected Set<String> getDisabledModules() {
		IScopeContext[] scopes = { ConfigurationScope.INSTANCE, DefaultScope.INSTANCE };
		String defaultPreferenceValue = ""; //$NON-NLS-1$
		IPreferencesService preferencesService = getPreferencesService();
		String tmp = preferencesService.getString(AuthPlugin.PI_AUTH, IStorageConstants.DISABLED_PROVIDERS_KEY,
				defaultPreferenceValue, scopes);
		if (tmp == null || tmp.length() == 0) {
			return null;
		}
		HashSet<String> disabledModules = new HashSet<>();
		String[] disabledProviders = tmp.split(","); //$NON-NLS-1$
		for (String disabledProvider : disabledProviders) {
			disabledModules.add(disabledProvider);
		}
		return disabledModules;
	}

	private IPreferencesService getPreferencesService() {
		BundleContext context = AuthPlugin.getDefault().getBundleContext();
		ServiceReference<IPreferencesService> reference = context.getServiceReference(IPreferencesService.class);
		if (reference == null) {
			throw new IllegalStateException("Failed to find service: " + IPreferencesService.class); //$NON-NLS-1$
		}
		try {
			return context.getService(reference);
		} finally {
			context.ungetService(reference);
		}
	}
}
