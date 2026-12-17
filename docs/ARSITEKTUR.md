# Arsitektur Freebuff-Android

```
UI Kotlin/Compose (app)
  └─ core-engine
       ├─ RootfsInstaller   unduh+verifikasi+extract Ubuntu, setup tier, NodeSource, Freebuff
       ├─ ProotRuntime      libproot.so + PROOT_LOADER, --link2symlink, bind /sdcard /dev /proc /sys
       ├─ FreebuffSession   PTY asli (libpty JNI) -> strip ANSI -> parse log -> ChatEvent
       ├─ LoginManager      freebuff login, shim xdg-open -> URL -> browser
       ├─ SessionHistory    baca ~/.config/manicode (riwayat + staircase lokal)
       ├─ ModelDetector     hanya model terdeteksi dari config/sesi, tanpa daftar karangan
       └─ EngineService     foreground service saat engine berjalan
  └─ core-files  FileOps + ZipOps (anti zip-slip)
```

## Keputusan penting

- **Freebuff interaktif-only** (tidak ada mode headless/JSON), jadi UI native
  mengemudikan PTY asli dan mem-parse output terminal secara best-effort.
  Parsing baris Think/Bash/Glob/Review/AD **belum terverifikasi di device**
  dan ditandai di kode; format output Freebuff bisa berubah antarversi.
- **targetSdk 28** disengaja: eksekusi binary dari `nativeLibraryDir` +
  loader proot terbukti di target ini. Konsekuensi: sideload saja,
  bukan Play Store. `jniLibs.useLegacyPackaging=true` agar .so diekstrak.
- **arm64-v8a saja**; rootfs Ubuntu arm64; binary Freebuff linux-arm64 glibc
  butuh `/lib/ld-linux-aarch64.so.1` yang disediakan rootfs Ubuntu.
- **Bundle split**: APK = proot set + libpty + kode + script + lisensi.
  Rootfs, paket apt, Node, Freebuff diunduh saat install pertama.
- **Binary sebagai .b64 di repo** karena jalur push hanya UTF-8; CI dan
  task Gradle `decodeBundledBinaries` men-decode sebelum build.
- Penyimpanan internal di-bind ke guest sebagai `/sdcard`, jadi File Manager
  dan Freebuff melihat file yang sama. Penghapusan bersifat nyata.
- Kredensial login tidak pernah di-log; aplikasi hanya membaca nama/email
  untuk profil.
