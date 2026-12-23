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
- **2026-12-21 — MVP Fase 1: Mode Tamu (Beranda, Cari, & Playback Audio)**
  - Memperbarui Rust toolchain CI ke `stable` (`rust-version = "1.87"`), mengaktifkan feature `bindgen` pada `rquickjs` dengan `libclang-dev` dan `BINDGEN_EXTRA_CLANG_ARGS`, serta menggunakan Gradle `9.3.1` pada `.github/workflows/build.yml`.
  - Memporting modul inti ke `ytm-core/src/core/`: `model.rs` (tanpa `egui`), `quality.rs` (`lofty` di belakang feature `local-files`), `stream_net.rs` (`second_host`, `expires_at_secs`), `innertube.rs` (`VISIONOS`, `VISIONOS_HLS` manifest `.m3u8`, `IOS_PRODUCER`), `webmusic.rs` (`SAPISIDHASH` tanpa `uuid`), `ytmapi.rs` (pakai `ClockInfo` Android), `ytm.rs` (parsing Home & Search), dan `backend.rs` (koordinator + fallback HLS).
  - Mengekspos `home_shelves`, `search_tracks`, `resolve_audio`, `mark_visionos_hls`, dan `mark_stream_refused` lewat UniFFI `CoreHandle` (`ffi/api.rs`, `ffi/types.rs`) dan menyinkronkan stub Kotlin `uniffi/ytm_core/ytm_core.kt`.
  - Menyambungkan `CoreRepository`, `AeriViewModel`, `PlaybackService` (per-item `User-Agent`, `LoudnessEnhancer`, fallback HTTP 403 ke HLS), serta layar Compose `HomeScreen`, `SearchScreen`, dan `MiniPlayerBar`.

- **2026-12-22 — Fitur lanjutan dari referensi `src/` upstream**
  - Menambahkan modul Rust baru di `ytm-core/src/`: `lyrics_cache.rs` (cache lirik lokal di `files/lyrics_cache`), `history.rs` (riwayat pemutaran `history.json`), `ratings.rs` (like/dislike lokal `ratings.json`), `offline_playlists.rs` (snapshot playlist `offline_playlists.json`), `link.rs` (parser tautan YouTube Music + Spotify/Deezer/Tidal/SoundCloud/Apple Music/Bandcamp), `shuffle.rs` (shuffled dengan sebaran artis/album), dan `audio/` (`limiter.rs`, `reverb.rs`, `spectrum.rs`, `tempo.rs`).
  - Mengekspos fitur baru lewat `ffi/api.rs` + `ffi/types.rs`: `cached_lyrics`, `fetch_lyrics_uncached`, `clear_lyrics_cache`, `record_play`, `history_entries`, `remove_history_entry`, `clear_history`, `resolve_external_link`, `rate_song`, `song_rating`, `shuffle_tracks`, `related_shelves`, `offline_playlists`, `set_tempo`, `push_spectrum`, serta objek UniFFI `AudioLimiter`, `AudioReverb`, `TempoControl`, `SpectrumAnalyzer`.
  - Backend (`core/backend.rs`, `core/ytm.rs`) kini mengambil radio/lagu terkait dari endpoint InnerTube `next`, menyinkronkan rating akun saat login, dan me-resolve tautan layanan musik lain melalui oEmbed/API metadata lalu mencari di YouTube Music.
  - Android: `CoreRepository` + `AeriViewModel` tersambung ke riwayat, rating, lagu terkait, playlist offline, link parser, dan shuffle; `AudioFxStore` + `AeriAudioProcessor` (Media3) mendapat limiter look-ahead, Freeverb, dan analyzer spektrum 24-band; `PlaybackService` menerapkan kecepatan/pitch via `PlaybackParameters`.
  - Compose UI: tombol like/dislike dan tombol lagu terkait + `RelatedSheet` + visualizer spektrum di Now Playing; seksi Riwayat Pemutaran dan Playlist Tersimpan (Offline) di tab Koleksi; kartu Kecepatan, Nada & Reverb di layar Equalizer; intent-filter `VIEW` untuk membuka tautan musik langsung di Aeri.
  - Membersihkan warning `unexpected_cfgs` (`local-files`) lewat konfigurasi `[lints.rust]` di `ytm-core/Cargo.toml`.
