# Security Policy & Architecture Notes

## Supported Version

| Version | Supported |
| :--- | :--- |
| `1.0.x` (main) | Yes |

## Security Architecture & Design Trade-offs

### 1. Intentional `targetSdk = 28` for Personal Sideloading
- `PocketPaper32` intentionally sets `targetSdk = 28` (while compiling against `compileSdk = 34` and `minSdk = 26`).
- On Android 10+ (API 29+), apps targeting `targetSdk >= 29` are blocked by SELinux W^X policy from executing downloaded native binaries (`bin/java`) from app-private writable storage (`context.filesDir`).
- Targeting API 28 allows personal sideloading on Android 13 Go Edition devices without root or Termux. **Do not** redistribute `targetSdk = 28` builds through untrusted channels or expect Google Play Store acceptance.

### 2. Archive Extraction & File Browser Hardening
- **Zip-Slip / Path Traversal Prevention:** `RuntimeManager` canonicalizes and validates every tar entry path, symlink, and hardlink destination against the staging root before writing to disk.
- **Scoped File Access:** `ServerRepository` confines all file listing, reading, editing, renaming, and deletion strictly inside `filesDir/servers/{serverId}/` using canonical path prefix checks.
- **Editor Size Cap:** Plain-text editing is capped at `1 MB` to avoid OOM crashes on 32-bit Android Go devices.

### 3. Download Integrity & Transport Security
- **SHA-256 Verification:** `PaperApiClient` verifies the PaperMC Fill v3 `checksums.sha256` hash on downloaded `server.jar` files before moving them into place.
- **HTTPS APIs:** PaperMC Fill v3 (`fill.papermc.io`), GitHub Releases (`api.github.com`), Modrinth (`api.modrinth.com`), and Playit.gg plugin downloads all use HTTPS.
- `android:usesCleartextTraffic="true"` is enabled in `AndroidManifest.xml` solely for local LAN / plugin / server compatibility.

### 4. Server & Tunneling Operational Security
- `server.properties` defaults to **`online-mode=true`** so Mojang/Microsoft account authentication remains enforced.
- When enabling **Playit.gg** public tunneling, consider enabling `white-list=true` in `server.properties` and keeping world backups before sharing your public `*.joinmc.link` / `*.ply.gg` address.

### 5. Repository & Signing Secret Hygiene
- Never commit `local.properties`, `.keystore` / `.jks` signing keys, `keystore.properties`, `.env` files, or Playit.gg claim URLs/secrets.
- Debug builds are signed locally with your machine's Android debug keystore and are excluded from version control via `.gitignore`.

## Reporting a Vulnerability

If you discover a security issue (path traversal, unsafe binary execution, or secret exposure), please open a private security advisory on GitHub rather than a public issue with exploit details.
