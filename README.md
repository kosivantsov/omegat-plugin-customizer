# cApStAn Customizer for OmegaT

An OmegaT 5.7.x plugin and tooling suite for distributing, updating, and maintaining standardized OmegaT customizations (plugins, settings, preference keys, scripts, and other configuration files) across translator workstations.

## Architecture & Modules

The repository is organized into four Gradle subprojects:

| Module | Artifact | Role |
| :--- | :--- | :--- |
| `bootstrap` | `capstan-customizer-bootstrap.jar` | Lightweight OmegaT plugin installed in `plugins/`. Registers the **Tools → cApStAn Customization** menu (GUI mode only), manages `customizer-core.jar` downloads/updates, and runs `CleanupHelper` on exit to apply staged plugin JAR changes. |
| `core` | `customizer-core.jar` | Update engine loaded dynamically by `bootstrap` from `capstan_customizer/customizer-core.jar`. Fetches `manifest.ini`, resolves streams and inheritance, merges config files, stages plugin JARs, and provides the Settings, Log, and About dialogs. |
| `manifest-builder` | `manifest-builder.jar` | Standalone desktop GUI for customization maintainers to scan an OmegaT configuration folder, manage streams/overrides/removals/pinned repo files, pick `omegat.prefs` keys, sync to a repository folder (or export ZIP), and commit/push with Git. |
| `cli` | `customizer-cli.jar` | Standalone command-line tool to install, update, or reinstall customizations into an OmegaT configuration folder without launching OmegaT. |

### 1. Bootstrap (`capstan-customizer-bootstrap.jar`)

- Placed in `<omegat-install>/plugins/` or `<omegat-config>/plugins/`.
- Automatically disables itself when OmegaT runs in headless/console mode (`--mode=console-*`) so CLI translation/alignment jobs are never interrupted.
- Compares `Implementation-Version` between `<omegat-install>/capstan_customizer/customizer-core.jar` and `<omegat-config>/capstan_customizer/customizer-core.jar` and loads whichever is newer.
- On OmegaT shutdown, spawns a detached `CleanupHelper` process using OmegaT's own JRE to wait for the OmegaT PID to exit and execute queued `MOVE`/`DELETE` operations from `pending_plugin_ops.txt` (avoiding JAR file-lock errors on Windows).

### 2. Core (`customizer-core.jar`)

- Reads `manifest.ini` from `http(s)://`, `file://`, or public Git repositories and resolves the active stream (including `inherits` chains and `@` OS-specific mappings).
- Supports three file sync strategies:
  - `strict`: Always restores the file if its local SHA-256 differs from the manifest.
  - `tracked`: Updates the file only when the manifest's SHA-256 changes (preserves local edits between releases).
  - `merge`: Merges remote entries into existing local configuration files (`omegat.prefs`, `omegat.autotext`, and `finder.xml`) without overwriting unrelated user settings.
- Stages plugin JAR additions/removals for `CleanupHelper` and scans for conflicting plugin JARs (`PluginConflictScanner`), silently ignoring `<install>/plugins/customizer-bootstrap.jar` to preserve signed macOS/Windows distributions.

### 3. Manifest Builder (`manifest-builder.jar`)

- Standalone Swing application (with FlatLaf light/dark themes) for preparing and maintaining customization repositories.
- Supports multi-stream management, per-key `omegat.prefs` selection, OS-specific mappings (`@`), stream overrides, removals (`-`), pinning files to their existing repository version (**Keep repository version**), pending-changes diff, repository sync, ZIP export, and Git commit & push.

### 4. Standalone CLI (`customizer-cli.jar`)

- Standalone Java 11+ command-line tool that shares `bootstrap`'s repository syncer and `core`'s manifest/merger classes, with zero OmegaT runtime dependency.
- Defaults `--config-dir` to match the cApStAn OmegaT build (`capstanlqc/omegat`, branch `main-capstan`) and creates the directory if it does not exist:
  - **Linux / Unix**: `~/.omegat_capstan`
  - **macOS**: `~/Library/Preferences/OmegaT_cApStAn`
  - **Windows**: `~\AppData\Roaming\OmegaT_cApStAn`
- Checks for running OmegaT processes before modifying files (exits non-zero if OmegaT is open unless `--force` is passed).

## Building from Source

Requires **JDK 11+** and a local OmegaT 5.7.x installation (for `bootstrap` and `core` compile-time dependencies).

```bash
./gradlew dist -PomegatDir=/path/to/OmegaT
```

Optional properties: `-PbootstrapVersion=...`, `-PcoreVersion=...`, `-PdistVersion=...`, `-PdefaultRepoUrl=...`.

## Command-Line Usage

### Standalone CLI Updater (`customizer-cli.jar`)

Install or update using the default repository and default cApStAn config directory:

```bash
java -jar customizer-cli.jar
```

Provision a specific config folder and stream:

```bash
java -jar customizer-cli.jar \
     --config-dir /path/to/omegat-config \
     --repo https://cat.capstan.be/OmegaT/v572/ \
     --stream default
```

Preview planned changes without writing anything:

```bash
java -jar customizer-cli.jar --dry-run --stream default
```

Force a full reinstall (ignoring local hashes) or list available streams:

```bash
java -jar customizer-cli.jar --reinstall
java -jar customizer-cli.jar --list-streams --repo https://cat.capstan.be/OmegaT/v572/
```

| Option | Description |
| :--- | :--- |
| `--config-dir <path>` | Target OmegaT config directory (defaults to OS-specific cApStAn OmegaT config folder; created if missing). |
| `--repo <url>` | Customization repository URL (`http(s)://`, `file://`, or Git). |
| `--stream <name>` | Stream name to install (default: `default`). |
| `--reinstall` | Re-download and re-apply all files, ignoring local hashes. |
| `--dry-run` | Print planned additions/updates/removals without modifying any files. |
| `--list-streams` | Fetch `manifest.ini` and list all available streams. |
| `--force` | Bypass the running-OmegaT process check. |
| `-h`, `--help` | Show usage help. |

### OmegaT GUI Startup Overrides (`-D` JVM Properties)

When launching the OmegaT **GUI**, you can override plugin options for that session using JVM `-D` properties (note: these configure the plugin inside the GUI and do not launch OmegaT headlessly):

| Property | Description |
| :--- | :--- |
| `-Dcapstan.stream=<name>` | Overrides the customization stream for this session. |
| `-Dcapstan.core.url=<url>` | Overrides the repository/URL used to locate `customizer-core.jar`. |
| `-Dcapstan.update=true` | Runs the startup check non-interactively (suppressing plugin confirmation dialogs). |
| `-Dcapstan.reinstall=true` | Used with `-Dcapstan.update=true` to force a full reinstall. |
| `-Dcapstan.removeConflicts=true` | Used with `-Dcapstan.update=true` to automatically queue removable conflicting plugins for deletion. |

### Running Manifest Builder

```bash
java -jar manifest-builder.jar
```