- **2026-12-22 — Port penuh mesin DSP audio (`src/audio/` upstream)**
  - Menambahkan modul Rust `ytm-core/src/audio/eq.rs` (equalizer 10-band: peaking biquad RBJ, fitting least-squares Välimäki/Liski, `headroom_db`, glide state machine) dan `ytm-core/src/audio/stereo.rs` (crossfeed Bauer/libbs2b, mono, balance constant-power) yang diport langsung dari upstream.
  - Menulis ulang `AeriAudioProcessor.kt` menjadi port 1:1 `eq.rs` (fitted gains, headroom, pre-gain ramp per blok, bypass flat), `stereo.rs` (glide 20 ms, ganti crossfeed menunggu mix turun, idle bypass), `limiter.rs` (look-ahead 2 ms, peak deque monotonik, `boost()`, ceiling 0.891), `reverb.rs` (Freeverb spread 23, mono frame), dan `spectrum.rs` (24 band, jendela 1024 frame).
  - Limiter kini selalu aktif seperti upstream; sakelar `noClip` hanya mengatur headroom EQ.
- **2026-12-22 — Port penuh fitur inti (`history`, `lyrics_cache`, `offline_playlists`, `tempo`)**
  - `history.rs`: model play penuh (`open`, `done`, `changed`, `stopped`, `quit`, `crash`), `heard_ms`/`length_ms`/`counted`/`skipped`, konteks & akun, pemulihan file rusak (`history-damaged-*.json`), backup mingguan (`history-backup.json`), dan `export_jsonl`; play `open` saat crash menjadi `crash`.
  - `lyrics_cache.rs`: startup sweep + sweep tiap 25 tulis, aturan `cacheable(all_ok, duration)`, dan lirik kustom pengguna di `lyrics_custom/` (`save_custom_lyrics`, `custom_lyrics`, `has_custom_lyrics`, `clear_custom_lyrics`) yang tidak kedaluwarsa.
  - `offline_playlists.rs`: snapshot dikelompokkan per scope login/channel, migrasi format lama, batas 50 playlist, dan pembersihan scope saat ganti akun.
  - `audio/tempo.rs`: port penuh WSOLA (Hann window, pencarian cross-correlation, buffering/seek) + resampler sinc Blackman, plus `TempoControl.process_interleaved`.
  - Android: `PlaybackService`/`AeriViewModel`/`CoreRepository` melacak play penuh (`begin_play`, progress tiap 30 dtk, `finish_play` dengan alasan) dan menampilkan riwayat terbaru.
- **2026-12-22 — Unduhan audio offline nyata (`downloads.rs`)**
  - Menambahkan `ytm-core/src/downloads.rs`: unduhan lagu per-stream (progressive) ke folder privat `downloads/` + indeks atomik `downloads.json`, ukuran/MIME/waktu unduh tersimpan, hapus satu/semua dengan pembersihan file audio.
  - UniFFI `CoreHandle`: `download_track`, `offline_tracks`, `offline_track_path`, `remove_download`, `clear_downloads`, record baru `OfflineTrack` (stream HLS ditolak dengan pesan jelas).
  - Android: `PlaybackService` memakai `DefaultDataSource` sehingga file `file://` hasil unduhan bisa diputar langsung tanpa jaringan; `AeriViewModel`/`CoreRepository` memutar lagu offline lebih dulu sebelum resolve jaringan dan mengelola antrean unduh playlist.
  - UI: tombol unduh/hapus di Now Playing, tombol "Unduh untuk Offline" di halaman playlist/album, dan seksi "Lagu Offline" di tab Koleksi (putar, hapus satu, hapus semua).
- **2026-12-22 — Ekspor playlist (`playlist_export.rs`)**
  - Menambahkan `ytm-core/src/playlist_export.rs` (port upstream): baris metadata urut asli (`position`, `title`, `artists`, `album`, `durationSeconds`, `videoId`, `url`), JSON camelCase, CSV dengan BOM UTF-8 + CRLF + proteksi sel mirip formula (`'`).
  - UniFFI: `export_playlist_json`, `export_playlist_csv`; Android: tombol "Ekspor CSV" dan "Ekspor JSON" di halaman koleksi yang membuka share sheet sistem.

