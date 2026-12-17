# Manifest binary native (arm64-v8a)

Diambil 2026-12-17 dari repo paket resmi Termux
(`https://packages.termux.dev/apt/termux-main/`, indeks
`dists/stable/main/binary-aarch64/Packages`). SHA-256 .deb di bawah cocok
dengan indeks tersebut. Reproduksi: `tools/fetch-proot.sh` (teruji,
menghasilkan hash file final yang sama persis).

## Paket terpinn

| Paket | Versi | URL sumber | SHA-256 .deb |
|---|---|---|---|
| proot | 5.1.107.105 | https://packages.termux.dev/apt/termux-main/pool/main/p/proot/proot_5.1.107.105_aarch64.deb | `da329490a50b9708d3be17357013cb3cd1c20b84c1849b51d437cb19ea2b1439` |
| libtalloc | 2.5.0 | https://packages.termux.dev/apt/termux-main/pool/main/libt/libtalloc/libtalloc_2.5.0_aarch64.deb | `556591f43bb773ad8777e1a29522640866a55f95dab71914418b94a8c58ad5a7` |
| libandroid-shmem | 0.7 | https://packages.termux.dev/apt/termux-main/pool/main/liba/libandroid-shmem/libandroid-shmem_0.7_aarch64.deb | `0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6` |

## File final di `app/src/main/jniLibs/arm64-v8a/`

| File | Asal di paket | Ukuran (byte) | SHA-256 |
|---|---|---|---|
| `libproot.so` | proot: `usr/bin/proot` | 295928 | `577609ff1402a3e48ebdaec0f9225c9dd6b61892e6b838b0de25611508177d17` |
| `libproot-loader.so` | proot: `usr/libexec/proot/loader` | 18136 | `1da54355333cca3fb6ee10e3b82a24df24fb230c99241ce83809bf9e240609b5` |
| `libtalloc.so` | libtalloc: `usr/lib/libtalloc.so.2.5.0` | 33592 | `2c33f4403f54c582a5e6abe0e254a579fee4cca0206cd4a7a21f20090cfd46d5` |
| `libandroid-shmem.so` | libandroid-shmem: `usr/lib/libandroid-shmem.so` | 14432 | `2ec1856bf6430dd5c65e5a6f274dcc1dc6338ab6539fce1154a02ba97c60d646` |
| `libpty.so` | dibangun dari `native/pty.c`, NDK r27c clang 18.0.3, `--target=aarch64-linux-android26 -shared -fPIC -O2 -s -Wl,-z,max-page-size=16384` | 9976 | `048a26d914e83035ac4d53521f835ce9f00cb019e12ba9a720cbde07936feb0b` |

`loader32` dari paket proot **tidak** disertakan (target arm64 saja).

## Patch ELF (string table, pengganti lebih pendek + padding NUL)

| File | Sebelum | Sesudah |
|---|---|---|
| `libproot.so` DT_NEEDED | `libtalloc.so.2`, `libandroid-shmem.so`, `libc.so` | `libtalloc.so`, `libandroid-shmem.so`, `libc.so` |
| `libtalloc.so` SONAME | `libtalloc.so.2` | `libtalloc.so` |
| `libproot.so`, `libtalloc.so`, `libandroid-shmem.so` RUNPATH | `/data/data/com.termux/files/usr/lib` | `$ORIGIN` |

Alasan: jniLibs Android hanya menerima nama `lib*.so`; SONAME disamakan
dengan DT_NEEDED baru; path Termux tidak ada di dalam app, dependensi ada
di direktori yang sama (`nativeLibraryDir`). Setiap string yang di-patch
terverifikasi muncul tepat 1 kali; hasil diverifikasi dengan `readelf -d`.
`libproot-loader.so` tidak di-patch (statis, tanpa DT_NEEDED).

Catatan runtime untuk engine:

- Jalankan `libproot.so` sebagai executable dari `nativeLibraryDir`
  (interpreter `/system/bin/linker64`); set env `PROOT_LOADER` ke path
  `libproot-loader.so`. Sebagai jaring pengaman selain RUNPATH `$ORIGIN`,
  set juga `LD_LIBRARY_PATH=<nativeLibraryDir>` saat spawn.
- Semua ELF aarch64, LOAD segment 16K-aligned (0x4000). Binary Termux
  dibangun NDK r30 dengan target API 24 (`.note.android.ident`), jadi
  aman untuk minSdk 26 / targetSdk 28.
- Lisensi: `app/src/main/assets/licenses/` (proot GPL-2.0, talloc
  LGPL-3.0-or-later, libandroid-shmem BSD-3-Clause).
