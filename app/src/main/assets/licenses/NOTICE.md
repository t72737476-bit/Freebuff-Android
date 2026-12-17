# Lisensi pihak ketiga

Aplikasi ini menyertakan binary native pihak ketiga berikut di
`jniLibs/arm64-v8a/`, diambil dari paket resmi Termux (aarch64) di
<https://packages.termux.dev/apt/termux-main/> dengan modifikasi terbatas
pada string ELF (nama dependensi `libtalloc.so.2` → `libtalloc.so` dan
RUNPATH → `$ORIGIN`; lihat `tools/native-manifest.md` di repo sumber).

## proot — `libproot.so`, `libproot-loader.so`

- Versi paket: proot 5.1.107.105 (fork Termux dari PRoot)
- Lisensi: **GPL-2.0** — teks lengkap di `GPL-2.0.txt`
- Sumber: <https://github.com/termux/proot> (fork Termux),
  upstream <https://github.com/proot-me/proot>;
  resep paket: <https://github.com/termux/termux-packages/tree/master/packages/proot>
- **Tawaran source (GPL-2.0 §3):** kode sumber lengkap yang bersesuaian
  dengan binary yang disertakan tersedia di repositori di atas pada versi
  yang sama. Atas permintaan tertulis, pengembang aplikasi ini juga akan
  menyediakan salinan kode sumber yang bersesuaian (termasuk skrip
  reproduksi `tools/fetch-proot.sh`) selama tiga tahun sejak distribusi.

## talloc — `libtalloc.so`

- Versi paket: libtalloc 2.5.0
- Lisensi: **LGPL-3.0-or-later** — teks lengkap di `LGPL-3.0.txt`
- Sumber: <https://talloc.samba.org/> /
  <https://gitlab.com/samba-team/samba> (subdirektori `lib/talloc`);
  resep paket: <https://github.com/termux/termux-packages/tree/master/packages/libtalloc>

## libandroid-shmem — `libandroid-shmem.so`

- Versi paket: libandroid-shmem 0.7
- Lisensi: **BSD-3-Clause** — teks lengkap beserta copyright di
  `BSD-3-Clause-libandroid-shmem.txt`
  (Copyright © 2013 Sergii Pylypenko, © 2017 Fredrik Fornwall)
- Sumber: <https://github.com/termux/libandroid-shmem>;
  resep paket: <https://github.com/termux/termux-packages/tree/master/packages/libandroid-shmem>

## libpty.so

Kode milik proyek ini (`native/pty.c` di repo sumber), dilisensikan sama
dengan aplikasi ini.
