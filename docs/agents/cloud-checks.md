# Checks in the cloud container

The cloud container blocks Google Maven (dl.google.com), so the Android app can't be built there; real builds run on Olex's PC. What does work:

- **Core JVM tests**: a scratch Gradle project outside the repo with `include(":core")`, `project(":core").projectDir = file("<repo>/core")`, the repo's `gradle/libs.versions.toml` as the `libs` catalog, `mavenCentral()` and `gradlePluginPortal()`, and a root build applying kotlin-jvm and kotlin-serialization with `apply false`. Then `gradle :core:test --no-daemon`. Maven Central sometimes answers 429: retry after a pause.
- **Companion tests**: install the .NET 10 SDK, then `dotnet test companion/GyroPhone.Companion.Linux.slnf -c Release` (Protocol, Host and their tests; the Windows projects need Windows).
- **Tray compile check** (compiles only, can't run): the distro's dotnet lacks the WindowsDesktop SDK, so install Microsoft's with `dotnet-install.sh --channel 10.0 --install-dir /opt/dotnet-ms`, then `DOTNET_ROOT=/opt/dotnet-ms PATH=/opt/dotnet-ms:$PATH dotnet build companion/src/GyroPhone.Tray -c Release -o <scratch>` (EnableWindowsTargeting is on).
- **Tray drawing tests** (`companion/tests/GyroPhone.Tray.Tests`): build them as above, then in their `bin/Release/net10.0-windows` set every `*.runtimeconfig.json`'s frameworks to `Microsoft.NETCore.App` alone and run `dotnet test <that folder>/GyroPhone.Tray.Tests.dll`. The drawing code runs without WinForms, so they pass on Linux as on Windows.
- **App type check without UI**: a `:lite` kotlin-jvm module whose sources are `app/src/main/java` minus `**/ui/**` and `**/service/**`, depending on `project(":core")`, kotlinx-coroutines-core and `compileOnly("org.robolectric:android-all:16-robolectric-13921718")` (not the `-instrumented` variant). Compose and AndroidX files are checked only by the PC build.
- **Diagnostics tool**: `python3 -m pytest tools/diag`.

Keep every scratch project and output under `build/`.
