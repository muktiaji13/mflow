# Panduan `.flow`, Katalog Node, dan Referensi Lengkap Port ID MFlow (Android)

Dokumen ini adalah referensi resmi format JSON `.flow`, daftar lengkap **35 node bawaan** di **7 kategori** (plus **5 alias kompatibilitas**), nama **`port.id` input & output yang wajib dipakai di `connections`**, aturan kompatibilitas tipe port, daftar parameter (`params`), sintaks template `{{...}}`, serta panduan import/export dan contoh workflow di **MFlow (Mukutist Flow)**.

> **Penting sebelum menulis atau men-generate file `.flow`:**
> Di editor visual ([FlowCanvas.kt](../app/src/main/java/com/mukutist/mflow/ui/components/FlowCanvas.kt)), kartu node hanya menampilkan **`port.label`** (misalnya `Response Body`, `Transformed Text`, `Trigger`), sedangkan validator ([validator.rs](../rust/mflow-core/src/validator.rs)) memvalidasi **`from_port` dan `to_port` terhadap `port.id`** (misalnya `body`, `out`, `in`). Gunakan kolom **`Input Ports (to_port)`** dan **`Output Ports (from_port)`** di bawah ini persis huruf per huruf.

> **Lihat juga:** [ARCHITECTURE.md](./ARCHITECTURE.md) untuk ringkasan arsitektur Compose + Rust JNI (`mflow-core`).

---

## 1. Struktur Lengkap File `.flow` di MFlow

MFlow memakai format JSON `.flow` dengan `schema_version = 1` yang selaras dengan BANYUX Flow Desktop, ditambah pengamanan khusus Android (SAF workspace confinement, HTTPS enforcement, `max_download_bytes`, dan secret stripping saat export).

```json
{
  "schema_version": 1,
  "id": "wf-api-monitor",
  "name": "API Status Log",
  "workflow_version": "0.1.0",
  "description": "Cek endpoint API lalu simpan statusnya ke file di folder project SAF.",
  "category_group": "Automation",
  "enabled": true,
  "variables": {
    "api_token": {
      "value": "",
      "secret": true,
      "description": "API token opsional"
    }
  },
  "nodes": [
    {
      "id": "n1",
      "type_id": "trigger.manual",
      "name": "Manual Start",
      "params": {
        "payload": "check"
      },
      "continue_on_error": false,
      "timeout_secs": null,
      "retry_count": 0,
      "notes": ""
    },
    {
      "id": "n2",
      "type_id": "http.request",
      "name": "Cek Health API",
      "params": {
        "method": "GET",
        "url": "https://httpbin.org/get",
        "headers": "{\"Accept\":\"application/json\"}",
        "body": "",
        "timeout_secs": 15
      },
      "continue_on_error": false,
      "timeout_secs": null,
      "retry_count": 0,
      "notes": ""
    }
  ],
  "connections": [
    {
      "id": "c1",
      "from_node": "n1",
      "from_port": "trigger",
      "to_node": "n2",
      "to_port": "in"
    }
  ],
  "settings": {
    "max_loop_iterations": 1000,
    "per_node_timeout_secs": 30,
    "https_only": false,
    "max_download_bytes": 16777216,
    "allow_background_execution": false
  },
  "layout": {
    "positions": {
      "n1": { "x": 40.0, "y": 120.0 },
      "n2": { "x": 300.0, "y": 120.0 }
    },
    "groups": [],
    "snap_to_grid": true,
    "grid_size": 20.0,
    "zoom": 1.0,
    "pan_x": 0.0,
    "pan_y": 0.0
  }
}
```

### Field Utama `.flow` (`rust/mflow-core/src/schema.rs`)

