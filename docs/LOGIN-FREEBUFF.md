# Login Freebuff (device-code)

> Status: **belum terverifikasi di device.** Alur di bawah berdasarkan
> riset Freebuff CLI; perintah persis (`freebuff login`), format
> `credentials.json`, dan pola output terminal perlu dikonfirmasi saat
> pertama kali dijalankan di HP.

## Alur

1. Aplikasi menjalankan `freebuff login` di dalam proot Ubuntu lewat PTY
   asli (`LoginManager.startLogin` + `PtyNative`), dengan environment
   `BROWSER=/usr/local/bin/xdg-open`.
2. Freebuff memakai device-code flow: CLI menampilkan URL
   `https://freebuff.com/login?auth_code=...` lalu melakukan polling
   status login ke server.
3. URL ditangkap aplikasi dari dua jalur:
   - **Shim xdg-open** (`app/src/main/assets/scripts/xdg-open`, disalin
     installer ke `/usr/local/bin/xdg-open` di rootfs): saat Freebuff
     "membuka browser", shim menulis URL ke `/shared/login-url.txt`.
     `/shared` ter-bind ke `filesDir/shared` di host, jadi aplikasi
     membacanya langsung.
   - **Regex output PTY** sebagai cadangan, bila CLI hanya mencetak URL
     tanpa memanggil browser.
4. Aplikasi memanggil callback `onUrl` sekali; UI membuka URL di
   browser/Custom Tab. User login di web, lalu kembali ke aplikasi.
5. Polling CLI mendeteksi login selesai dan menyimpan kredensial ke
   `~/.config/manicode/credentials.json` di rootfs
   (`filesDir/rootfs/root/.config/manicode/credentials.json` di host).
6. `LoginManager` menunggu file itu muncul (timeout 5 menit) dan
   mengembalikan sukses. Bila user melewati login (skip), chat tetap
   bisa dibuka dan login bisa diulang dari Home/Profile.

## Aturan keamanan

- Isi `credentials.json` **tidak pernah di-log**. `isLoggedIn()` hanya
  memeriksa keberadaan field `authToken` non-kosong; `profile()` hanya
  membaca `name`/`email` (termasuk varian bersarang di objek `user`).
- `logout()` menghapus `credentials.json`.
- Satu akun hanya punya **satu sesi Freebuff aktif** pada satu waktu;
  login di tempat lain bisa menendang sesi di aplikasi ini.
- Shim xdg-open hanya meneruskan URL, tidak pernah kredensial.

## Yang perlu diverifikasi di device

- Apakah subcommand-nya benar `freebuff login`, atau login otomatis
  terpicu saat menjalankan `freebuff` pertama kali tanpa kredensial.
- Apakah CLI memanggil `$BROWSER`/`xdg-open`, atau hanya mencetak URL
  (kedua jalur sudah ditangani).
- Nama field persis di `credentials.json` (`authToken`, `name`, `email`
  diasumsikan; sesuaikan `LoginManager` bila berbeda).
- Format output terminal untuk parser chat (`FreebuffSession`):
  baris Think/Bash/Glob/Review/AD saat ini ditebak dari pola umum.
- Sintaks melanjutkan sesi (`freebuff --continue <id>` diasumsikan).
- Lokasi/format file riwayat sesi di `~/.config/manicode` untuk
  `SessionHistory` dan field model untuk `ModelDetector`.