- **2026-12-22 — Tampilan & font kustom (`ThemeStore`)**
  - Menambahkan `ThemeStore.kt` (SharedPreferences `aeri_theme`): 8 preset warna aksen (default Aeri Coral `#FF4E45`), mode tema Ikuti Sistem / Gelap / Terang, pilihan font (Sistem, Poppins, Bebas Neue, Serif, Monospace), skala teks 85–125%, dan radius sudut UI 4–28 dp.
  - Menambahkan font open-source Poppins (Regular/Medium/SemiBold/Bold) dan Bebas Neue ke `res/font/`; `Type.kt`/`Theme.kt` kini membangun skema warna dari aksen pilihan, tipografi dinamis, dan bentuk sudut dinamis.
  - `SettingsScreen` mendapat kartu "Tampilan" untuk mengubah semua opsi di atas; `MainActivity` menginisialisasi `ThemeStore` dan `AudioFxStore`.

- **2026-12-22 — Scrobble Last.fm & ListenBrainz (`ScrobbleManager`)**
  - Menambahkan `app/.../scrobble/ScrobbleManager.kt` (port `listenbrainz.rs` + `lastfm.rs`): `now playing` saat lagu mulai, scrobble setelah setengah durasi atau 4 menit (lagu < 30 dtk diabaikan), antrean offline persisten (`lb_queue`/`lf_queue`), batching (100 listen LB, 50 scrobble Last.fm), tanda tangan MD5 Last.fm, validasi token/server kustom ListenBrainz, dan auto-signout saat token/sesi dicabut.
  - `AeriViewModel` memanggil hook saat play dimulai, tiap tick progres, dan saat play berakhir.
  - `SettingsScreen` mendapat kartu "Scrobble" untuk menghubungkan/memutuskan ListenBrainz (token + server opsional) dan Last.fm (API key/secret + alur izin browser + tombol Selesaikan).

- **2026-12-22 — Pemutaran video & grafik "Most replayed" (heatmap)**
  - Menambahkan `app/.../playback/VideoResolver.kt` (InnerTube iOS/Android, pilih stream MP4 muxed progresif hingga 720p) dan layar `VideoPlayerScreen.kt` (ExoPlayer + `PlayerView` full-screen, kontrol, layar tetap menyala, lanjut dari posisi audio dan kembali ke audio di posisi video saat ditutup).
  - Tombol video di Now Playing memanggil `AeriViewModel.openVideoMode()`; audio dijeda, video diputar dari posisi lagu, lalu saat ditutup audio dilanjutkan di posisi video.
  - Menambahkan `HeatmapClient.kt` (port `heatmap.rs`: youtube.com WEB `next`, `fallingFit` pool-adjacent-violators, blur, peak, interpolasi monotone cubic Fritsch–Carlson) dan menampilkannya di atas seek bar Now Playing.

- **2026-12-22 — Jam / Dengar Bersama (`JamClient`)**
  - Menambahkan `app/.../jam/JamClient.kt` (port `jam.rs`): kode room 6 karakter (tanpa 0/O/1/I/L, dukung format `JM` Morphe), tautan bagikan `aerimusic.app/jam/?c=`, WebSocket ke `wss://jam.aerimusic.app/jam/<kode>`, sinkronisasi jam server (`ping`/`pong` RTT terbaik), rejoin otomatis hingga 6 kali, validasi pesan, perintah tamu (`add`, `next`, `toggle`, `skip`, `prev`, `seek`, `jump`), kontrol izin host (`control`, `queue`), dan pengiriman state/tick.
  - `AeriViewModel` memegang `jamState`: host menyiarkan antrean/posisi tiap detik, tamu mengikuti lagu & posisi host (resolve, seek, play/pause), permintaan tamu diterapkan host, dan tautan `aerimusic.app/jam` ditangani di `handleLink`.
  - Kartu "Jam — Dengar Bersama" di `SettingsScreen`: buat room, gabung dengan kode, bagikan kode, sakelar izin tamu untuk host, jumlah anggota, dan tombol keluar/akhiri room.

