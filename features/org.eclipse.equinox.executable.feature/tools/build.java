/*******************************************************************************
 * Copyright (c) 2000, 2026 IBM Corporation and others.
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
 *     Kevin Cornell (Rational Software Corporation)
 *     Martin Oberhuber (Wind River) - [176805] Support building with gcc and debug
 *     Hannes Wellmann - Convert build shell scripts into plain Java script
 *******************************************************************************/

/// Use:
/// ```
/// java build.java [install] [<optional switches>] [clean]
/// ```
///
/// where the optional switches are:
/// - `-os <DEFAULT_OS>` - targeted operating system (`linux`, `macosx`, `win32`)
/// - `-ws <DEFAULT_WS>` - targeted windowing system (`gtk`, `cocoa`, `win32`)
/// - `-arch <DEFAULT_OS_ARCH>` - targeted CPU architecture (`aarch64`, `x86_64`,
///   ...)
/// - `-java <JAVA_HOME>` - location of a Java SDK for JNI headers and libraries
/// - `-output <PROGRAM_OUTPUT>` - executable filename (`eclipse` or
///   `eclipse.exe`)
///
/// All other arguments are directly passed to the `make` program. This script
/// can also be invoked with the `clean` argument.
///
/// Examples:
/// ```
/// java build.java clean
/// java build.java install -java C:\dev\java25 OPTFLAG=-g PICFLAG=-fpic
/// ```
///
void main(String[] args) throws Exception {
	var arguments = new Arguments(new ArrayList<>(Arrays.asList(args)));

	String osId = arguments.get("-os").orElse(null);
	var os = OperatingSystem.fromID(osId);
	String ws = arguments.get("-ws").orElse(null);
	if (os == null && ws == null) {
		os = OperatingSystem.autoDetect();
	}
	if (ws == null) {
		ws = os.defaultWindowingSystem;
	} else if (os == null) {
		os = OperatingSystem.ofWindowSystem(ws);
	}
	String arch = arguments.get("-arch") //
			.orElseGet(this::autoDetectCPUArchitecture);
	String programOutput = arguments.get("-output") //
			.orElse("eclipse" + (os == OperatingSystem.WINDOWS ? ".exe" : ""));
	String javaHome = arguments.get("-java") //
			.orElse(System.getProperty("java.home"));
	boolean install = arguments.remaining().remove("install");
	boolean clean = arguments.remaining().remove("clean");

	Map<String, String> environment = new HashMap<>();
	environment.put("PROGRAM_OUTPUT", programOutput);
	environment.put("DEFAULT_OS", os.identifier);
	environment.put("DEFAULT_WS", ws);
	environment.put("DEFAULT_OS_ARCH", arch);
	environment.put("JAVA_HOME", javaHome);

	String makeTool = (os == OperatingSystem.WINDOWS) ? "nmake" : "make";
	List<String> makeCommand = List.of(makeTool, "-f", switch (os) {
	case LINUX -> "make_linux.mak";
	case MACOS -> "make_cocoa.mak";
	case WINDOWS -> "make_win64.mak";
	});

	Path workingDir = osWorkingDirectory(ws);

	if (clean) {
		IO.println("Cleaning working directory: " + workingDir);
		clean(workingDir, programOutput);
		IO.println();
		if (!install && arguments.remaining().isEmpty()) {
			return; // clean only invocation
		}
	}

	IO.println("Building Equinox launcher binaries with " + String.join(" ", makeCommand));
	IO.println("  at " + workingDir);
	IO.println("  for OS: " + os.identifier + ", WS: " + ws + ", ARCH: " + arch);
	IO.println("  using JDK headers at: " + javaHome);

	List<String> commands = new ArrayList<>(arguments.remaining());
	if (install) { // install implies the 'all' target
		commands.addFirst("all");
	}
	commands.addAll(0, makeCommand);

	if (os == OperatingSystem.WINDOWS) {
		Path msvcVarsallBat = findVisualStudioVarsallScript();
		String targetArch = switch (arch) {
		case "x86_64" -> "amd64"; // amd64 is an alias for x64 also used by PROCESSOR_ARCHITECTURE
		case "aarch64" -> "arm64";
		default -> throw new IllegalArgumentException("Unsupported target architecture: " + arch);
		};
		String cpuArch = System.getenv("PROCESSOR_ARCHITECTURE");
		if (!cpuArch.equalsIgnoreCase(targetArch)) {
			targetArch = cpuArch + "_" + targetArch; // cross compile
		}
		commands.addAll(0, List.of("cmd.exe", "/c", msvcVarsallBat.toString(), targetArch, "&&"));
	}

	ProcessBuilder makeProcess = new ProcessBuilder(commands).directory(workingDir.toFile()).inheritIO();
	makeProcess.environment().putAll(environment);
	Process compileProcess = makeProcess.start();
	compileProcess.waitFor(5, TimeUnit.MINUTES);
	int exitValue = compileProcess.exitValue();
	if (exitValue != 0) {
		throw new IllegalStateException("Compile process terminated with error code: " + exitValue);
	}
	if (install) {
		Path binariesDir = getEnvPath("BINARIES_DIR").orElse(workingDir.resolve("../../../../../equinox.binaries"))
				.normalize().toAbsolutePath();
		Path defaultExePath = Path.of("org.eclipse.equinox.executable", "bin", ws, os.identifier, arch);
		if (os == OperatingSystem.MACOS) {
			defaultExePath = defaultExePath.resolve("Eclipse.app/Contents/MacOS");
		}
		Path exeOutputDir = getEnvPath("EXE_OUTPUT_DIR").orElse(binariesDir.resolve(defaultExePath));
		String defaultLauncherLibPath = "org.eclipse.equinox.launcher." + ws + "." + os.identifier + "." + arch;
		Path libOutputDir = getEnvPath("LIB_OUTPUT_DIR").orElse(binariesDir.resolve(defaultLauncherLibPath));

		IO.println("Installing built binaries");
		IO.println("  Executable(s): " + exeOutputDir);
		IO.println("  Library      : " + libOutputDir);

		moveFileInto(workingDir.resolve(programOutput), exeOutputDir);
		if (os == OperatingSystem.WINDOWS) {
			moveFileInto(workingDir.resolve(programOutput.replace(".exe", "c.exe")), exeOutputDir);
		}
		Files.createDirectories(libOutputDir);
		try (Stream<Path> libraryFiles = libraryFiles(libOutputDir);) {
			for (Path libraryFile : (Iterable<Path>) libraryFiles::iterator) {
				Files.delete(libraryFile);
			}
		}
		try (Stream<Path> libraryFiles = libraryFiles(workingDir);) {
			for (Path libraryFile : (Iterable<Path>) libraryFiles::iterator) {
				Files.move(libraryFile, libOutputDir.resolve(libraryFile.getFileName()));
			}
		}
		clean(workingDir, programOutput);
	}
}

