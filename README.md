# cApStAn Customizer for OmegaT

An OmegaT 5.7.x plugin suite for distributing, updating, and maintaining standardized OmegaT customizations (plugins, settings, preference keys, scripts, and other configuration files) across translator workstations.

## Architecture & Modules

The repository is organized into three Gradle subprojects:

| Module | Artifact | Role |
| :--- | :--- | :--- |
| `bootstrap` | `customizer-bootstrap.jar` | Lightweight OmegaT plugin installed in `plugins/`. Registers the **Tools → cApStAn Customization** menu, manages `customizer-core.jar` downloads/updates, and runs `CleanupHelper` on exit to apply staged plugin JAR changes. |
| `core` | `customizer-core.jar` | Update engine loaded dynamically by `bootstrap` from `capstan_customizer/customizer-core.jar`. Fetches `manifest.ini`, resolves streams and inheritance, merges config files, stages plugin JARs, and provides the Settings, Log, and About dialogs. |
| `manifest-builder` | `manifest-builder.jar` | Standalone desktop GUI for customization maintainers to scan an OmegaT configuration folder, manage streams/overrides/removals, pick `omegat.prefs` keys, sync to a repository folder (or export ZIP), and commit/push with Git. |

### 1. Bootstrap (`customizer-bootstrap.jar`)

- Placed in `<omegat-install>/plugins/` or `<omegat-config>/plugins/`.
- Compares `Implementation-Version` between `<omegat-install>/capstan_customizer/customizer-core.jar` and `<omegat-config>/capstan_customizer/customizer-core.jar` and loads whichever is newer.
- If `customizer-core.jar` is missing, downloads it automatically from the configured core URL (`file://`, `http://`, or `https://`).
- On OmegaT shutdown, spawns a detached `CleanupHelper` process using OmegaT's own JRE to wait for the OmegaT PID to exit and execute queued `MOVE`/`DELETE` operations from `pending_plugin_ops.txt` (avoiding JAR file-lock errors on Windows).

### 2. Core (`customizer-core.jar`)

- Reads `manifest.ini` and resolves the active stream (including `inherits` chains).
- Supports three file sync strategies:
  - `strict`: Always restores the file if its local SHA-256 differs from the manifest.
  - `tracked`: Updates the file only when the manifest's SHA-256 changes (preserves local edits between releases).
  - `merge`: Merges remote entries into existing local configuration files (`omegat.prefs`, `omegat.autotext`, and `finder.xml`) without overwriting unrelated user settings.
- Stages plugin JAR additions/removals for `CleanupHelper` and scans for conflicting plugin JARs (`PluginConflictScanner`).
- Supports three update modes in **Tools → cApStAn Customization → Settings**:
  - **Check and update silently** (default)
  - **Check and notify**
  - **Disabled (manual check only)**
- Checks for other running OmegaT instances before applying changes, and prompts to close an open project when non-JAR configuration files need updating.

### 3. Manifest Builder (`manifest-builder.jar`)

- Standalone Swing application (bundled with FlatLaf light/dark themes) for preparing and maintaining customization repositories.
- Scans a local OmegaT configuration folder and compares it against a repository's `manifest.ini`.
- Supports multi-stream management (`New…`, `Duplicate…`, `Delete`, `Inherits`), per-key `omegat.prefs` selection, OS-specific file mappings (`@`), stream overrides, file removals (`-`), live `manifest.ini` preview, pending-changes diff, repository folder sync, ZIP export, and Git status/commit/push via the system `git` CLI.

## Building from Source

Requires **JDK 11+** and a local OmegaT 5.7.x installation (for compile-time dependencies).

Set `omegatDir` in `gradle.properties` or pass it on the command line:

```bash
./gradlew :bootstrap:jar :core:jar :manifest-builder:jar -PomegatDir=/path/to/OmegaT
```

Optional version properties:

```bash
./gradlew :bootstrap:jar :core:jar :manifest-builder:jar \
  -PomegatDir=/path/to/OmegaT \
  -PbootstrapVersion=0.2.0 \
  -PcoreVersion=0.2.0 \
  -PdistVersion=0.2.0
```

Built JARs are written to:

- `bootstrap/build/libs/customizer-bootstrap.jar`
- `core/build/libs/customizer-core.jar`
- `manifest-builder/build/libs/manifest-builder.jar`

## Command-Line Usage

### Running Customization Updates via OmegaT CLI / Headless Mode

The plugin reads JVM `-D` system properties when OmegaT starts, allowing automated or scripted updates without GUI prompts:

| Property | Default | Description |
| :--- | :--- | :--- |
| `-Dcapstan.update=true` | `false` | Runs the customizer in console/headless mode on startup. |
| `-Dcapstan.reinstall=true` | `false` | Forces re-download and reinstall of all files in the stream (ignoring local hashes). |
| `-Dcapstan.stream=<name>` | Saved preference (`default`) | Overrides the customization stream for this run. |
| `-Dcapstan.core.url=<url>` | Saved preference / built-in default | Overrides the download URL for `customizer-core.jar` (`http://`, `https://`, or `file://`). |
| `-Dcapstan.removeConflicts=true` | `false` | In console/headless mode, automatically queues removable conflicting plugin JARs for deletion. |

#### Examples

Run a silent console update using a specific stream:

```bash
java -Dcapstan.update=true \
     -Dcapstan.stream=default \
     -jar /path/to/OmegaT/OmegaT.jar --config-dir=/path/to/omegat-config
```

Force a full reinstall and automatically remove conflicting plugins:

```bash
java -Dcapstan.update=true \
     -Dcapstan.reinstall=true \
     -Dcapstan.removeConflicts=true \
     -jar /path/to/OmegaT/OmegaT.jar --config-dir=/path/to/omegat-config
```

Test a local `customizer-core.jar` build:

```bash
java -Dcapstan.core.url=file:///tmp/customizer-core.jar \
     -jar /path/to/OmegaT/OmegaT.jar
```

### Running Manifest Builder from the Command Line

Launch the standalone fat JAR directly:

```bash
java -jar manifest-builder/build/libs/manifest-builder.jar
```

## Installation

1. Copy `customizer-bootstrap.jar` into `<omegat-config>/plugins/` (per-user) or `<omegat-install>/plugins/` (system-wide).
2. Optionally pre-bundle `customizer-core.jar` in `<omegat-install>/capstan_customizer/` (otherwise `bootstrap` downloads it automatically on first startup).
3. Start OmegaT and open **Tools → cApStAn Customization** to check for updates, adjust settings, or view the update log (`<omegat-config>/capstan_customizer/customizer.log`).
