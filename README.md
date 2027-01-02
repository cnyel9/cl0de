# Cl0de

**Agen coding AI lengkap yang jalan langsung di HP Android, tanpa komputer dan tanpa root.**

[![Rilis terbaru](https://img.shields.io/github/v/release/cnyel9/cl0de)](https://github.com/cnyel9/cl0de/releases/latest)
[![Unduhan](https://img.shields.io/github/downloads/cnyel9/cl0de/total)](https://github.com/cnyel9/cl0de/releases)
[![Lisensi](https://img.shields.io/github/license/cnyel9/cl0de)](LICENSE)

### [Unduh APK terbaru](https://github.com/cnyel9/cl0de/releases/latest)

Android 8 ke atas, arm64. Pasang APK-nya, buka aplikasinya, penyiapan pertama mengunduh Ubuntu dan OpenCode sekali, sesudah itu semua jalan di HP.

| Layar utama | Chat | Terminal | Menu chat | Permainan mini |
| --- | --- | --- | --- | --- |
| <img src="docs/screenshots/home.jpg" width="170" alt="Layar utama Cl0de"> | <img src="docs/screenshots/chat.jpg" width="170" alt="Chat di Cl0de"> | <img src="docs/screenshots/terminal.jpg" width="170" alt="Terminal di Cl0de"> | <img src="docs/screenshots/menu.jpg" width="170" alt="Menu chat Cl0de"> | <img src="docs/screenshots/games.jpg" width="170" alt="Permainan mini Cl0de"> |

## Fitur utama

- **OpenCode di HP.** Lingkungan Ubuntu jalan di dalam aplikasi lewat proot, tanpa root. Agen bisa membaca dan mengubah file, menjalankan perintah, dan mengerjakan proyek langsung dari HP.
- **Deep gratis tanpa akun.** Model chat Deep langsung bisa dipakai sejak pasang baru, tanpa daftar dan tanpa API key.
- **Model free dan custom provider.** Model gratis bawaan, plus form provider sendiri buat server AI apa pun yang kompatibel OpenAI atau Anthropic, termasuk server pribadi.
- **Fallback otomatis.** Model free kena limit, chat pindah ke Deep. Deep gagal, chat pindah ke model free. Sekali menyeberang per pesan, tidak berputar.
- **Model offline.** Katalog model lokal yang jalan di HP tanpa internet sesudah diunduh.
- **Dikte Bahasa Indonesia offline.** TinyASR di HP, kata muncul selagi bicara, pack Bahasa Indonesia sekitar 30 MB diunduh sekali pas pertama tap mic.
- **Tampilan Bahasa Indonesia** sebagai bawaan, bahasa lain tetap bisa dipilih di Pengaturan.
- **Editor kode dan Git visual.** Buka file, edit, simpan, lihat diff, stage, commit, fetch, pull, dan push dari tampilan.
- **Katalog MCP sekali tap.** Pasang server MCP dari katalog di halaman Connectors, nyala dan mati dari aplikasi.
- **Preview hasil coding.** Agen bisa memotret halaman hasil coding dan membaca error console-nya.
- **Agen lain.** Halaman khusus Codex, Claude Code, dan Antigravity, CLI resmi dipasang atas tap dan login memakai akun sendiri.
- **Build Android di HP.** Kit build dipasang atas tap dengan ukuran ditampilkan dulu. Batas jujurnya: Java polos dan bungkus web, belum Kotlin dan Compose.
- **Undo redo perubahan agen.** Tiap tugas yang mengubah file punya titik balik. Satu baris tipis di bawah jawaban agen: Lihat, Balikin, lalu Majukan lagi.
- **Terminal beneran.** Menu Terminal di menu samping, sesi tetap hidup, baris tombol ESC, CTRL, ALT, TAB, panah, dan panel kendali server.
- **Mode ringan** buat HP kentang: satu saklar, animasi dan efek berat dikurangi menyeluruh.
- **Cari isi chat**, bukan cuma judul. Pin chat dan kirim file dari aplikasi lain juga ada.
- **Backup dua mode.** Satu file buat pindah HP, pilihan lengkap atau tanpa kunci. Mode lengkap berisi login dan API key, file-nya tidak terenkripsi, simpan baik-baik.
- **Agen jalan layar mati** dengan notifikasi progres dan selesai.
- **Auto update versi resmi.** Aplikasi memeriksa rilis resmi di repo ini dan menawarkan update di dalam aplikasi. Build uji tidak pernah ditawarkan.

Batas yang perlu diketahui: DeepSeek Harness tidak dipasang, model DeepSeek tetap tersedia di menu model. Unduhan besar seperti kit build dan CLI agen lain hanya jalan pas ditap, ukurannya ditampilkan dulu.

## Cara pasang

1. Unduh APK dari [rilis terbaru](https://github.com/cnyel9/cl0de/releases/latest).
2. Pasang APK-nya. Android akan minta izin pasang dari sumber ini, izinkan sekali.
3. Buka Cl0de dan tunggu penyiapan pertama selesai. Unduhannya beberapa ratus MB, pakai Wi-Fi bila bisa.
4. Chat langsung bisa dipakai dengan Deep. Buat tugas coding, pilih model agen atau sambungkan akun OpenCode di Pengaturan.

Update berikutnya datang sendiri lewat aplikasi. Pasang menimpa versi sebelumnya, data aman.

## Cara pakai singkat

- **Chat biasa:** tulis pertanyaan, atau tap mic buat dikte Bahasa Indonesia.
- **Tugas coding:** buka folder proyek, kasih tugasnya, agen yang mengerjakan. Hasilnya bisa dibalikin lewat tombol Balikin di bawah jawaban.
- **File dan Git:** dari menu chat ada File, Perubahan, dan Git buat lihat dan commit sendiri.
- **Terminal:** menu samping, Terminal. Di situ juga ada tombol Mulai, Mulai ulang, dan Berhenti buat server.
- **Pindah HP:** Pengaturan, Backup, pilih lengkap atau tanpa kunci, lalu restore di HP baru.

## Build dari source

Butuh JDK 21, Android SDK dan NDK, dan Rust buat bagian dikte.

```bash
bash native/ears/android.sh
./gradlew :app:assembleRelease
```

Tanpa langkah native, APK tetap jadi, dikte jatuh ke pengenal bicara Android. Signing rilis membaca variabel lingkungan `SIGNING_KEYSTORE_PATH`, `SIGNING_KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS`, dan `SIGNING_KEY_PASSWORD`. Tanpa itu, kunci debug yang dipakai.

## Lisensi

GPL-3.0, lihat file [LICENSE](LICENSE).

---

# Cl0de (English)

**A complete AI coding agent that runs right on your Android phone, no computer and no root.**

[![Latest release](https://img.shields.io/github/v/release/cnyel9/cl0de)](https://github.com/cnyel9/cl0de/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/cnyel9/cl0de/total)](https://github.com/cnyel9/cl0de/releases)
[![License](https://img.shields.io/github/license/cnyel9/cl0de)](LICENSE)

### [Download the latest APK](https://github.com/cnyel9/cl0de/releases/latest)

Android 8 and up, arm64. Install the APK, open the app, and the first setup downloads Ubuntu and OpenCode once. After that, everything runs on the phone.

| Home | Chat | Terminal | Chat menu | Mini games |
| --- | --- | --- | --- | --- |
| <img src="docs/screenshots/home.jpg" width="170" alt="Cl0de home screen"> | <img src="docs/screenshots/chat.jpg" width="170" alt="Chat in Cl0de"> | <img src="docs/screenshots/terminal.jpg" width="170" alt="Terminal in Cl0de"> | <img src="docs/screenshots/menu.jpg" width="170" alt="Cl0de chat menu"> | <img src="docs/screenshots/games.jpg" width="170" alt="Cl0de mini games"> |

## Main features

- **OpenCode on the phone.** An Ubuntu environment runs inside the app through proot, no root. The agent can read and change files, run commands, and work on projects right from the phone.
- **Deep, free, no account.** Deep chat models work from a fresh install, no sign-up and no API key.
- **Free models and custom providers.** Built-in free models, plus a form for any OpenAI or Anthropic compatible AI server, including your own.
- **Automatic fallback.** A free model hits its limit, the chat moves to Deep. Deep fails, the chat moves to a free model. One crossing per message, never a loop.
- **Offline models.** A local model catalog that runs on the phone with no internet once downloaded.
- **Offline Indonesian dictation.** TinyASR on the phone, words appear while you speak, the Indonesian pack is about 30 MB and downloads once on the first mic tap.
- **Indonesian interface** by default, other languages stay available in Settings.
- **Code editor and visual Git.** Open files, edit, save, see diffs, stage, commit, fetch, pull, and push from the interface.
- **One-tap MCP catalog.** Install MCP servers from the catalog on the Connectors page, switch them on and off in the app.
- **Coding preview.** The agent can screenshot the page it built and read its console errors.
- **Other agents.** A dedicated page for Codex, Claude Code, and Antigravity. The official CLIs install on tap and sign in with your own account.
- **Build Android apps on the phone.** The build kit installs on tap with its size shown first. The honest limit: plain Java and web wrappers, not Kotlin and Compose yet.
- **Undo and redo agent changes.** Every task that changes files gets a checkpoint. One slim row under the agent reply: View, Undo, then Redo.
- **A real terminal.** Terminal in the side menu, the session stays alive, an ESC, CTRL, ALT, TAB and arrow key row, and a server control panel.
- **Light mode** for weak phones: one switch, animations and heavy effects reduced everywhere.
- **Search inside chats**, not just titles. Pinned chats and sharing files in from other apps are there too.
- **Two-mode backup.** One file to move phones, full or without keys. The full mode contains sign-ins and API keys and the file is not encrypted, keep it safe.
- **The agent keeps working with the screen off**, with progress and done notifications.
- **Official-version auto update.** The app checks official releases in this repo and offers the update in the app. Test builds are never offered.

Known limits: DeepSeek Harness is not installed, DeepSeek models stay available in the model menu. Large downloads such as the build kit and other agent CLIs only run on tap, with the size shown first.

## Install

1. Download the APK from the [latest release](https://github.com/cnyel9/cl0de/releases/latest).
2. Install the APK. Android asks once to allow installs from this source.
3. Open Cl0de and wait for the first setup. It downloads a few hundred MB, use Wi-Fi if you can.
4. Chat works right away with Deep. For coding tasks, pick an agent model or connect an OpenCode account in Settings.

Later updates arrive through the app itself. Installing over the previous version keeps your data.

## Quick use

- **Plain chat:** type a question, or tap the mic for Indonesian dictation.
- **Coding tasks:** open a project folder, give the task, and the agent does the work. Undo it from the button under the reply.
- **Files and Git:** the chat menu has Files, Changes, and Git to review and commit yourself.
- **Terminal:** side menu, Terminal. The server Start, Restart, and Stop buttons live there too.
- **Moving phones:** Settings, Backup, pick full or without keys, then restore on the new phone.

## Build from source

You need JDK 21, the Android SDK and NDK, and Rust for the dictation part.

```bash
bash native/ears/android.sh
./gradlew :app:assembleRelease
```

Without the native step the APK still builds, and dictation falls back to the Android speech recognizer. Release signing reads `SIGNING_KEYSTORE_PATH`, `SIGNING_KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS`, and `SIGNING_KEY_PASSWORD` from the environment. Without them, the debug key is used.

## License

GPL-3.0, see the [LICENSE](LICENSE) file.

---

by levv
