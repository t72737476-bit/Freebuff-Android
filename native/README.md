# native/

Kode native milik proyek ini. Binary hasil build ditaruh sebagai prebuilt di
`app/src/main/jniLibs/arm64-v8a/` supaya CI tidak butuh NDK.

## libpty.so (`pty.c`)

Jembatan JNI untuk pseudo-terminal: menjalankan proses anak (proot) dengan
stdin/stdout/stderr terhubung ke PTY slave, supaya program interaktif
(Freebuff CLI) melihat terminal sungguhan.

API persis untuk Kotlin `app.rofscit.freebuff.engine.PtyNative` (object,
tanpa `@JvmStatic` — receiver `jobject`):

```kotlin
object PtyNative {
    init { System.loadLibrary("pty") }
    external fun create(cmd: Array<String>, env: Array<String>, cwd: String?,
                        rows: Int, cols: Int, outPid: IntArray): Int // fd master, -1 gagal; outPid[0] = pid anak
    external fun write(fd: Int, data: ByteArray): Int   // byte tertulis, -1 error
    external fun read(fd: Int, buffer: ByteArray): Int  // blocking; byte terbaca, -1 EOF/error
    external fun resize(fd: Int, rows: Int, cols: Int)  // TIOCSWINSZ -> SIGWINCH
    external fun kill(pid: Int, signal: Int): Int       // 0 sukses, -1 gagal
    external fun close(fd: Int)
    external fun waitPid(pid: Int): Int                 // exit code, atau 128+signal
}
```

Catatan implementasi:

- PTY dialokasikan manual (`posix_openpt` + `grantpt` + `unlockpt` +
  `ptsname_r`, anak `setsid` + `TIOCSCTTY`), bukan `openpty`/`forkpty`:
  bionic tidak punya `-lutil`, dan jalur manual ini identik di semua API
  level target (minSdk 26). Winsize diset di master sebelum `fork`.
- Anak: handler sinyal direset ke `SIG_DFL`, mask sinyal dikosongkan,
  semua fd > 2 ditutup, `chdir(cwd)` bila diberikan, lalu `execve`.
  Bila `cmd[0]` tanpa `/`, PATH dicari dari `env` anak (bukan environ
  proses app). Exec gagal → exit 127, chdir gagal → exit 126.
- `read` blocking dan mengembalikan -1 saat EOF/EIO (slave tertutup).
  Jalankan di thread khusus; jangan panggil dari main thread.
- `waitPid` blocking; panggil sekali per pid (reap zombie).

Build ulang: lihat `CMakeLists.txt` (ada perintah clang satu baris yang
dipakai untuk binary yang dikirim, NDK r27c, `--target=aarch64-linux-android26`).

## Binary pihak ketiga

`libproot.so`, `libproot-loader.so`, `libtalloc.so`, `libandroid-shmem.so`
bukan dibangun di sini — diambil dari paket resmi Termux dan di-patch
seperlunya. Lihat `tools/native-manifest.md` (versi terpinn + hash) dan
`tools/fetch-proot.sh` (script reproduksi). Lisensi di
`app/src/main/assets/licenses/`.
