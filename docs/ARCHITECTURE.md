# MFlow Architecture

MFlow splits mobile UI & Android OS execution (Kotlin + Jetpack Compose) from shared `.flow` schema, graph validation, topological planning, and deterministic transforms (Rust `mflow-core` via NDK JNI).

## Layer Overview

```text
Jetpack Compose UI (ProjectsScreen / FlowCanvas / EditorScreen / SettingsScreen)
  |
  v
Android Workflow Engine & Storage (Kotlin Coroutines)
  |-- WorkspaceStorage (SAF DocumentFile "wt" + internal filesDir fallback)
  |-- SafePath (canonical relative validation, blocks .., ., %2e%2e, \)
  |-- HttpExecutor (OkHttp, redirect HTTPS->HTTP downgrade block, size caps)
  |-- AndroidNodeExecutor (Notifications, Clipboard, Share, OpenURL, Telemetry, Telegram Bot API)
  |-- TelegramBotService (Foreground getUpdates long-polling + bounded queue)
  |-- WorkflowRunner + ExecutionHistoryStore (SQLite, <= 200 runs, redacted)
  |-- ScheduledFlowWorker (WorkManager >= 15 min periodic / one-shot)
  |
  v JNI (UTF-8 JSON + std::panic::catch_unwind)
Rust mflow-core (libmflow_core.so, 16 KB ELF page aligned)
  |-- schema.rs (.flow v1 compatible with banyux-flow)
  |-- catalog.rs (35 v1 node specs across 7 categories + 5 compatibility aliases)
  |-- validator.rs (cycle detection, port types, WorkManager clamping)
  |-- planner.rs (deterministic topological order)
  |-- transform.rs (templates, JSON dot-path, regex, SHA-256, secret redaction)
```

## Security Controls

1. **Path Isolation:** `file.*` nodes canonicalize relative paths inside the user-approved SAF directory and reject directory deletion or unconfirmed deletion.
2. **FFI Safety:** Every exported JNI function catches panics via `std::panic::catch_unwind` and translates errors into JSON envelopes.
3. **Secret Hygiene:** Exported `.flow` files in shared SAF storage strip `secret = true` variable values, and logs mask sensitive headers (`Authorization`, `X-API-Key`, `Cookie`, `Set-Cookie`, `Bearer ...`).
4. **16 KB Compatibility:** Android NDK `.so` artifacts are linked with `-Wl,-z,max-page-size=16384` and packaged uncompressed (`useLegacyPackaging = false`).
