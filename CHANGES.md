# Catatan Modifikasi (GPL-3.0-only)

Proyek ini adalah fork dan port Android dari **ytm-rs v0.5.0** ("Aeri")
- Upstream: https://github.com/grapedjuice/ytm-rs
- Lisensi: GNU General Public License v3.0 only (`GPL-3.0-only`)

Sesuai persyaratan GPLv3 Pasal 5(a), file ini mencatat perubahan signifikan
dari source code upstream:

## Perubahan Utama (Porting Android)

- **2026-12-20 — Inisialisasi workspace & CI**
  - Menambahkan root `Cargo.toml` (workspace Rust 2024, `resolver = "3"`, `rust-version = "1.85"`).
  - Menambahkan `ytm-core/Cargo.toml` (`cdylib` + `lib` dengan UniFFI `0.29`, `cli` feature terpisah untuk `uniffi-bindgen`).
  - Mengganti backend TLS `reqwest` dari `default-tls` (OpenSSL) menjadi `rustls-tls` agar bebas ketergantungan OpenSSL pada target `aarch64-linux-android`.
  - Menghapus dependency khusus desktop dari `ytm-core` (`eframe`, `egui`, `rodio`, `tao`, `wry`, `keyring`, `souvlaki`, `winit`, `winresource`, `rfd`, `openh264`, dll.).
  - Menunda modul Fase 2 (`sources`, `dash`, offline download, `turnstile`) agar MVP Fase 1 fokus pada Browse, Search, Library/Playlist, Guest/Google Login WebView, dan Playback Audio/Video via Android Media3/ExoPlayer.
  - Menambahkan `.github/workflows/build.yml` untuk build otomatis satu ABI (`arm64-v8a` / `aarch64-linux-android`).
- **2026-12-20 — Skeleton `ytm-core` & kerangka Android Compose/Media3**
  - Menyalin `LICENSE` (GPL-3.0-only) asli ke root repository dan `yt.solver.lib.min.js` + `yt.solver.core.min.js` ke `ytm-core/assets/ejs/`.
  - Memporting `src/jsc.rs` (batas stack Android 6 MiB pada worker thread 8 MiB), `src/locale.rs`, `src/i18n.rs` (tanpa `fluent_templates`/`sys_locale`/`OUT_DIR/locales.rs`), dan `src/link.rs` (tanpa `egui::Event`/Fase 2).
  - Menambahkan lapisan UniFFI `ytm-core/src/ffi/` (`CoreHandle`, `SecretStore`, `EventListener`), `ytm-core/src/platform/` (`vault`, `proxy` rustls-tls, `clock`), dan binary `src/bin/uniffi-bindgen.rs`.
  - Mengonfigurasi Gradle (`media3` 1.5.1, `jna` 5.17.0, `coil`, `applicationId` unik), `AndroidManifest.xml` (izin jaringan/foreground `mediaPlayback`/notifikasi), ikon adaptif Aeri, `AndroidSecretStore` (Android Keystore AES-GCM), `GoogleSignInWebView` (wipe cookie otomatis), `PlaybackService` (Media3 + `OkHttp` failover `second_host` + `LoudnessEnhancer`), dan shell Jetpack Compose Material 3.

## Kepatuhan Lisensi

- Simpan salinan penuh file `LICENSE` (GPL-3.0-only) dari repository upstream
  `grapedjuice/ytm-rs` di root repository ini.
- Seluruh source code hasil modifikasi (`ytm-core/` dan aplikasi Android yang
  me-link `libytm_core.so`) tetap didistribusikan di bawah lisensi `GPL-3.0-only`.