record Arguments(List<String> remaining) {

	public Optional<String> get(String key) {
		for (int i = 1; i < remaining.size(); i++) {
			if (key.equals(remaining.get(i - 1))) {
				String value = remaining.get(i);
				remaining.remove(i);
				remaining.remove(i - 1);
				return Optional.of(value);
			}
		}
		return Optional.empty();
	}
}

enum OperatingSystem {
	LINUX("linux", "gtk"), MACOS("macosx", "cocoa"), WINDOWS("win32", "win32");

	final String identifier;
	final String defaultWindowingSystem;

	OperatingSystem(String identifier, String defaultWindowingSystem) {
		this.identifier = Objects.requireNonNull(identifier);
		this.defaultWindowingSystem = Objects.requireNonNull(defaultWindowingSystem);
	}

	static OperatingSystem fromID(String id) {
		if (id == null) { // id may be null
			return null;
		}
		return Arrays.stream(OperatingSystem.values()).filter(os -> os.identifier.equals(id)) //
				.findFirst().orElseThrow(() -> new NoSuchElementException("No OS found with id: " + id));
	}

	static OperatingSystem ofWindowSystem(String ws) {
		return Arrays.stream(OperatingSystem.values()).filter(o -> o.defaultWindowingSystem.equals(ws)) //
				.findFirst().orElseThrow(() -> new NoSuchElementException("No default OS for WS: " + ws));
	}

	static OperatingSystem autoDetect() {
		String osName = System.getProperty("os.name").toLowerCase(Locale.ROOT);
		if (osName.startsWith("linux")) {
			return LINUX;
		} else if (osName.startsWith("mac os")) {
			return MACOS;
		} else if (osName.startsWith("windows")) {
			return WINDOWS;
		} else {
			throw new IllegalStateException(
					"Failed to determine OS from name <" + osName + ">. Specify -os or -ws arguments explicity");
		}
	}
}

