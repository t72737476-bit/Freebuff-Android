# Freebuff-Android

Aplikasi Android (Kotlin + Jetpack Compose) yang menjalankan **Freebuff CLI asli**
di dalam **Ubuntu 24.04 (proot)** — tanpa root, tanpa Termux.

- UI chat native Android: bubble, log Think/Bash collapsible, review code,
  tombol kirim (Enter = baris baru), New Chat, tanpa bar extra-keys.
- File Manager ala ZArchiver untuk seluruh penyimpanan internal
  (kompres zip, salin, potong, tempel, hapus, ubah nama, salin path, editor teks).
- Profil: foto/nama, bahasa Indonesia/English, staircase aktivitas lokal
  7 hari, logout. Ketuk foto/nama saat belum login = login Freebuff.
- Gerakan UI ala Lenis versi native: scroll berfisika, tombol membal (spring),
  transisi halaman/tab, pill navigasi meluncur.

## Cara kerja

APK hanya membundle engine native (proot fork Termux + loader + libtalloc +
libandroid-shmem + libpty JNI), kode aplikasi, script setup, dan lisensi.
Saat install pertama aplikasi mengunduh:

1. `ubuntu-base-24.04.5-base-arm64.tar.gz` dari cdimage.ubuntu.com
   (diverifikasi SHA-256 dari SHA256SUMS resmi),
2. paket apt sesuai pilihan **Lite / Recommended / Max** (Max < 2 GB),
3. Node.js dari NodeSource (bukan apt nodejs/npm Ubuntu),
4. Freebuff via `npm install -g freebuff`.

Login memakai device-code flow Freebuff: URL login ditangkap shim `xdg-open`
lalu dibuka di browser; kredensial tersimpan di rootfs
(`~/.config/manicode/credentials.json`) dan tidak pernah di-log aplikasi.

## Build

Butuh JDK 17 + Android SDK 35. `compileSdk 35`, `targetSdk 28` (disengaja,
agar eksekusi binary proot terbukti; aplikasi sideload), `minSdk 26`,
arm64-v8a saja.

```bash
# dari clone bersih: decode binary dulu (lihat di bawah), lalu:
./gradlew :app:assembleDebug
```

Catatan binary di repo: file binary (`.so`, `logo.png`, `gradle-wrapper.jar`)
disimpan sebagai teks base64 `*.b64` di `bundled-binaries/` (cermin path
aslinya) karena jalur push yang dipakai hanya menerima UTF-8. Langkah CI
dan task Gradle `decodeBundledBinaries` men-decode-nya kembali sebelum
build. Untuk build lokal dari clone bersih, decode manual dulu:

```bash
(cd bundled-binaries && find . -name '*.b64' -print0 | while IFS= read -r -d '' f; do
  mkdir -p "../$(dirname "$f")"
  base64 -d "$f" > "../${f%.b64}"
done)
chmod +x gradlew
```

## Struktur

```
app/          UI Compose + navigasi 3 tab + onboarding + chat + file manager + profil
core-engine/  proot runtime, installer rootfs/paket, sesi Freebuff PTY, login, riwayat
core-files/   operasi file + zip
native/       source C libpty (JNI PTY)
tools/        script ambil/patch binary proot + manifest hash
docs/         arsitektur, paket install, login, rencana
```

Lihat `docs/ARSITEKTUR.md`, `docs/PAKET-INSTALL.md`, `docs/LOGIN-FREEBUFF.md`.

## Lisensi pihak ketiga

proot (fork Termux) GPL-2.0, talloc LGPL-3.0-or-later, libandroid-shmem
BSD-3-Clause. Teks lisensi + atribusi + tautan source ada di
`app/src/main/assets/licenses/`. Freebuff adalah produk tim Codebuff;
aplikasi ini klien tidak resmi yang menjalankan CLI resminya, iklan mode
gratis Freebuff tetap ditampilkan.
