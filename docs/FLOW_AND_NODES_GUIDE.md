# Panduan `.flow`, Fungsi Item Node, dan Cara Penggunaan MFlow (Android)

Dokumen ini menjelaskan struktur isi file `.flow` yang dipakai **MFlow (Mukutist Flow)** di Android, daftar lengkap 32 item node bawaan, cara kerja template placeholder `{{...}}`, fungsi beserta contoh kode/JSON per item, serta cara penggunaan mulai dari menyusun visual canvas sampai import/export file `.flow`.

> **Catatan:** Untuk ringkasan arsitektur Jetpack Compose + Rust JNI (`mflow-core`), lihat [ARCHITECTURE.md](./ARCHITECTURE.md).

---

## 1. Isi Struktur File `.flow` di MFlow

MFlow memakai format JSON `.flow` dengan `schema_version = 1` yang kompatibel secara struktural dengan BANYUX Flow Desktop, dengan pengamanan khusus Android (SAF folder confinement, HTTPS enforcement, batas ukuran download, dan secret stripping saat export).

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
    "max_loop_iterations": 250,
    "per_node_timeout_secs": 30,
    "https_only": true,
    "max_download_bytes": 26214400
  },
  "layout": {
    "positions": {
      "n1": { "x": 60.0, "y": 120.0 },
      "n2": { "x": 340.0, "y": 120.0 }
    },
    "groups": [],
    "snap_to_grid": true
  }
}
```

### Bagian Penting di Dalam `.flow` MFlow

- **`schema_version`**: Bernilai `1`.
- **`workflow_version`, `category_group`, `enabled`**: Metadata versi workflow, grup kategori, dan status aktif.
- **`variables`**: Map/objek variable workflow keyed by nama variable (`value`, `secret`, `description`). Nilai bertanda `secret: true` bisa diakses dengan `{{vars.nama_var}}` saat runtime dan otomatis dikosongkan ketika file di-export (`StripExportSecrets`).
- **`nodes`**: Array daftar node yang berjalan (`id`, `type_id`, `name`, `params`, `continue_on_error`, `timeout_secs`, `retry_count`, `notes`).
- **`connections`**: Kabel antar node (`from_node`, `from_port`, `to_node`, `to_port`).
- **`settings`**: Pengaturan eksekusi Android seperti `max_loop_iterations`, `per_node_timeout_secs`, `https_only` (wajib HTTPS untuk keamanan network), dan `max_download_bytes` (batas maksimal download file).
- **`layout`**: Posisi kartu node di canvas (`positions`), grouping visual (`groups`), dan `snap_to_grid`.

---

## 2. Daftar Lengkap 32 Item Node Bawaan MFlow

Berdasarkan `rust/mflow-core/src/catalog.rs`, MFlow memiliki **32 item node bawaan** di 6 kategori ditambah **5 alias kompatibilitas** untuk impor dari workflow eksternal.

### 2.1 Triggers (3 Item)

| `type_id` | Fungsi | Parameter Utama |
| --- | --- | --- |
| `trigger.manual` | Memicu workflow saat tombol Run ditekan | `payload` |
| `trigger.schedule` | Menjadwalkan workflow secara background lewat Android `WorkManager` | `mode` (`interval` / `once`), `interval_secs` (min `900`), `daily_hhmm` |
| `trigger.share_in` | Menangkap teks atau URL yang dikirim dari Android Share Sheet (`ACTION_SEND`) -> output `shared_text` | `fallback_text` |

### 2.2 Files - SAF Workspace (6 Item)

Semua operasi file dibatasi ke folder project yang telah diberi izin melalui Android **Storage Access Framework (SAF)** sehingga tidak bisa menulis ke luar folder project.

| `type_id` | Fungsi | Parameter | Output Field |
| --- | --- | --- | --- |
| `file.list_dir` | Mengambil daftar file & subfolder | `path` | `entries`, `count`, `output` |
| `file.read` | Membaca isi file teks (UTF-8) | `path` | `content`, `output` |
| `file.write` | Menulis atau menambah (`append`) isi file teks | `path`, `content`, `append` | `path`, `output` |
| `file.copy` | Menyalin file di dalam folder project | `source`, `destination` | `path`, `output` |
| `file.delete` | Menghapus file dengan pengaman | `path`, `confirm_delete` | `deleted`, `output` |
| `file.hash` | Menghitung checksum SHA-256 file | `path` | `sha256`, `output` |

### 2.3 HTTP & Webhook (3 Item)

| `type_id` | Fungsi | Parameter | Output Field |
| --- | --- | --- | --- |
| `http.request` | Mengirim HTTP request ke API eksternal | `method`, `url`, `headers`, `body`, `timeout_secs` | `status`, `body`, `json`, `final_url`, `output` |
| `http.download` | Mengunduh file langsung ke folder SAF (dibatasi `max_download_bytes`) | `url`, `path` | `path`, `bytes`, `status`, `output` |
| `notify.webhook` | Mengirim pesan terformat ke webhook Discord, Slack, Telegram, ntfy, atau custom | `preset`, `url`, `secret_token`, `message`, `extra_json` | status pengiriman |

### 2.4 Logic (5 Item)

| `type_id` | Fungsi | Parameter |
| --- | --- | --- |
| `logic.if` | Percabangan True/False memakai operator `equals`, `not_equals`, `contains`, `starts_with`, `gt`, `lt`, `is_empty`, `not_empty`, `regex` | `left`, `operator`, `right` |
| `logic.switch` | Memilih cabang berdasarkan kecocokan nilai | `expression`, `case_1_value`, `case_2_value` |
| `logic.delay` | Menunda eksekusi beberapa milidetik | `delay_ms` |
| `logic.for_each` | Mengiterasi daftar item/array | `items_expr` |
| `logic.stop` | Menghentikan workflow lebih awal beserta pesan alasan | `reason` |

### 2.5 Data (7 Item)

| `type_id` | Fungsi | Parameter |
| --- | --- | --- |
| `data.variable` | Mendeklarasikan variable dengan nilai default | `name`, `default_value` |
| `data.set_var` | Menyimpan nilai ke state variable runtime | `name`, `value`, `secret` |
| `data.get_var` | Membaca isi variable runtime | `name` |
| `data.json_parse` | Mengubah teks JSON menjadi struktur JSON yang bisa diambil fieldnya | `input` |
| `data.object_op` | Mengekstrak field tertentu dari objek JSON memakai path (misalnya `data.user.name`) | `source`, `path` |
| `data.text_transform` | Mengubah teks (`template`, `trim`, `upper`, `lower`) | `op`, `template` |
| `data.regex` | Mencari atau mengganti teks dengan regex | `input`, `pattern`, `replacement` |

### 2.6 Android Integration (8 Item)

| `type_id` | Fungsi | Parameter |
| --- | --- | --- |
| `android.notification` | Menampilkan notifikasi Android lokal | `title`, `body` |
| `android.toast` | Menampilkan toast singkat di layar | `message` |
| `android.clipboard_write` | Menyalin teks ke clipboard Android | `text` |
| `android.clipboard_read` | Membaca teks saat ini dari clipboard Android | - |
| `android.open_url` | Membuka URL di browser Android | `url` |
| `android.share_text` | Membuka dialog Share Android untuk mengirim teks ke aplikasi lain | `text` |
| `android.device_info` | Membaca info perangkat & persentase baterai -> output `info`, `battery_pct` | - |
| `android.send_intent` | Menjalankan Android Intent (`VIEW`, `SEND`, atau `CUSTOM`) | `action`, `custom_action`, `target_uri`, `target_package`, `mime_type`, `extras_json` |

### Alias Kompatibilitas Otomatis

Saat membuka `.flow` dari BANYUX Flow Desktop atau sumber lain, MFlow otomatis mengenali alias berikut (`find_node_spec`):
- `file.list` -> `file.list_dir`
- `file.read_text` -> `file.read`
- `file.write_text` -> `file.write`
- `data.json_extract` -> `data.object_op`
- `data.template` -> `data.text_transform`

---

## 3. Sistem Template `{{...}}` Antar Node

Di MFlow, hampir semua parameter bertipe teks (seperti `url`, `content`, `body`, `left`, `message`) bisa langsung memanggil output node sebelumnya menggunakan kurung kurawal ganda:

| Ekspresi Template | Arti / Fungsi |
| --- | --- |
| `{{prev.output}}` | Mengambil output default dari node yang langsung terhubung di belakangnya |
| `{{n2.status}}` | Mengambil HTTP status code dari node ber-ID `n2` (`http.request`) |
| `{{n2.json.origin}}` | Mengambil field nested dari JSON response milik node `n2` |
| `{{n1.shared_text}}` | Mengambil teks yang dibagikan lewat Android Share Sheet (`trigger.share_in`) |
| `{{vars.api_token}}` | Mengambil nilai workflow variable `api_token` (disensor di log jika `secret: true`) |

---

## 4. Cara Penggunaan 1: Menyusun Item Node, Fungsi, dan Kodenya

Mode ini digunakan saat kamu merangkai automation baru di MFlow dari folder project Android.

### Langkah di Aplikasi Android

1. Buka tab/layar **Projects**, tekan **Choose Folder** lalu pilih folder kerja melalui dialog SAF Android (misalnya `Documents/MFlowProjects`).
2. Buat workflow baru atau buka **Starter Templates** (`tpl-api-status-log`, `tpl-share-bookmark`, `tpl-device-snapshot`).
3. Di **EditorScreen** (`FlowCanvas`), tambahkan node, hubungkan port output ke port input, lalu tap node untuk mengisi parameternya di **InspectorSheet**.
4. Tekan **Run**, lalu pantau hasil tiap node dan response API di **ExecutionLogSheet**.

### Contoh Fungsi Item & Kodenya

#### A. API Check + Kondisi + Tulis Log ke File SAF + Notifikasi

**Fungsi:** Memanggil endpoint API dengan `http.request`, mengecek apakah `status` bernilai `200` lewat `logic.if`, lalu mencatat hasil ke file `logs/api-status.txt` lewat `file.write` dan memunculkan `android.notification`.

```json
{
  "nodes": [
    {
      "id": "n1",
      "type_id": "trigger.manual",
      "name": "Start Check",
      "params": { "payload": "start" }
    },
    {
      "id": "n2",
      "type_id": "http.request",
      "name": "GET Endpoint",
      "params": {
        "method": "GET",
        "url": "https://api.github.com/zen",
        "headers": "{\"User-Agent\":\"MFlow-Android\"}",
        "body": "",
        "timeout_secs": 15
      }
    },
    {
      "id": "n3",
      "type_id": "logic.if",
      "name": "Status == 200?",
      "params": {
        "left": "{{n2.status}}",
        "operator": "equals",
        "right": "200"
      }
    },
    {
      "id": "n4",
      "type_id": "file.write",
      "name": "Append Status Log",
      "params": {
        "path": "logs/api-status.txt",
        "content": "[{{n2.status}}] {{n2.body}}\n",
        "append": true
      }
    },
    {
      "id": "n5",
      "type_id": "android.notification",
      "name": "Notify OK",
      "params": {
        "title": "API Healthy ({{n2.status}})",
        "body": "Tersimpan ke {{n4.path}}"
      }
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

#### B. Mengirim Webhook Terstruktur (`notify.webhook`)

**Fungsi:** Mengirim pesan notifikasi ke Discord, Slack, Telegram, ntfy, atau endpoint webhook custom secara otomatis. Preset `"discord"` otomatis membentuk JSON `{"content": "..."}`, sedangkan `"slack"` / `"telegram"` membentuk `{"text": "..."}`. Kamu bisa menambah field JSON tambahan lewat `extra_json` dan token otorisasi lewat `secret_token`.

```json
{
  "id": "n_hook",
  "type_id": "notify.webhook",
  "name": "Kirim Alert Discord",
  "params": {
    "preset": "discord",
    "url": "https://discord.com/api/webhooks/ID/TOKEN",
    "secret_token": "{{vars.webhook_bearer}}",
    "message": "Workflow selesai! Status: {{n2.status}}",
    "extra_json": "{\"username\":\"MFlow Bot\"}"
  }
}
```

#### C. Menjalankan Aplikasi / Intent Android Lain (`android.send_intent`)

**Fungsi:** Membuka halaman URL, berbagi konten, atau memanggil aksi Intent Android ke aplikasi target tertentu.

```json
{
  "id": "n_intent",
  "type_id": "android.send_intent",
  "name": "Buka Link di Browser",
  "params": {
    "action": "VIEW",
    "custom_action": "",
    "target_uri": "https://github.com/muktiaji13/mflow",
    "target_package": "",
    "mime_type": "",
    "extras_json": "{}"
  }
}
```

---

## 5. Cara Penggunaan 2: Import, Export, dan Starter Templates `.flow`

Jika kamu ingin memakai `.flow` yang sudah jadi atau memindahkan workflow antar perangkat:

### A. Import via Tombol `Import .flow`

1. Di layar **ProjectsScreen**, tekan tombol **Import .flow** (`OpenDocument`).
2. Pilih file `.flow` atau JSON dari penyimpanan HP.
3. MFlow memvalidasi dokumen menggunakan `mflow-core` lalu menyimpannya ke subfolder `flows/` di folder SAF project yang sedang aktif.

### B. Taruh Langsung di Folder SAF `flows/`

Karena `WorkspaceStorage` memindai subfolder `flows/` di dalam project folder SAF yang kamu pilih:
1. Salin file `*.flow` menggunakan file manager (atau via USB/ADB) ke `<FolderProjectSAF>/flows/`.
2. Buka kembali MFlow: workflow tersebut langsung muncul di daftar project dan siap dibuka di editor.

### C. Menggunakan `Starter Templates`

MFlow menyertakan 6 template siap pakai langsung dari layar Projects (antara lain `tpl-api-status-log`, `tpl-share-bookmark`, dan `tpl-device-snapshot`) sehingga kamu bisa langsung mempelajari struktur node atau memodifikasinya tanpa mulai dari kosong.

### D. Export `.flow` Secara Aman

Saat kamu menekan **Export .flow** (`CreateDocument`), `mflow-core` (`StripExportSecrets`) otomatis membersihkan nilai variable sensitif, header HTTP sensitif (seperti `Authorization`), serta `secret_token` pada `notify.webhook` sebelum menulis file JSON keluaran, sehingga file `.flow` aman dibagikan ke orang lain atau disimpan ke repository publik.

### E. Catatan Impor `.flow` dari BANYUX Flow (Desktop) ke MFlow (Android)

Sebelum mengimpor workflow dari BANYUX Flow Desktop ke MFlow:
1. Pastikan workflow tidak memakai node khusus desktop (`script.python`, `script.bash`, `script.node`, `script.rust`, `script.exec_binary`, `desktop.*`, `system.*`, `trigger.file_*`, `file.image_resize`). Validator MFlow akan menandai node yang belum didukung sebagai error validasi.
2. Jika memakai `trigger.schedule` dengan `interval_secs` di bawah `900` detik, validator MFlow akan memberi peringatan dan Android `WorkManager` otomatis menaikkan interval efektifnya minimal menjadi `900` detik (15 menit) sesuai aturan OS Android.

---

## 6. Cara Penggunaan 3: Share Sheet Trigger & Jadwal Background (`WorkManager`)

Selain dijalankan manual dari editor, workflow MFlow dapat berjalan melalui dua trigger khusus Android:

1. **Share Sheet Trigger (`trigger.share_in`)**:
   - Tambahkan node `trigger.share_in` di awal workflow lalu simpan.
   - Saat kamu menekan tombol **Share** di browser atau aplikasi lain dan memilih **MFlow**, `MainActivity` meneruskan teks/URL tersebut ke node `trigger.share_in` (field `shared_text`), lalu mengeksekusi workflow tersebut (misalnya untuk menyimpan bookmark ke SAF folder lewat `file.write`).
2. **Scheduled Background Execution (`trigger.schedule`)**:
   - Tambahkan node `trigger.schedule` dengan `mode: "interval"` dan `interval_secs >= 900`.
   - `FlowScheduler` mendaftarkan job periodik ke Android `WorkManager` sehingga workflow berjalan di background walaupun editor tidak sedang dibuka.