- **2026-12-22 — Cache audio streaming (`AudioCacheStore`)**
  - Menambahkan `AudioCacheStore.kt` (port `audio_cache.rs`): cache LRU Media3 `SimpleCache` di `audio_cache/`, batas 1/2/5/10 GB (default 2 GB), nonaktif default, ukuran terpakai, dan hapus cache.
  - `PlaybackService` membungkus `OkHttpDataSource` dengan `CacheDataSource` saat cache aktif; `app/build.gradle.kts` + `libs.versions.toml` menambah `media3-datasource-cache:1.5.1`.
  - Kartu "Cache Audio Streaming" di `SettingsScreen` untuk sakelar, pilihan kapasitas, ukuran terpakai, dan tombol bersihkan.

- **2026-12-22 — Terjemahan & romanisasi lirik (`LyricsExtrasClient`)**
  - Menambahkan `LyricsExtras.kt` (port `translate.rs`): Unison endpoint untuk terjemahan + romanisasi sekaligus, fallback Google Translate (`translate.googleapis.com` / `clients5.google.com`) dengan pemisah batch, cache hasil di `lyrics_extras/` (hash baris + target bahasa), dan target bahasa mengikuti locale perangkat (`in` → `id`).
  - `LyricsPanel` di Now Playing mendapat tombol "Terjemahkan Lirik" (tampilkan/sembunyikan) yang menampilkan romanisasi dan terjemahan per baris lirik.

- **2026-12-22 — A-B repeat (`AbLoopState`, port `ui/ab_loop.rs`)**
  - Menambahkan loop A-B di `AeriViewModel`: `setAbLoopStart`, `setAbLoopEnd`, `clearAbLoop`, aturan minimal 1 detik, end dibatasi 0,5 detik sebelum akhir lagu, loop kembali ke A saat posisi mencapai B (tiap tick, bukan untuk tamu Jam), dan loop direset saat ganti lagu.
  - Chip `A`, `Set B`, dan `Hapus Loop` ditambahkan di Now Playing dekat seek bar.

- **2026-12-22 — Kelola playlist pengguna (port `ytm::create_playlist`, `add_videos`, `delete_playlist`)**
  - Modul Rust baru `ytm-core/src/playlists.rs` (`create`, `add_videos` dengan opsi duplikat, `delete`) memakai `Api::call(..., auth = true)` dan memeriksa status `SUCCEEDED`.
  - FFI `CoreHandle` mendapat `createPlaylist`, `addToPlaylist`, `deletePlaylist` (stub UniFFI ikut disinkronkan); `CoreRepository` dan `AeriViewModel` (`createPlaylist`, `addToPlaylist`, `deletePlaylist`) memakainya.
  - Now Playing mendapat tombol "Simpan ke playlist" dengan dialog: buat playlist baru dari lagu aktif atau tambahkan ke playlist yang ada; halaman detail playlist mendapat tombol "Hapus Playlist".

- **2026-12-22 — Edit playlist & hapus lagu dari playlist**
  - `playlists.rs` mendapat `remove_videos` (`ACTION_REMOVE_VIDEO_BY_VIDEO_ID`) dan `edit` (`ACTION_SET_PLAYLIST_NAME`/`DESCRIPTION`/`PRIVACY`); FFI, stub, `CoreRepository`, dan `AeriViewModel` (`removeFromPlaylist`, `editPlaylist`) diperluas.
  - Halaman detail playlist milik pengguna kini punya tombol "Edit Playlist" (dialog nama + deskripsi), tombol hapus per lagu, dan tombol "Hapus Playlist" (hanya untuk playlist berawalan `VL`).

- **2026-12-22 — Mode karaoke lirik**
  - Di `LyricsPanel`, baris lirik aktif yang tersinkron kini menyorot kata per kata mengikuti posisi pemutaran (kata yang sudah lewat berwarna aksen, kata saat ini tebal, sisanya redup) dengan tombol "Karaoke: Aktif/Mati".

- **2026-12-22 — Timer tidur**
  - `AeriViewModel`: `sleepTimerEndsAt` + `setSleepTimer(minutes)`; tiap tick pemutaran memeriksa timer dan menjeda otomatis saat habis sambil memberi notifikasi.
  - Kartu "Timer Tidur" di Pengaturan dengan pilihan 15m/30m/45m/1j dan tombol batalkan.