- **`schema_version`**: Bernilai `1`.
- **`id`, `name`, `workflow_version`, `description`, `category_group`, `enabled`**: Metadata identitas dan status workflow.
- **`variables`**: Map variable workflow keyed by nama variable (`value`, `secret`, `description`). Nilai dengan `secret: true` dibaca via `{{vars.<nama>}}` saat runtime dan otomatis dikosongkan ketika workflow di-export ke folder publik (`StripExportSecrets`).
- **`nodes`**: Array node (`id`, `type_id`, `name`, `params`, `continue_on_error`, `timeout_secs`, `retry_count`, `notes`).
- **`connections`**: Kabel graph terarah (`id`, `from_node`, `from_port`, `to_node`, `to_port`). Cycle tidak diizinkan (graph harus berupa DAG) dan minimal harus ada 1 node `trigger.*`.
- **`settings`**: Pengaturan eksekusi (`max_loop_iterations`, `per_node_timeout_secs`, `https_only`, `max_download_bytes`, `allow_background_execution`).
- **`layout`**: Metadata tampilan canvas (`positions`, `groups`, `snap_to_grid`, `grid_size`, `zoom`, `pan_x`, `pan_y`).

---

## 2. Aturan Validasi Port & Kompatibilitas Tipe (`types.rs` & `validator.rs`)

Validator MFlow melakukan tiga cek utama pada setiap kabel `Connection`:
1. **`from_port` harus persis cocok dengan salah satu `id` di `outputs` node sumber.**
2. **`to_port` harus persis cocok dengan salah satu `id` di `inputs` node tujuan.**
3. **Tipe port harus kompatibel (`FlowValueType::can_connect_to`):**
   - `Any` kompatibel dengan semua tipe (baik sebagai output maupun input).
   - `Trigger` hanya bisa tersambung ke input `Trigger` atau `Any`.
   - Tipe yang sama selalu kompatibel (`String -> String`, `Number -> Number`, `Boolean -> Boolean`, `Array -> Array`, `Object -> Object`, `FileRef -> FileRef`).
   - `Number`, `Boolean`, `Object`, `Array`, dan `FileRef` boleh tersambung ke input bertipe `String`.
   - **Perhatian khusus `String -> FileRef`:** Output bertipe `String` **TIDAK bisa** disambungkan ke input bertipe `FileRef` (seperti `telegram.send_document.file`). Gunakan output bertipe `FileRef` (`file.write.path`, `file.copy.path`, `http.download.path`) atau `Any`.

> **Catatan alur data (`wiredInputs` vs `{{...}}`):**
> Di MFlow ([WorkflowRunner.kt](../app/src/main/java/com/mukutist/mflow/engine/WorkflowRunner.kt)), sambungan kabel menentukan urutan eksekusi, branching (`logic.if`, `logic.switch`), dan objek `wiredInputs` (dibaca langsung oleh port `telegram.send_message.chat_id`, `telegram.send_message.text`, serta `telegram.send_document.file`). Untuk node lain seperti `data.text_transform`, `data.regex`, `http.request`, `file.write`, atau `android.toast`, isi parameter teks dengan placeholder `{{node_id.field}}` atau `{{prev.output}}` (disarankan `{{node_id.field}}` agar aman saat ada cabang paralel).

---

## 3. Daftar Lengkap 35 Node Bawaan MFlow (Semua Port ID & Parameter)

Sumber resmi: [`rust/mflow-core/src/catalog.rs`](../rust/mflow-core/src/catalog.rs). Format kolom port: **`port_id`** (`Label UI`: `Tipe`). Tanda `*` pada parameter berarti `required: true`.

### 3.1 Triggers (4 Item)

| `type_id` | Display Name | Input Ports (`to_port`) | Output Ports (`from_port`) | Parameters (`params`) |
| --- | --- | --- | --- | --- |
| `trigger.manual` | Manual Run | *(tidak ada)* | `trigger` (`Trigger`: `Any`), `payload` (`Payload`: `String`) | `payload` (multiline, default `""`) |
| `trigger.schedule` | Schedule (WorkManager) | *(tidak ada)* | `trigger` (`Trigger`: `Any`) | `mode` (`interval` / `once`, default `interval`), `interval_secs`* (number, default `900`, min Android `900`), `daily_hhmm` (text) |
| `trigger.share_in` | Android Share Input | *(tidak ada)* | `trigger` (`Trigger`: `Any`), `shared_text` (`Shared Text`: `String`) | `fallback_text` (text, untuk tes Run manual) |
| `trigger.telegram_message` | Telegram Bot Message | *(tidak ada)* | `trigger` (`Trigger`: `Any`), `text` (`Message Text`: `String`), `command` (`Command`: `String`), `args` (`Command Args`: `String`), `chat_id` (`Chat ID`: `String`), `user_id` (`User ID`: `String`), `username` (`Username`: `String`), `first_name` (`First Name`: `String`), `message_id` (`Message ID`: `Number`), `message` (`Message Object`: `Object`) | `bot_token`* (secret, default `{{vars.telegram_bot_token}}`), `command_filter` (text, misal `/start,/status`), `allowed_chat_ids` (text), `sample_text` (text, default `/status`), `sample_chat_id` (text) |

