# MFlow (Mukutist Flow)

Native Android visual workflow automation built with **Kotlin + Jetpack Compose** and a shared **Rust (`mflow-core`)** graph validation, `.flow` schema, and transform engine compiled via NDK JNI.

---

# SYSTEM REQUIREMENTS & PERMISSIONS (READ BEFORE INSTALL)

> **Important Android Device Requirements:**
> - **OS Version:** Android 8.0 (API 26) or newer (`targetSdk = 35`, Android 15 16 KB page-size aligned).
> - **Architecture:** `arm64-v8a` (64-bit phones) or `x86_64` (emulators/tablets).
> - **Project Folder Permission (SAF):** On first launch, tap **Choose Folder** to select a workspace directory (such as `Documents/MFlow`) via Android's Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`). All `file.*` automation nodes stay safely confined inside that folder. If declined, MFlow uses app-internal workspace storage.
> - **Optional All Files Access:** Only needed if you explicitly enable cross-folder workflows in **Settings -> Open Android All Files Access Settings** (`MANAGE_EXTERNAL_STORAGE`).
> - **Optional Notification Permission (Android 13+):** Prompted only when running flows containing `android.notification` or background schedules.
> - **Background Schedules (`WorkManager`):** Android enforces a minimum **15-minute (900s)** interval for periodic background workflows. Imported BANYUX Flow `.flow` files with shorter intervals are automatically clamped to 15 minutes.
> - **Sideloading Note:** When installing the APK directly from GitHub Releases, enable **Install unknown apps** for your file manager or browser when prompted by Android.

---

## Features (v0.1.2)

- **Touch-First Soft Blue Node Canvas:** Drag node cards with snap-to-grid, pinch-to-zoom, pan, cubic Bezier Soft Ice Blue wires, port type checks, undo/redo, and live execution node borders.
- **35 Built-In Automation Nodes (7 Categories + 5 Import Aliases):**
  - **Triggers:** `trigger.manual`, `trigger.schedule` (`WorkManager`), `trigger.share_in` (Android Share Sheet), `trigger.telegram_message` (Foreground Telegram Bot Listener)
  - **Workspace Files:** `file.list_dir`, `file.read`, `file.write`, `file.copy`, `file.delete`, `file.hash` (SHA-256)
  - **HTTP / Webhook:** `http.request` (GET/POST/PUT/PATCH/DELETE), `http.download` (with size limit & HTTPS->HTTP downgrade block), `notify.webhook`
  - **Logic:** `logic.if`, `logic.switch`, `logic.delay`, `logic.for_each`, `logic.stop`
  - **Data:** `data.variable`, `data.set_var`, `data.get_var`, `data.json_parse`, `data.object_op`, `data.text_transform`, `data.regex`
  - **Android:** `android.notification`, `android.toast`, `android.clipboard_write`, `android.clipboard_read`, `android.open_url`, `android.share_text`, `android.send_intent`, `android.device_info`
  - **Telegram:** `telegram.send_message`, `telegram.send_document`
- **Portable `.flow` Schema v1 & 7 Starter Templates:** Compatible with desktop **BANYUX Flow** `.flow` documents (strip secret variables on export, local secret prompts on import). Connection wires validate exact `port.id` names (`from_port` / `to_port`).
- **SQLite Execution History & Secret Redaction:** Bounded execution log history (latest 200 runs) with automatic `[REDACTED]` masking of secrets, Telegram bot URL tokens, and sensitive headers (`Authorization`, `X-API-Key`, `Cookie`).

## Documentation & Port Reference

- **[Complete `.flow` Format, Node Catalog & Exact Port ID Reference](docs/FLOW_AND_NODES_GUIDE.md)** - Mandatory reference for generating or editing `.flow` files manually/programmatically (all 35 `type_id`s, exact `input`/`output` port IDs, port type compatibility rules, parameter keys, template `{{...}}` syntax, and BANYUX Flow Desktop port differences).
- **[Architecture Overview](docs/ARCHITECTURE.md)** - Kotlin/Compose UI, Android Worker/SAF execution layer, and Rust `mflow-core` JNI architecture.

## Install & Update APK

Download **`MFlow-v0.1.2-release.apk`** (`com.mukutist.mflow`) from the GitHub Releases page and install it on Android, or via `adb`:

```bash
adb install -r dist/MFlow-v0.1.2-release.apk
```

> **In-Place Updates & One-Time Upgrade Note:**
> Starting with **`v0.1.2`**, both CI GitHub Releases and local `./scripts/build-release.sh` builds are signed with the same persistent `com.mukutist.mflow` release keystore (`SHA-256: 16:2D:0D:58:69:2B:7A:D3:A7:1F:A2:DF:EB:0C:80:A5:9D:F4:E2:7D:68:27:A3:05:75:FE:01:52:94:83:1B:46`), so future versions (`v0.1.3+`) upgrade cleanly without package conflicts. Always update release-to-release (`MFlow-v*-release.apk` -> `com.mukutist.mflow`). If upgrading once from earlier `v0.1.0`/`v0.1.1` builds (which used ephemeral CI keys), uninstall the previous MFlow app once before installing `v0.1.2`.

## Build From Source

Prerequisites:
- Java 17
- Android SDK (`platforms;android-35`, `build-tools;35.0.0`, `ndk;26.1.10909125`)
- Rust toolchain with `aarch64-linux-android` and `x86_64-linux-android` targets

```bash
./scripts/build-release.sh
```

Release artifacts and `SHA256SUMS` are placed in `dist/`.

## License

GPL-3.0-or-later. See [LICENSE](LICENSE).
