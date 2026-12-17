# Rencana pembuatan proyek Freebuff-Android

Disetujui user 2026-12-17: buat full proyek sekarang, rencanakan dulu,
pemeriksaan code 2x, workflow dipush user sendiri.

## Urutan pembuatan
1. Fondasi repo: Gradle wrapper, version catalog, modul app/core-engine/core-files,
   package app.rofscit.freebuff, compileSdk 35, targetSdk 28, minSdk 26, arm64 saja.
2. Bundle native: ambil proot fork Termux (libproot, libproot-loader, libtalloc,
   libandroid-shmem) versi terpinn + hash, patch DT_NEEDED, lisensi;
   tulis + compile libpty.so (JNI PTY) dari source C di repo.
3. core-engine: RootfsInstaller (unduh+checksum+extract Ubuntu 24.04),
   PackageTiers (Lite/Recommended/Max, NodeSource), ProotRuntime,
   FreebuffSession (PTY), LoginInterceptor (shim xdg-open),
   SessionHistory, ModelDetector, EngineService.
4. core-files: FileOps (salin/potong/tempel/hapus/rename), ZipOps (kompres/ekstrak).
5. Assets: bootstrap.sh, setup-*.sh, install-freebuff.sh, shim xdg-open,
   manifest.json (URL+SHA-256 rootfs), lisensi.
6. UI Compose + sistem gerakan ala Lenis (ui/motion): splash, izin (Izinkan/✓),
   pilih paket, install, splash login (skip), Home, Chat native, File Manager+editor,
   Profil (staircase lokal, bahasa, logout), ikon vektor XML, logo user.
7. Pemeriksaan code 1: compile assembleDebug + lint lokal (JDK17+SDK di workspace),
   perbaiki semua error.
8. Pemeriksaan code 2: reviewer independen audit terhadap spek user + risiko
   compile/runtime/keamanan, perbaiki temuan, rebuild.
9. Buat repo GitHub Freebuff-Android, push semua kecuali .github/workflows/*.
   User push workflow -> CI build pertama -> perbaiki log bila ada.