### 3.2 Files - SAF Workspace (6 Item)

Semua operasi file dibatasi di dalam folder project SAF yang diizinkan user (`file.list_dir`, `file.read`, `file.write`, `file.copy`, `file.delete`, `file.hash`).

| `type_id` | Display Name | Input Ports (`to_port`) | Output Ports (`from_port`) | Parameters (`params`) |
| --- | --- | --- | --- | --- |
| `file.list_dir` | List Workspace Files | `in` (`Input`: `Any`) | `entries` (`Entries`: `Array`), `count` (`Count`: `Number`) | `path` (text, kosong = root workspace) |
| `file.read` | Read Workspace File | `in` (`Input`: `Any`) | `content` (`Content`: `String`) | `path`* (text, default `notes.txt`, maks `4 MiB`) |
| `file.write` | Write Workspace File | `in` (`Input`: `Any`) | `path` (`Written Path`: `FileRef`) | `path`* (text, default `output.txt`), `content`* (multiline, default `{{prev.output}}`), `append` (bool, default `false`) |
| `file.copy` | Copy Workspace File | `in` (`Input`: `Any`) | `path` (`Destination Path`: `FileRef`) | `source`* (text), `destination`* (text) |
| `file.delete` | Delete Workspace File | `in` (`Input`: `Any`) | `deleted` (`Deleted`: `Boolean`) | `path`* (text), `confirm_delete` (bool, default `false`, wajib `true` saat hapus) |
| `file.hash` | SHA-256 File Hash | `in` (`Input`: `Any`) | `sha256` (`SHA-256`: `String`) | `path`* (text) |

### 3.3 HTTP & Webhook (3 Item)

| `type_id` | Display Name | Input Ports (`to_port`) | Output Ports (`from_port`) | Parameters (`params`) |
| --- | --- | --- | --- | --- |
| `http.request` | HTTP Request | `in` (`Input`: `Any`) | `body` (`Response Body`: `String`), `status` (`Status Code`: `Number`), `json` (`Parsed JSON`: `Any`) | `method` (`GET` / `POST` / `PUT` / `PATCH` / `DELETE`, default `GET`), `url`* (text, default `https://httpbin.org/get`), `headers` (multiline JSON object, default `{}`), `body` (multiline), `timeout_secs` (number, default `20`) |
| `http.download` | HTTP Download to File | `in` (`Input`: `Any`) | `path` (`Saved File`: `FileRef`), `bytes` (`Bytes Written`: `Number`) | `url`* (text), `path`* (text, default `download.bin`) |
| `notify.webhook` | Webhook Alert (Discord/Slack/Telegram) | `in` (`Message / Payload`: `Any`) | `status` (`HTTP Status`: `Number`), `body` (`Response Body`: `String`) | `preset` (`custom` / `discord` / `slack` / `telegram` / `ntfy`, default `discord`), `url`* (text), `secret_token` (secret), `message` (multiline, default `MFlow notification: {{prev.output}}`), `extra_json` (multiline JSON object, default `{}`) |

*(Catatan runtime: `http.request` juga mengisi key JSON `final_url` dan `output`; `http.download` mengisi `status` dan `output` di `contextJson` untuk placeholder `{{nX.final_url}}` atau `{{nX.status}}`.)*

### 3.4 Logic (5 Item)

