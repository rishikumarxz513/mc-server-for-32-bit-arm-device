<div align="center">

# PocketPaper32

**Host Minecraft PaperMC (`1.16.5 – 1.20.4`) servers natively on 32-bit ARM (`armeabi-v7a`) Android devices — no Termux, no root.**

[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![PaperMC](https://img.shields.io/badge/PaperMC-1.16.5%20--%201.20.4-4ADE80?style=for-the-badge)](https://papermc.io/)
[![ABI](https://img.shields.io/badge/ABI-armeabi--v7a%20(32--bit)-F59E0B?style=for-the-badge)]()
[![SDK](https://img.shields.io/badge/minSdk%2026%20|%20targetSdk%2028-3DDC84?style=for-the-badge&logo=android&logoColor=white)](SECURITY.md)

[Features](#features) • [Architecture](#architecture) • [32-Bit Optimizations](#32-bit-optimizations) • [Build From Source](#build-from-source) • [Security](SECURITY.md)

</div>

---

## Overview

**PocketPaper32** is a native Kotlin + Jetpack Compose Android application designed for running lightweight Minecraft PaperMC servers directly on older or budget **32-bit ARM (`armeabi-v7a`)** phones (tested on Android 13 Go Edition, MediaTek Helio G36, 4 GB RAM).

Instead of wrapping Termux or requiring root privileges, PocketPaper32 downloads a Bionic-compiled `armeabi-v7a` OpenJDK 17 runtime straight into app-private storage, pulls verified `STABLE` PaperMC builds from the Fill v3 API, optimizes server configs for low RAM and mobile flash storage, and runs the JVM inside a persistent Android Foreground Service.

---

## Features

| Area | What It Does |
| :--- | :--- |
| **32-Bit Java Runtime** | Auto-downloads Bionic `armeabi-v7a` OpenJDK 17 from [`PojavLauncherTeam/android-openjdk-build-multiarch`](https://github.com/PojavLauncherTeam/android-openjdk-build-multiarch), extracts with Zip-Slip protection, runs `chmod 755`, sets `LD_LIBRARY_PATH` (`lib`, `lib/client`, ARM32 subdirs), and verifies `java -version`. Includes local `.tar.xz`/`.tar.gz` & custom URL import fallbacks. |
| **PaperMC Auto-Installer** | Uses the **PaperMC Fill v3 API** (`https://fill.papermc.io/v3/projects/paper`) with `User-Agent: PocketPaper32/1.0`, filters `1.16.5 – 1.20.4`, selects the latest `STABLE` build, downloads `server.jar` with progress, and verifies **SHA-256** checksums. |
| **Foreground Server Service** | Runs Java inside `FOREGROUND_SERVICE_TYPE_DATA_SYNC` with `PARTIAL_WAKE_LOCK`, `WifiLock`, persistent notification (status, live `VmRSS` RAM, **Stop** action), and a battery-optimization exemption prompt. |
| **Control Panel Dashboard** | Multi-profile switcher, Start / Graceful `stop` / Force Kill, live `/proc/{pid}/status` (`VmRSS` & `VmSize`) meter, `wlan0` LAN IP detector with one-tap copy, and quick command chips (`save-all`, `tps`, `list`, `reload confirm`, `op <player>`). |
| **Live Console** | 300-line ring-buffered terminal with ANSI stripping, `100 ms` batched updates, stable Compose item keys, severity colors, smart auto-scroll, and stdin command input. |
| **File Manager & Editor** | Scoped browser at `filesDir/servers/{serverId}/` with rename/delete and a built-in plain-text editor (`1 MB` cap) plus quick-open chips for `server.properties`, `bukkit.yml`, `spigot.yml`, `config/paper-global.yml`, and `config/paper-world-defaults.yml`. |
| **Plugin Manager** | Multi-file local `.jar` importer (`OpenMultipleDocuments`), `.jar` ↔ `.jar.disabled` toggle, and built-in **Modrinth Paper Plugin Browser** with one-tap installation. |
| **Playit.gg Tunneling** | Toggle auto-manages `playit-minecraft-plugin.jar` in `/plugins/` and parses live logs for **"Claim Tunnel in Browser"** (`https://playit.gg/claim/...`) and **Copy Public IP** (`*.joinmc.link` / `*.ply.gg`). |

---

## Architecture

```mermaid
flowchart LR
    UI["Jetpack Compose UI\n(Dashboard / Terminal / Files / Plugins)"] --> VM["MainViewModel\n(StateFlow)"]
    VM --> REPO["ServerRepository\n(Single Shared OkHttpClient)"]
    REPO --> RT["RuntimeManager\n(OpenJDK 17 ARM32)"]
    REPO --> PAPER["PaperApiClient\n(Fill v3 + Config Tuning)"]
    REPO --> PLUG["PluginManager\n(Local JAR + Modrinth v2)"]
    REPO --> PLAYIT["PlayitManager\n(Plugin + Log Parser)"]
    REPO <--> SVC["ServerService\n(Foreground + WakeLock/WifiLock)"]
    SVC --> JVM["PaperMC JVM Process\n(/proc/pid/status + 300-line Ring Buffer)"]
```

---

## 32-Bit Optimizations

Running Minecraft `1.16.5 – 1.20.4` inside a 32-bit process requires tight virtual address space (`VmSize`) and mobile eMMC I/O tuning:

- **Heap Slider:** `512 MB – 2048 MB` (`1024 – 1536 MB` recommended for 32-bit ARM stability; `1024 MB` default) with a caution indicator above `1536 MB`.
- **Two Selectable GC Profiles:**
  - **Tuned G1GC (Default — Fast Chunks):** `-Xms256M`, `-Xss256k`, `-XX:ReservedCodeCacheSize=64M`, `-XX:MaxMetaspaceSize=160M`, `-XX:MaxDirectMemorySize=128M`, `-XX:G1NewSizePercent=20`, `-XX:G1MaxNewSizePercent=40`, `-XX:G1ReservePercent=10`, `-XX:G1HeapRegionSize=4M`, `-XX:MaxGCPauseMillis=80`, `-XX:ParallelGCThreads=4`, `-XX:ConcGCThreads=2`.
  - **Ultra-Low RAM (`SerialGC` Toggle):** `-Xms128M`, `-Xss256k`, `-XX:ReservedCodeCacheSize=48M`, `-XX:MaxMetaspaceSize=144M`, `-XX:MaxDirectMemorySize=96M`, `-XX:+UseSerialGC`.
- **Automatic `-DPaper.IgnoreJavaVersion=true`:** Placed before `-jar` so Bionic `17-internal` OpenJDK builds pass PaperMC's startup version check.
- **Server Config Preset:** Sets `sync-chunk-writes=false` (avoids per-chunk `fsync()` stalls on mobile flash), `view-distance=5`, `simulation-distance=4`, reduced mob spawn limits (`bukkit.yml`), tight activation ranges & merge radii (`spigot.yml`), and safe post-generation tuning for `config/paper-global.yml` (`worker-threads: 3`, `io-threads: 2`) and `config/paper-world-defaults.yml` (`ALTERNATE_CURRENT` redstone, faster chunk unloads, capped autosave chunks/tick).
- **Lean App Footprint:** Single shared `OkHttpClient`, 300-line throttled console buffer, stable `ConsoleLine.id` keys, and notification updates gated on status or `>= 4 MB` RSS deltas.

---

## Build From Source

### Prerequisites
- **JDK 17–24** (`JAVA_HOME` configured)
- **Android SDK Platform 34** & **Build-Tools 34.0.0** (`ANDROID_HOME` or `local.properties`)

### Build `armeabi-v7a` Debug APK (CLI)
1. Clone the repository:
   ```bash
   git clone https://github.com/rishikumarxz513/mc-server-for-32-bit-arm-device.git
   cd mc-server-for-32-bit-arm-device
   ```
2. Create `local.properties` in the project root (ignored by `.gitignore`):
   ```properties
   sdk.dir=C\:\\Users\\<YourUser>\\AppData\\Local\\Android\\Sdk
   ```
3. Build the APK:
   ```bat
   gradlew.bat assembleDebug --no-daemon
   ```
4. Sideload the output APK:
   ```text
   app/build/outputs/apk/debug/app-debug.apk
   ```

<details>
<summary><b>Tech Stack & Dependency Versions</b></summary>

- **Gradle:** `8.14.3` | **AGP:** `8.7.3` | **Kotlin:** `2.0.21`
- **UI:** Jetpack Compose BOM `2024.09.00` (Material 3 Dark Theme), Navigation Compose `2.8.2`
- **Networking / JSON:** OkHttp `4.12.0`, Kotlinx Serialization JSON `1.7.3`, Coroutines `1.9.0`
- **Archives:** Apache Commons Compress `1.27.1`, Tukaani XZ `1.10`
- **Target:** `minSdk = 26`, `targetSdk = 28`, `compileSdk = 34`, `abiFilters = ["armeabi-v7a"]`

</details>

---

## Troubleshooting

- **Sideloading blocked / Play Protect warning:** `targetSdk = 28` is intentional for executing downloaded `armeabi-v7a` Java binaries on Android 13 Go without W^X blocks. Allow installing from your file manager / `adb install -r`.
- **High `-Xmx` fails to start:** If you see `Could not reserve enough space for object heap`, lower RAM to `1024–1536 MB` or toggle **Ultra-Low RAM GC (`SerialGC`)**.
- **Server stopped with screen off:** Tap **Exempt** on the Dashboard's Battery Optimization card so Android 13 Go doesn't throttle the Foreground Service.

---

## Security

See [SECURITY.md](SECURITY.md) for full details on `targetSdk = 28` execution rationale, Zip-Slip / path-traversal guards, SHA-256 verification, `online-mode=true`, Playit.gg safety, and secret hygiene.