- **2026-12-22 — Tag editor file offline (ID3v2)**
  - Modul Rust baru `ytm-core/src/tags.rs` (tanpa dependensi): parse ID3v2.3/2.4 (encoding latin-1/UTF-16/UTF-8, extended header) dan tulis ulang tag ID3v2.3 (`TIT2`, `TPE1`, `TALB`, `TCON`, `TDRC`) sambil mempertahankan byte audio setelah tag lama.
  - FFI `readFileTags`/`writeFileTags` + tipe `FileTags` (stub sinkron), `CoreRepository`, `AeriViewModel` (`openTagEditor`, `saveFileTags`).
  - Daftar lagu offline di Library mendapat tombol edit per lagu dengan dialog Judul/Artis/Album/Genre/Tahun; menyimpan menulis tag ke file audio offline.

- **2026-12-22 — Command palette & transisi lagu (crossfade/gapless)**
  - `CommandPalette.kt` baru (port `ui_palette.rs`): skor fuzzy (fold aksen, awal kata, inisial, typo swap/one-edit, boost prefiks & label penuh), pengelompokan per grup, dialog pencarian halaman/aksi/playlist lewat tombol kaca pembesar di top bar.
  - `PlaybackOptionsStore.kt` baru (crossfade 0/3/6/10 dtk, gapless on/off); `AeriViewModel` menurunkan volume bertahap di akhir lagu lalu lanjut ke lagu berikutnya, kartu "Transisi Lagu" di Pengaturan.
  - Command palette baru ada commit tanpa entri CHANGES; entri ini mencakup keduanya.

- **2026-12-22 — Komentar lagu**
  - Modul Rust baru `ytm-core/src/comments.rs` (port `ytm::comments`): token tab Comments dari `next`, ambil halaman komentar, parser dua bentuk (`commentEntityPayload` dan `commentRenderer`), token halaman berikutnya, aksi komentar (reply/like) sebagai akun.
  - FFI `songComments`/`songCommentsMore` + tipe `SongComment` (stub sinkron), `CoreRepository`, `AeriViewModel` (`commentsState`, `loadComments`).
  - Tombol komentar di Now Playing membuka `CommentsSheet` (daftar komentar: penulis, isi, jumlah suka, waktu).

- **2026-12-23 — Rapikan picker playlist, karaoke, komentar lanjutan, gapless**
  - Picker "Simpan ke Playlist" kini hanya menampilkan playlist milik akun (`PL…`, sesuai `playlists_to_add_to` upstream), memuat ulang daftar saat dialog dibuka, dan menampilkan pesan bila belum ada playlist.
  - Lirik: FFI `LyricLine` mendapat `parts` (`LyricPart`: `start_ms`, `end_ms`, `text`, `background`); lirik word-synced memakai waktu asli tiap kata, lirik line-synced membagi durasi baris ke kata-kata menurut panjang huruf (port `spread` upstream). Highlight karaoke di `NowPlayingSheet` hanya menyalakan kata mulai waktu mulainya, dengan warna bertahap sampai kata selesai.
  - Komentar: `songComments`/`songCommentsMore` kini mengembalikan `CommentsPage` (`comments`, `has_more`) dan menyimpan token halaman berikutnya di `CoreHandle`; `CoreRepository.songCommentsMore`, `AeriViewModel.loadMoreComments`, dan tombol "Muat Lebih Banyak Komentar" (dengan status memuat/coba lagi) di `CommentsSheet`.
  - Gapless: `AeriViewModel` me-resolve lagu berikutnya 4 detik sebelum akhir lalu menambahkannya ke antrean Media3 untuk sambung tanpa jeda; saat gapless mati tidak ada antrean awal dan lagu berikutnya mulai setelah jeda singkat 350 ms. Antrean prefetch dibersihkan saat ganti lagu/acak/ulang/hapus antrean.

## Kepatuhan Lisensi

- Simpan salinan penuh file `LICENSE` (GPL-3.0-only) dari repository upstream
  `grapedjuice/ytm-rs` di root repository ini.
- Seluruh source code hasil modifikasi (`ytm-core/` dan aplikasi Android yang
  me-link `libytm_core.so`) tetap didistribusikan di bawah lisensi `GPL-3.0-only`.