| `type_id` | Display Name | Input Ports (`to_port`) | Output Ports (`from_port`) | Parameters (`params`) |
| --- | --- | --- | --- | --- |
| `logic.if` | If Condition | `value` (`Value`: `Any`), `compare_to` (`Compare To`: `Any`) | `true_out` (`True`: `Any`), `false_out` (`False`: `Any`) | `left` (text, default `{{prev.status}}`), `operator` (`equals` / `not_equals` / `contains` / `starts_with` / `gt` / `lt` / `is_empty` / `not_empty` / `regex`, default `equals`), `right` (text, default `200`) |
| `logic.switch` | Switch Branch | `value` (`Value`: `Any`) | `case_1` (`Case 1`: `Any`), `case_2` (`Case 2`: `Any`), `default` (`Default`: `Any`) | `expression` (text, default `{{prev.output}}`), `case_1_value` (text), `case_2_value` (text) |
| `logic.delay` | Delay | `in` (`Input`: `Any`) | `out` (`Continue`: `Any`) | `delay_ms`* (number, default `1000`, `0..60000`) |
| `logic.for_each` | For Each Item | `items` (`Items Array`: `Any`) | `item` (`Current Item`: `Any`), `done` (`Completed`: `Any`) | `items_expr` (text JSON array, default `{{prev.json}}`) |
| `logic.stop` | Stop Branch | `in` (`Input`: `Any`) | *(tidak ada)* | `reason` (text, default `Workflow finished`) |

### 3.5 Data (7 Item)

| `type_id` | Display Name | Input Ports (`to_port`) | Output Ports (`from_port`) | Parameters (`params`) |
| --- | --- | --- | --- | --- |
| `data.variable` | Define Variable | `in` (`Input`: `Any`) | `value` (`Value`: `Any`) | `name`* (text, default `item`), `default_value` (text) |
| `data.set_var` | Set Variable | `in` (`Input`: `Any`) | `value` (`Value`: `Any`) | `name`* (text, default `result`), `value` (text, default `{{prev.output}}`), `secret` (bool, default `false`) |
| `data.get_var` | Get Variable | `in` (`Input`: `Any`) | `value` (`Value`: `Any`) | `name`* (text, default `result`) |
| `data.json_parse` | JSON Parse | `text` (`JSON Text`: `String`) | `json` (`JSON Value`: `Any`) | `input` (multiline, default `{{prev.body}}`) |
| `data.object_op` | Object / JSON Extract | `object` (`JSON Object`: `Any`) | `value` (`Extracted Value`: `Any`) | `source` (text, default `{{prev.json}}`), `path`* (text dot-path, default `url`, misal `data.items.0.title`) |
| `data.text_transform` | Text Transform | `in` (`Text Input`: `Any`) | `out` (`Transformed Text`: `String`) | `op` (`template` / `trim` / `upper` / `lower`, default `template`), `template` (multiline, default `{{prev.output}}`) |
| `data.regex` | Regex Match / Replace | `in` (`Text Input`: `String`) | `out` (`Output`: `String`), `matched` (`Matched`: `Boolean`) | `input` (text, default `{{prev.output}}`), `pattern`* (text Rust regex, default `([0-9]+)`), `replacement` (text, kosong = mode capture group 1 / full match) |

### 3.6 Android Integration (8 Item)

