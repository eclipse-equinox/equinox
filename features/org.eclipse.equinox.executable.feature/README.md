# The Equinox executable and launcher library

This feature contains the Equinox launcher executables and the launcher bundle with its fragments, used to start Equinox based applications such as Eclipse.
It also hosts the native C sources and scripts that build these binaries for all supported platforms.

The _launcher executable_ is the program that starts the application, for example `eclipse.exe` on Windows or `eclipse` on Linux and macOS.
The _launcher library_ (`eclipse_*.dll`, `eclipse_*.so`) holds the native code called from [`org.eclipse.equinox.launcher.JNIBridge`](../../bundles/org.eclipse.equinox.launcher/src/org/eclipse/equinox/launcher/JNIBridge.java).

# Building the native binaries

## Required software

- All platforms:
  A JDK, whose C headers are compiled against.
  By default the JDK running the `build.java` script is used.
  The Equinox binaries are currently built with JDK 25, but usally later versions are suitable too.
- Windows: 
  _Microsoft_ `Visual C++ 2022` or later; the `Community Edition` of `Visual Studio` or the `C++ (MSVC) Build Tools` are sufficient.
- Linux: 
  The GTK development files, for example the `libgtk-3-dev` package.
- macOS:
  The `Command Line Tools` of `Xcode`.

## Running the build

Run from the this projects directory
```
java tools/build.java clean install
```

With the `install` target the built binaries are also copied into a clone of [`equinox.binaries`](https://github.com/eclipse-equinox/equinox.binaries.git) that is expected to be co-located to this repository.
This is required for the Maven build and the `equinox.launcher.tests`.
Set `BINARIES_DIR` to use a `equinox.binaries` clone at another location, or `EXE_OUTPUT_DIR` and `LIB_OUTPUT_DIR` to set the target directories directly.

When ommiting the `clean` argument, existing built artifacts are retained and not deleted and rebuilt.

To only built all binaries, without installing them, run
```
java tools/build.java clean all
```

From within Eclipse, `build.java` can also be _Run_ as plain `Java Application` and the desired program arguments are set in the created configuration (e.g. `clean install`).

See the build script and make files for further options.

### Cross compilation

Some platforms can build for another CPU architecture by passing `-arch <target-arch>`, provided the tools for that architecture are installed.
For example, on an `x86_64` Windows machine `java tools/build.java -arch aarch64 -java <path-to-arm-jdk>` builds the binaries for Windows on ARM.
