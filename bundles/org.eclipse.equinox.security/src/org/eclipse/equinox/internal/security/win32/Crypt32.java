/*******************************************************************************
 * Copyright (c) 2026 vogella GmbH and others.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *     Lars Vogel - initial version
 *******************************************************************************/
package org.eclipse.equinox.internal.security.win32;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemoryLayout.PathElement;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.VarHandle;
import java.nio.charset.StandardCharsets;

/**
 * Calls the Windows data protection API (DPAPI) in {@code crypt32.dll} through
 * {@link java.lang.foreign}.
 */
final class Crypt32 {

	/** {@code DATA_BLOB} on 64-bit Windows: a {@code DWORD} length and a {@code BYTE*}. */
	private static final StructLayout DATA_BLOB = MemoryLayout.structLayout( //
			ValueLayout.JAVA_INT.withName("cbData"), //$NON-NLS-1$
			MemoryLayout.paddingLayout(4), //
			ValueLayout.ADDRESS.withName("pbData")); //$NON-NLS-1$
	private static final long CB_DATA = DATA_BLOB.byteOffset(PathElement.groupElement("cbData")); //$NON-NLS-1$
	private static final long PB_DATA = DATA_BLOB.byteOffset(PathElement.groupElement("pbData")); //$NON-NLS-1$

	private static final String GET_LAST_ERROR = "GetLastError"; //$NON-NLS-1$
	private static final StructLayout CAPTURE_STATE = Linker.Option.captureStateLayout();
	private static final VarHandle LAST_ERROR = CAPTURE_STATE.varHandle(PathElement.groupElement(GET_LAST_ERROR));

	private static final MethodHandle CRYPT_PROTECT_DATA;
	private static final MethodHandle CRYPT_UNPROTECT_DATA;
	private static final MethodHandle LOCAL_FREE;

	static {
		Linker linker = Linker.nativeLinker();
		SymbolLookup crypt32 = SymbolLookup.libraryLookup("crypt32", Arena.global()); //$NON-NLS-1$
		SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32", Arena.global()); //$NON-NLS-1$
		// both: (DATA_BLOB*, LPCWSTR or LPWSTR*, DATA_BLOB*, PVOID, PROMPTSTRUCT*, DWORD, DATA_BLOB*) -> BOOL
		FunctionDescriptor signature = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
				ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
				ValueLayout.JAVA_INT, ValueLayout.ADDRESS);
		Linker.Option lastError = Linker.Option.captureCallState(GET_LAST_ERROR);
		CRYPT_PROTECT_DATA = linker.downcallHandle(crypt32.findOrThrow("CryptProtectData"), signature, //$NON-NLS-1$
				lastError);
		CRYPT_UNPROTECT_DATA = linker.downcallHandle(crypt32.findOrThrow("CryptUnprotectData"), signature, //$NON-NLS-1$
				lastError);
		LOCAL_FREE = linker.downcallHandle(kernel32.findOrThrow("LocalFree"), //$NON-NLS-1$
				FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
	}

	private Crypt32() {
	}

	/**
	 * Encrypts {@code data} for the current Windows user.
	 *
	 * @see <a href=
	 *      "https://learn.microsoft.com/en-us/windows/win32/api/dpapi/nf-dpapi-cryptprotectdata">CryptProtectData</a>
	 * @throws SecurityException if the call fails
	 */
	static byte[] protectData(byte[] data, String description) {
		try (Arena arena = Arena.ofConfined()) {
			MemorySegment input = allocateBlob(arena, data);
			MemorySegment output = arena.allocate(DATA_BLOB);
			MemorySegment state = arena.allocate(CAPTURE_STATE);
			int ok = (int) CRYPT_PROTECT_DATA.invokeExact(state, input,
					arena.allocateFrom(description, StandardCharsets.UTF_16LE), MemorySegment.NULL,
					MemorySegment.NULL, MemorySegment.NULL, 0, output);
			// the plain text was copied to native memory, do not leave it there
			input.get(ValueLayout.ADDRESS, PB_DATA).reinterpret(data.length).fill((byte) 0);
			return readOutput("CryptProtectData", ok, state, output, false); //$NON-NLS-1$
		} catch (SecurityException e) {
			throw e;
		} catch (Throwable e) {
			throw new SecurityException("Call to CryptProtectData failed", e); //$NON-NLS-1$
		}
	}

	/**
	 * Decrypts {@code data} that {@link #protectData(byte[], String)} encrypted
	 * for the current Windows user.
	 *
	 * @see <a href=
	 *      "https://learn.microsoft.com/en-us/windows/win32/api/dpapi/nf-dpapi-cryptunprotectdata">CryptUnprotectData</a>
	 * @throws SecurityException if the call fails
	 */
	static byte[] unprotectData(byte[] data) {
		try (Arena arena = Arena.ofConfined()) {
			MemorySegment input = allocateBlob(arena, data);
			MemorySegment output = arena.allocate(DATA_BLOB);
			MemorySegment state = arena.allocate(CAPTURE_STATE);
			int ok = (int) CRYPT_UNPROTECT_DATA.invokeExact(state, input, MemorySegment.NULL, MemorySegment.NULL,
					MemorySegment.NULL, MemorySegment.NULL, 0, output);
			return readOutput("CryptUnprotectData", ok, state, output, true); //$NON-NLS-1$
		} catch (SecurityException e) {
			throw e;
		} catch (Throwable e) {
			throw new SecurityException("Call to CryptUnprotectData failed", e); //$NON-NLS-1$
		}
	}

	private static MemorySegment allocateBlob(Arena arena, byte[] data) {
		MemorySegment blob = arena.allocate(DATA_BLOB);
		blob.set(ValueLayout.JAVA_INT, CB_DATA, data.length);
		blob.set(ValueLayout.ADDRESS, PB_DATA, arena.allocateFrom(ValueLayout.JAVA_BYTE, data));
		return blob;
	}

	/**
	 * Copies the buffer DPAPI allocated for the result and releases it with
	 * {@code LocalFree}, wiping it first if it holds plain text.
	 */
	private static byte[] readOutput(String function, int ok, MemorySegment state, MemorySegment output,
			boolean wipe) throws Throwable {
		if (ok == 0) {
			int error = (int) LAST_ERROR.get(state, 0L);
			throw new SecurityException(String.format("%s failed with error 0x%08X", function, error)); //$NON-NLS-1$
		}
		MemorySegment buffer = output.get(ValueLayout.ADDRESS, PB_DATA)
				.reinterpret(Integer.toUnsignedLong(output.get(ValueLayout.JAVA_INT, CB_DATA)));
		try {
			byte[] result = buffer.toArray(ValueLayout.JAVA_BYTE);
			if (wipe) {
				buffer.fill((byte) 0);
			}
			return result;
		} finally {
			LOCAL_FREE.invoke(buffer);
		}
	}
}