| `type_id` | Display Name | Input Ports (`to_port`) | Output Ports (`from_port`) | Parameters (`params`) |
| --- | --- | --- | --- | --- |
| `android.notification` | Local Notification | `in` (`Input`: `Any`) | `sent` (`Sent`: `Boolean`) | `title`* (text, default `MFlow Update`), `body`* (multiline, default `{{prev.output}}`) |
| `android.toast` | Toast Message | `in` (`Input`: `Any`) | `out` (`Message`: `String`) | `message`* (text, default `{{prev.output}}`) |
| `android.clipboard_write` | Copy to Clipboard | `in` (`Input`: `Any`) | `copied` (`Copied`: `Boolean`) | `text`* (multiline, default `{{prev.output}}`) |
| `android.clipboard_read` | Read Clipboard | `in` (`Input`: `Any`) | `text` (`Clipboard Text`: `String`) | *(tidak ada)* |
| `android.open_url` | Open URL | `in` (`Input`: `Any`) | `opened` (`Opened`: `Boolean`) | `url`* (text `http://` / `https://`, default `https://example.com`) |
| `android.share_text` | Share Text Sheet | `in` (`Input`: `Any`) | `shared` (`Shared`: `Boolean`) | `text`* (multiline, default `{{prev.output}}`) |
| `android.device_info` | Device Telemetry | `in` (`Input`: `Any`) | `info` (`Info JSON`: `Object`), `battery_pct` (`Battery %`: `Number`) | *(tidak ada)* |
| `android.send_intent` | Send App Intent / Deep Link | `in` (`Input`: `Any`) | `launched` (`Launched`: `Boolean`), `uri` (`Target URI`: `String`) | `action` (`VIEW` / `SEND` / `CUSTOM`, default `VIEW`), `custom_action` (text), `target_uri` (text, `file:` / `javascript:` diblokir), `target_package` (text), `mime_type` (text, default `text/plain`), `extras_json` (multiline JSON object, default `{}`) |

### 3.7 Telegram Bot (2 Item)

Membutuhkan bot token dari `@BotFather` (default `{{vars.telegram_bot_token}}`). Saat runtime, input port `chat_id`, `text`, dan `file` membaca **`wiredInputs` lebih dulu**, lalu jatuh ke parameter, lalu fallback ke node upstream (`prev`).

| `type_id` | Display Name | Input Ports (`to_port`) | Output Ports (`from_port`) | Parameters (`params`) |
| --- | --- | --- | --- | --- |
| `telegram.send_message` | Telegram Send Message | `in` (`Trigger`: `Any`), `chat_id` (`Chat ID`: `Any`), `text` (`Text`: `Any`) | `message_id` (`Message ID`: `Number`), `ok` (`OK`: `Boolean`), `response` (`API Response`: `Object`), `error` (`Error`: `Object`) | `bot_token`* (secret, default `{{vars.telegram_bot_token}}`), `chat_id` (text, default `{{n1.chat_id}}`), `text` (multiline, default `{{n1.text}}`), `reply_to_message_id` (text), `parse_mode` (`""` / `Markdown` / `HTML`) |
| `telegram.send_document` | Telegram Send Document | `in` (`Trigger`: `Any`), `file` (`File`: `FileRef`) | `message_id` (`Message ID`: `Number`), `ok` (`OK`: `Boolean`), `response` (`API Response`: `Object`), `error` (`Error`: `Object`) | `bot_token`* (secret, default `{{vars.telegram_bot_token}}`), `chat_id` (text, default `{{n1.chat_id}}`), `file_path` (text path relatif workspace), `caption` (text) |

### 3.8 Alias Kompatibilitas Otomatis (5 Alias)

Saat membuka `.flow` dari BANYUX Flow Desktop atau sumber lain, `find_node_spec` otomatis memetakan:
- `file.list` -> `file.list_dir`
- `file.read_text` -> `file.read`
- `file.write_text` -> `file.write`
- `data.json_extract` -> `data.object_op`
- `data.template` -> `data.text_transform`

> **Perhatian:** Alias di atas hanya memetakan `type_id`, **bukan nama port**. Lihat Bagian 5.E untuk perbedaan nama port antara BANYUX Flow Desktop dan MFlow Android.

---

## 4. Sistem Template `{{...}}` & Alur Data Runtime

Di MFlow ([transform.rs](../rust/mflow-core/src/transform.rs) & [AndroidNodeExecutor.kt](../app/src/main/java/com/mukutist/mflow/engine/AndroidNodeExecutor.kt)), parameter string mengevaluasi placeholder **`{{...}}`** (memakai kurung kurawal ganda, **bukan** `{input}` satu kurung kurawal):

