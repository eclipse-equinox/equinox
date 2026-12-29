This feature contains the Equinox launcher executables and the launcher bundle with its fragments, used to start Equinox based applications such as Eclipse.
It also hosts the native C sources and scripts that build these binaries for all supported platforms.

The _launcher executable_ is the program that starts the application, for example `eclipse.exe` on Windows or `eclipse` on Linux and macOS.
The _launcher library_ (`eclipse_*.dll`, `eclipse_*.so`) holds the native code called from [`org.eclipse.equinox.launcher.JNIBridge`](../../bundles/org.eclipse.equinox.launcher/src/org/eclipse/equinox/launcher/JNIBridge.java).

# Building the native binaries

## Required software

- All platforms: a JDK, whose C headers are compiled against. It is taken from `JAVA_HOME` (on macOS from `/usr/libexec/java_home` if `JAVA_HOME` is not set). The official binaries are built with JDK 25.
- Windows: Microsoft Visual C++ 2022 or later; the Visual Studio Community Edition is sufficient.
- Linux: the GTK development files, for example the `libgtk-3-dev` package.
- macOS: the Xcode Command Line Tools.

## Running the build

Run the build script in the `library/<window-system>` directory for your platform:
- Linux and macOS: `./build.sh`
- Windows: `.\build.bat`

On macOS the script builds for `x86_64` unless told otherwise, so on Apple Silicon run `./build.sh -arch aarch64`.

Add `install` (for example `./build.sh install`) to also copy the binaries into a clone of [`equinox.binaries`](https://github.com/eclipse-equinox/equinox.binaries.git) next to this repository.
This is required for the Maven build and the `equinox.launcher.tests`.
Set `BINARIES_DIR` to use a clone in another location, or `EXE_OUTPUT_DIR` and `LIB_OUTPUT_DIR` to set the target directories directly.

In Eclipse with M2E, the launch configuration `Build-Equinox-native-binaries-for-running-platform` in the [`org.eclipse.equinox.launcher`](../../bundles/org.eclipse.equinox.launcher) project builds and installs the binaries for the running platform in one step.

See the build scripts and make files for further options.

### Cross compilation

Some platforms can build for another CPU architecture by passing `-arch <target-arch>`, provided the tools for that architecture are installed.
For example, on an `x86_64` Windows machine `build.bat -arch aarch64 -java <path-to-arm-jdk>` builds the binaries for Windows on ARM.
