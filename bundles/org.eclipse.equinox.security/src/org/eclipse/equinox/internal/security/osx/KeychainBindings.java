/*******************************************************************************
 * Copyright (c) 2026 Hannes Wellmann and others.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * AI Disclosure: This file was largely AI-generated. The AI-generated
 * portions are made available under CC0-1.0 and not subject to the
 * project's licence. The human contributor has reviewed and verified
 * that the code is correct.
 *
 * SPDX-License-Identifier: EPL-2.0 and CC0-1.0
 * Assisted-by: Anthropic Claude Opus 5.5 and OpenAI GPT-6.2 Sol through Github Copilot
 *
 *******************************************************************************/
package org.eclipse.equinox.internal.security.osx;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;

/**
 * Bindings for the Security and CoreFoundation functions.
 * All native structs are passed as opaque pointers.
 */
final class KeychainBindings {

	private static final ValueLayout.OfInt C_INT = ValueLayout.JAVA_INT;
	static final ValueLayout.OfInt C_UINT = ValueLayout.JAVA_INT;
	static final AddressLayout C_POINTER = ValueLayout.ADDRESS;

	static final int noErr = 0;
	static final int errSecDuplicateItem = -25299;

	private static final Linker LINKER = Linker.nativeLinker();
	// Use String paths so dlopen can resolve frameworks in the dyld shared cache.
	private static final SymbolLookup SECURITY = SymbolLookup.libraryLookup("/System/Library/Frameworks/Security.framework/Security", Arena.global()); //$NON-NLS-1$
	private static final SymbolLookup CORE_FOUNDATION = SymbolLookup.libraryLookup("/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation", Arena.global()); //$NON-NLS-1$

	private static final MethodHandle FIND_GENERIC_PASSWORD = downcall(SECURITY, "SecKeychainFindGenericPassword", //$NON-NLS-1$
			FunctionDescriptor.of(C_INT, C_POINTER, C_UINT, C_POINTER, C_UINT, C_POINTER, C_POINTER, C_POINTER, C_POINTER));

	static int SecKeychainFindGenericPassword(MemorySegment keychainOrArray, int serviceNameLength, MemorySegment serviceName, int accountNameLength, MemorySegment accountName, MemorySegment passwordLength, MemorySegment passwordData, MemorySegment itemRef) {
		try {
			return (int) FIND_GENERIC_PASSWORD.invokeExact(keychainOrArray, serviceNameLength, serviceName, accountNameLength, accountName, passwordLength, passwordData, itemRef);
		} catch (Throwable e) {
			throw callFailed("SecKeychainFindGenericPassword", e); //$NON-NLS-1$
		}
	}

	private static final MethodHandle ADD_GENERIC_PASSWORD = downcall(SECURITY, "SecKeychainAddGenericPassword", //$NON-NLS-1$
			FunctionDescriptor.of(C_INT, C_POINTER, C_UINT, C_POINTER, C_UINT, C_POINTER, C_UINT, C_POINTER, C_POINTER));

	static int SecKeychainAddGenericPassword(MemorySegment keychain, int serviceNameLength, MemorySegment serviceName, int accountNameLength, MemorySegment accountName, int passwordLength, MemorySegment passwordData, MemorySegment itemRef) {
		try {
			return (int) ADD_GENERIC_PASSWORD.invokeExact(keychain, serviceNameLength, serviceName, accountNameLength, accountName, passwordLength, passwordData, itemRef);
		} catch (Throwable e) {
			throw callFailed("SecKeychainAddGenericPassword", e); //$NON-NLS-1$
		}
	}

	private static final MethodHandle ITEM_MODIFY_ATTRIBUTES_AND_DATA = downcall(SECURITY, "SecKeychainItemModifyAttributesAndData", //$NON-NLS-1$
			FunctionDescriptor.of(C_INT, C_POINTER, C_POINTER, C_UINT, C_POINTER));

	static int SecKeychainItemModifyAttributesAndData(MemorySegment itemRef, MemorySegment attrList, int length, MemorySegment data) {
		try {
			return (int) ITEM_MODIFY_ATTRIBUTES_AND_DATA.invokeExact(itemRef, attrList, length, data);
		} catch (Throwable e) {
			throw callFailed("SecKeychainItemModifyAttributesAndData", e); //$NON-NLS-1$
		}
	}

	private static final MethodHandle ITEM_FREE_CONTENT = downcall(SECURITY, "SecKeychainItemFreeContent", //$NON-NLS-1$
			FunctionDescriptor.of(C_INT, C_POINTER, C_POINTER));

	static int SecKeychainItemFreeContent(MemorySegment attrList, MemorySegment data) {
		try {
			return (int) ITEM_FREE_CONTENT.invokeExact(attrList, data);
		} catch (Throwable e) {
			throw callFailed("SecKeychainItemFreeContent", e); //$NON-NLS-1$
		}
	}

	private static final MethodHandle CF_RELEASE = downcall(CORE_FOUNDATION, "CFRelease", //$NON-NLS-1$
			FunctionDescriptor.ofVoid(C_POINTER));

	static void CFRelease(MemorySegment object) {
		try {
			CF_RELEASE.invokeExact(object);
		} catch (Throwable e) {
			throw callFailed("CFRelease", e); //$NON-NLS-1$
		}
	}

	private KeychainBindings() {
	}

	/**
	 * Loads the native frameworks, which happens in the static initializer of this
	 * class. Reading a compile-time constant like {@link #noErr} would not do that.
	 */
	static void load() {
		// nothing to do, calling this method initializes the class
	}

	private static MethodHandle downcall(SymbolLookup library, String symbol, FunctionDescriptor descriptor) {
		return LINKER.downcallHandle(library.findOrThrow(symbol), descriptor);
	}

	private static SecurityException callFailed(String function, Throwable cause) {
		if (cause instanceof Error error) {
			throw error;
		}
		if (cause instanceof SecurityException securityException) {
			return securityException;
		}
		return new SecurityException("Call to " + function + " failed", cause); //$NON-NLS-1$ //$NON-NLS-2$
	}
}