String autoDetectCPUArchitecture() {
	String arch = System.getProperty("os.arch");
	// For possible values see:
	// https://github.com/apache/commons-lang/blob/0745c26dac9ac76086f10c302d252a71bf4a68c5/src/main/java/org/apache/commons/lang3/ArchUtils.java#L103-L137
	return switch (arch) {
	case "aarch64" -> "aarch64";
	case "amd64", "x86_64" -> "x86_64";
	case "ppc64", "ppc64le", "power64" -> "ppc64le";
	case "riscv64", "loongarch64" -> arch;
	default -> throw new IllegalArgumentException("Unsupported arch: " + arch);
	};
}

static final Path VERSION_MAKE_FILE = Path.of("library", "make_version.mak");

Path osWorkingDirectory(String ws) throws URISyntaxException, IOException {
	Path initialWorkingDirectory = Path.of(".").toRealPath();
	Path searchDirectory = initialWorkingDirectory;
	for (int i = 0; i < 2; i++) {
		Path makeFile = searchDirectory.resolve(VERSION_MAKE_FILE);
		if (Files.isRegularFile(makeFile)) {
			return makeFile.getParent().resolve(ws);
		}
		searchDirectory = searchDirectory.getParent();
	}
	throw new IllegalStateException("Failed to determine source directory from " + initialWorkingDirectory);
}

static final List<String> DELETED_EXTENSIONS = List.of(".o", ".obj", ".exp", ".res", ".lib", ".exe", ".so", ".dll");

void clean(Path workingDir, String programOutput) throws IOException {
	try (DirectoryStream<Path> entries = Files.newDirectoryStream(workingDir, file -> {
		String filename = file.getFileName().toString();
		return filename.equals(programOutput) || DELETED_EXTENSIONS.stream().anyMatch(filename::endsWith);
	})) {
		for (Path path : entries) {
			if (Files.isRegularFile(path)) {
				Files.delete(path);
			}
		}
	}
}

Path moveFileInto(Path file, Path targetDir) throws IOException {
	Files.createDirectories(targetDir);
	return Files.move(file, targetDir.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
}

Stream<Path> libraryFiles(Path workingDir) throws IOException {
	return Files.list(workingDir).filter(file -> {
		String name = file.getFileName().toString();
		return name.startsWith("eclipse_") && (name.endsWith(".so") || name.endsWith(".dll"));
	}).filter(Files::isRegularFile);
}

String getEnvOrDefault(String name, String defaultValue) {
	String value = System.getenv(name);
	return value != null ? value : defaultValue;
}

Optional<Path> getEnvPath(String name) {
	return Optional.ofNullable(System.getenv(name)).map(Path::of);
}

static final Path VC_VARSALL_BAT = Path.of("VC/Auxiliary/Build/vcvarsall.bat");

Path findVisualStudioVarsallScript() {
	Path msvcHome = Optional.ofNullable(System.getenv("MSVC_HOME")).map(Path::of).orElse(null);
	if (msvcHome == null) {
		String version = getEnvOrDefault("MSVC_VERSION", "auto");
		String edition = getEnvOrDefault("MSVC_EDITION", "auto");
		msvcHome = Stream.of(System.getenv("ProgramFiles"), System.getenv("ProgramFiles(x86)")).map(Path::of)
				.map(p -> p.resolve("Microsoft Visual Studio")) //
				.mapMulti(appendPaths(version, "18", "2022", "2019")) //
				.mapMulti(appendPaths(edition, "Community", "Enterprise", "Professional", "BuildTools")) //
				.filter(Files::isDirectory).filter(path -> {
					if (!Files.isRegularFile(path.resolve(VC_VARSALL_BAT))) {
						System.err.println("Visual Studio '" + path + "' is bad: 'vcvarsall.bat' not found");
						return false;
					}
					return true;
				}).findFirst().orElseThrow(() -> new IllegalStateException(
						"Microsoft Visual Studio not found (for edition=" + edition + " version=" + version + ")"));
	}
	Path msvcVarsall = msvcHome.resolve(VC_VARSALL_BAT);
	if (!Files.isRegularFile(msvcVarsall)) {
		System.err.println("WARNING: Microsoft Visual Studio vcvarsall.bat not found in: " + msvcHome);
	} else {
		IO.println("Selected Visual Studio '" + msvcHome + "'.");
	}
	return msvcVarsall;
}

BiConsumer<Path, Consumer<Path>> appendPaths(String value, String... autoPaths) {
	return (basePath, downStream) -> {
		if (value.equals("auto")) {
			Arrays.stream(autoPaths).map(basePath::resolve).forEach(downStream);
		} else {
			downStream.accept(basePath.resolve(value));
		}
	};
}
