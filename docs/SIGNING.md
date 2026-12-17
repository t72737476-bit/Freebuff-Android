# Signing APK Freebuff-Android

APK debug ditandatangani dengan **keystore tetap** supaya versi baru bisa
diinstal menimpa versi lama tanpa uninstall (data/rootfs/login tidak hilang).
Android menolak update bila tanda tangan APK baru berbeda dari yang terinstal.

## Keystore tetap

- Lokasi: `freebuff-app/signing/debug.keystore`, yaitu **di luar repo**
  (satu level di atas folder repo). File ini **tidak boleh di-commit** —
  `.gitignore` sudah mengabaikan `*.keystore`, `*.jks`, dan folder `signing/`.
- Alias: `androiddebugkey`, password store/key: `android`
  (nilai debug standar Android yang memang publik; bukan rahasia).
- Sidik jari sertifikat (SHA-256):
  `7A:84:07:70:1A:AC:2B:82:85:53:67:C8:63:78:ED:EE:D4:61:98:06:DD:D6:DE:DB:F5:41:5B:6F:39:2A:ED:96`
- **Cadangkan file ini di tempat aman.** Kalau hilang, APK berikutnya tidak
  bisa lagi menimpa instalasi yang ada dan pengguna harus uninstall dulu
  (kehilangan data aplikasi) — persis yang terjadi pada transisi 0.2.0 →
  0.3.0, karena keystore 0.2.0 hilang. Transisi itu satu kali saja; mulai
  0.3.0 keystore ini dipakai terus.

## Bagaimana Gradle memilih keystore

Di `app/build.gradle.kts` (`signingConfigs.debug`), urutan prioritas:

1. Env `FREEBUFF_KEYSTORE_PATH` bila terisi — dipakai CI (lihat di bawah).
   Password/alias bisa dioverride lewat env `FREEBUFF_KEYSTORE_PASSWORD`,
   `FREEBUFF_KEY_ALIAS`, `FREEBUFF_KEY_PASSWORD`; tanpa env itu dipakai
   fallback debug standar di atas.
2. File `../../signing/debug.keystore` relatif folder modul `app/`
   (= `freebuff-app/signing/debug.keystore`) bila ada — jalur build lokal.
3. Bila keduanya tidak ada: keystore debug default AGP
   (`~/.android/debug.keystore`, dibuat otomatis). Build tetap jalan,
   tapi tanda tangannya **berbeda** dari keystore tetap.

## CI (GitHub Actions): secret `FREEBUFF_KEYSTORE_B64`

Runner CI tidak punya file `signing/debug.keystore`, jadi keystore diteruskan
lewat secret repository:

1. Di mesin yang memegang keystore, buat base64 satu barisnya:

   ```sh
   base64 -w0 freebuff-app/signing/debug.keystore
   ```

   (macOS: `base64 -i freebuff-app/signing/debug.keystore | tr -d '\n'`.)
   Salin hasilnya — jangan tempel ke file di repo, chat publik, atau issue.
2. Di GitHub, buka repo → **Settings** → **Secrets and variables** →
   **Actions** → **New repository secret**.
3. Name: `FREEBUFF_KEYSTORE_B64`, Secret: hasil base64 dari langkah 1,
   lalu **Add secret**.

Workflow (`android-build.yml`, langkah "Prepare fixed debug keystore")
men-decode secret itu ke `$RUNNER_TEMP/freebuff-debug.keystore` dan mengeset
`FREEBUFF_KEYSTORE_PATH` untuk langkah build, sehingga APK CI bertanda tangan
sama dengan APK lokal dan bisa menimpa instalasi sebelumnya.

**Tanpa secret itu**, workflow tetap berhasil build tetapi memakai keystore
debug default milik runner (dengan peringatan `::warning::` di log). APK-nya
bertanda tangan berbeda dari APK lokal — bahkan bisa berbeda antar-run CI —
sehingga tidak bisa meng-update instalasi yang sudah ada; pengguna harus
uninstall dulu. Jadi secret ini wajib diisi agar rilis CI bisa dipakai
sebagai update.