| Ekspresi Template | Fungsi |
| --- | --- |
| `{{n1.chat_id}}`, `{{n1.args}}` | Mengambil field langsung dari node ID `n1` (paling aman untuk workflow bercabang) |
| `{{n2.status}}`, `{{n2.body}}`, `{{n2.json.data.title}}` | Mengambil status, response body, atau dot-path JSON dari node `n2` (`http.request`) |
| `{{prev.output}}` | Mengambil output default dari node terakhir yang selesai dieksekusi |
| `{{vars.telegram_bot_token}}` | Mengambil workflow variable (disensor di log jika `secret: true`) |

---

## 5. Contoh Penggunaan, Starter Templates, dan Import/Export

### A. Contoh Lengkap: Bot Telegram Reply + Trim Command (`trigger.telegram_message` -> `data.regex` -> `data.text_transform` -> `telegram.send_message`)

```json
{
  "nodes": [
    {
      "id": "n1",
      "type_id": "trigger.telegram_message",
      "name": "Telegram Listener",
      "params": {
        "bot_token": "{{vars.telegram_bot_token}}",
        "command_filter": "/echo,/ping",
        "allowed_chat_ids": "",
        "sample_text": "/echo halo MFlow",
        "sample_chat_id": "123456789"
      }
    },
    {
      "id": "n2",
      "type_id": "data.regex",
      "name": "Buang /command",
      "params": {
        "input": "{{n1.text}}",
        "pattern": "^/[^\\s]+\\s*(.*)$",
        "replacement": ""
      }
    },
    {
      "id": "n3",
      "type_id": "data.text_transform",
      "name": "Trim Argumen",
      "params": {
        "op": "trim",
        "template": "{{n2.out}}"
      }
    },
    {
      "id": "n4",
      "type_id": "telegram.send_message",
      "name": "Balas Telegram",
      "params": {
        "bot_token": "{{vars.telegram_bot_token}}",
        "chat_id": "{{n1.chat_id}}",
        "text": "Diterima: {{n3.out}}",
        "reply_to_message_id": "{{n1.message_id}}",
        "parse_mode": ""
      }
    }
  ],
  "connections": [
    { "id": "c1", "from_node": "n1", "from_port": "text", "to_node": "n2", "to_port": "in" },
    { "id": "c2", "from_node": "n2", "from_port": "out", "to_node": "n3", "to_port": "in" },
    { "id": "c3", "from_node": "n3", "from_port": "out", "to_node": "n4", "to_port": "in" }
  ]
}
```

### B. Contoh API Check + Kondisi + Tulis Log + Notifikasi

```json
{
  "nodes": [
    { "id": "n1", "type_id": "trigger.manual", "name": "Start Check", "params": { "payload": "start" } },
    {
      "id": "n2",
      "type_id": "http.request",
      "name": "GET Endpoint",
      "params": { "method": "GET", "url": "https://api.github.com/zen", "headers": "{\"User-Agent\":\"MFlow-Android\"}", "body": "", "timeout_secs": 15 }
    },
    {
      "id": "n3",
      "type_id": "logic.if",
      "name": "Status == 200?",
      "params": { "left": "{{n2.status}}", "operator": "equals", "right": "200" }
    },
    {
      "id": "n4",
      "type_id": "file.write",
      "name": "Append Status Log",
      "params": { "path": "logs/api-status.txt", "content": "[{{n2.status}}] {{n2.body}}\n", "append": true }
    },
    {
      "id": "n5",
      "type_id": "android.notification",
      "name": "Notify OK",
      "params": { "title": "API Healthy ({{n2.status}})", "body": "Tersimpan ke {{n4.path}}" }
    }
  ],
  "connections": [
    { "id": "c1", "from_node": "n1", "from_port": "trigger", "to_node": "n2", "to_port": "in" },
    { "id": "c2", "from_node": "n2", "from_port": "status", "to_node": "n3", "to_port": "value" },
    { "id": "c3", "from_node": "n3", "from_port": "true_out", "to_node": "n4", "to_port": "in" },
    { "id": "c4", "from_node": "n4", "from_port": "path", "to_node": "n5", "to_port": "in" }
  ]
}
```

### C. Menggunakan 7 Starter Templates

