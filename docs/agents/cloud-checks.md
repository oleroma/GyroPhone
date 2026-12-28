# Checks in the cloud container

The cloud container blocks Google Maven (dl.google.com), so the Android app can't be built there; real builds run on Olex's PC. What does work:

- **Core JVM tests**: a scratch Gradle project outside the repo with `include(":core")`, `project(":core").projectDir = file("<repo>/core")`, the repo's `gradle/libs.versions.toml` as the `libs` catalog, `mavenCentral()` and `gradlePluginPortal()`, and a root build applying kotlin-jvm and kotlin-serialization with `apply false`. Then `gradle :core:test --no-daemon`. Maven Central sometimes answers 429: retry after a pause.
- **Companion tests**: install the .NET 10 SDK, then `dotnet test companion/GyroPhone.Companion.Linux.slnf -c Release` (Protocol, Host and their tests; the Windows projects need Windows).
- **Tray compile check** (compiles only, can't run): the distro's dotnet lacks the WindowsDesktop SDK, so install Microsoft's with `dotnet-install.sh --channel 10.0 --install-dir /opt/dotnet-ms`, then `DOTNET_ROOT=/opt/dotnet-ms PATH=/opt/dotnet-ms:$PATH dotnet build companion/src/GyroPhone.Tray -c Release -o <scratch>` (EnableWindowsTargeting is on).
- **Tray drawing tests** (`companion/tests/GyroPhone.Tray.Tests`): build them as above, then in their `bin/Release/net10.0-windows` set every `*.runtimeconfig.json`'s frameworks to `Microsoft.NETCore.App` alone and run `dotnet test <that folder>/GyroPhone.Tray.Tests.dll`. The drawing code runs without WinForms, so they pass on Linux as on Windows.
- **App type check without UI**: a `:lite` kotlin-jvm module whose sources are `app/src/main/java` minus `**/ui/**` and `**/service/**`, depending on `project(":core")`, kotlinx-coroutines-core and `compileOnly("org.robolectric:android-all:16-robolectric-13921718")` (not the `-instrumented` variant). It leaves out the UI; the harness below has it.
- **Diagnostics tool**: `python3 -m pytest tools/diag`.

## Compose Desktop harness: the whole app, with pictures

A scratch project in `build/desk` (gitignored) compiles `core/` and all of `app/src/main/java`, `ui/` included, against Compose Desktop, and renders composables to PNG. It finds type errors in Compose code and shows how a screen looks. It is no Android build: only the PC build or CI proves that one. If the container has no `build/desk`, make it:

- **Gradle**: the system `gradle`, not the wrapper. `settings.gradle.kts` uses the repo's `gradle/libs.versions.toml` as `libs`, includes `:core` from the repo and `:ui`, and lists Maven Central's mirror `https://maven-central.storage-download.googleapis.com/maven2/` before `mavenCentral()` and `gradlePluginPortal()`. The first run downloads; after it pass `--offline`.
- **`:ui`**: kotlin-jvm with the serialization and Compose compiler plugins. Dependencies: `project(":core")`, Compose Desktop (`org.jetbrains.compose` `ui-desktop`, `foundation-desktop`, `material3-desktop`), `skiko-awt-runtime-linux-x64` and `org.robolectric:android-all` for the Android classes.
- **Sources**: a `Sync` task copies the app's sources into the build folder and swaps the few calls desktop lacks (the native canvas, `collectAsStateWithLifecycle`, `Dialog`, the system fonts) for stand-ins.
- **Stubs** (`build/desk/stubs`): small Kotlin files with the Android and AndroidX parts Compose Desktop lacks (`R`, activity results, view interop, window). When the app uses a new one, add its stub there, never to the app.
- **Type check**: `gradle --offline :ui:compileKotlin --console=plain -q`; lines starting `e:` are errors.
- **Pictures**: `:ui:installDist`, then run `ui/build/install/ui/bin/ui <case>`. Each case in `ui/src/Main.kt` renders a composable to a PNG in `$SHOTS`. Dialog windows and text drawn on Android's native canvas don't render: render the dialog's content instead.

Keep every scratch project and output under `build/`.