MFlow menyertakan **7 starter templates** siap pakai langsung di layar **Projects**:
- `tpl-api-status-log` (API Health Check to File)
- `tpl-share-bookmark` (Save Shared Link Note)
- `tpl-device-snapshot` (Device Telemetry Snapshot)
- `tpl-webhook-alert` (Webhook Alert Discord / Telegram)
- `tpl-api-open-app` (API JSON Extract & Open App Intent)
- `tpl-share-hash-note` (Incoming Share -> Hash & Save)
- `tpl-telegram-bot` (Telegram Bot Auto-Reply)

### D. Import, Export, Share Sheet Trigger & WorkManager

1. **Import `.flow`**: Di **ProjectsScreen**, tekan **Import .flow** atau taruh file `*.flow` langsung ke `<FolderProjectSAF>/flows/`. MFlow otomatis memvalidasi schema, tipe port, dan meminta pengisian secret jika workflow memakai `{{vars.<secret>}}`.
2. **Export `.flow`**: Saat menekan **Export .flow**, `StripExportSecrets` mengosongkan nilai variable dengan `secret: true`, header sensitif, dan `secret_token` / `bot_token` literal sehingga aman dibagikan.
3. **Share Sheet Trigger (`trigger.share_in`)**: Bagikan teks atau URL dari aplikasi lain ke **MFlow** untuk langsung mengisi `shared_text`.
4. **Jadwal Background (`trigger.schedule`)**: Android `WorkManager` memaksa interval periodik minimal `900` detik (15 menit).
5. **Telegram Bot Background (`trigger.telegram_message`)**: Aktifkan toggle **Listen** pada workflow yang memakai `trigger.telegram_message` untuk menyalakan `TelegramBotService` (foreground listener ringan memakai long-polling `getUpdates`).

### E. Perbedaan Port ID: BANYUX Flow (Desktop) vs MFlow (Android)

Jika memindahkan `.flow` antar platform (`schema_version = 1`), perhatikan perbedaan nama port pada node berikut agar lolos validator kedua aplikasi:

| `type_id` | BANYUX Flow (Desktop) Input -> Output | MFlow (Android) Input -> Output |
| --- | --- | --- |
| `file.list_dir` | `in` -> `files`, `count`, `error` | `in` -> `entries`, `count` |
| `file.read` | `in` / `path` -> `content`, `file`, `error` | `in` -> `content` |
| `file.write` | `in` / `content` -> `file`, `error` | `in` -> `path` |
| `file.copy` | `file` / `dest_dir` -> `file`, `error` | `in` -> `path` |
| `file.delete` | `file` -> `deleted`, `error` | `in` -> `deleted` |
| `file.hash` | `file` -> `digest`, `file`, `error` | `in` -> `sha256` |
| `notify.webhook` | `message` -> `status`, `response`, `error` | `in` -> `status`, `body` |
| `logic.for_each` | `items` -> `items`, `count` | `items` -> `item`, `done` |
| `data.json_parse` | `json` -> `data`, `error` | `text` -> `json` |
| `data.text_transform` | `text` -> `text` | `in` -> `out` |
| `data.regex` | `text` -> `matches`, `replaced` | `in` -> `out`, `matched` |
| `data.variable` | `in` -> `value` | `in` -> `value` |
| `data.set_var` | `value` -> `value` | `in` -> `value` |
| `data.object_op` | `object` -> `result` | `object` -> `value` |
| `trigger.telegram_message` / `telegram.send_message` / `telegram.send_document` | **Identik 100%** (`trigger`..`message`; `in`/`chat_id`/`text` -> `message_id`/`ok`/`response`/`error`; `in`/`file`) | **Identik 100%** (kecuali parameter `file_path`) |

Node khusus Linux desktop (`script.*`, `desktop.*`, `system.*`, `trigger.file_*`, `trigger.timer`, `trigger.shortcut`, `trigger.app_launch`, `trigger.system_event`, `file.move`, `file.mkdir`, `file.archive`, `file.image_resize`, dll.) hanya berjalan di BANYUX Flow Desktop.
