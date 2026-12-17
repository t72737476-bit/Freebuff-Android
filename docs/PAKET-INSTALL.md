# Paket Install Pertama (Tier)

> Status: **belum terverifikasi di device.** Estimasi ukuran di bawah
> adalah perkiraan; ukur ukuran sebenarnya setelah install pertama di HP
> dan perbarui `PackageTier.estimatedSizeGb` + `assets/manifest.json`.

Rootfs, paket apt, Node, dan Freebuff **diunduh saat install pertama**,
tidak dibundle di APK. APK hanya membawa binary proot + libpty, kode
aplikasi, script setup, dan shim.

## Sumber rootfs

- `ubuntu-base-24.04.5-base-arm64.tar.gz` dari
  `https://cdimage.ubuntu.com/ubuntu-base/releases/24.04.5/release/`
  (perhatikan: `cdimage`, bukan `cdimages`).
- SHA-256 diverifikasi terhadap `SHA256SUMS` resmi dari folder yang
  sama, diambil saat install. Hash **tidak di-hardcode**; bila tidak
  cocok, tarball dihapus dan install dibatalkan.
- Extract anti path-traversal: entri `../`/absolut yang kabur keluar
  rootfs ditolak, canonical path setiap target diperiksa, symlink
  absolut guest ditulis ulang menjadi relatif setara di dalam rootfs,
  symlink yang kabur keluar ditolak.
- Resume sederhana: rootfs yang sudah terekstrak tidak diunduh/extract
  ulang; script setup idempotent.

## Node: NodeSource, bukan apt Ubuntu

Ubuntu 24.04 menyediakan Node 18 (EOL) lewat apt, terpecah menjadi
ratusan paket `node-*`. Karena itu Node dipasang dari **NodeSource**
(`setup_22.x`), satu paket `nodejs` yang sudah termasuk npm, lalu
`npm install -g freebuff`. Lihat `assets/scripts/install-freebuff.sh`.

## Tier

Semua tier memakai `--no-install-recommends`, `DEBIAN_FRONTEND=noninteractive`,
apt sources noble (arm64: `ports.ubuntu.com/ubuntu-ports`), DNS
8.8.8.8/1.1.1.1, `APT::Sandbox::User "root"` (perlu di proot), dan
path-exclude man/doc dpkg untuk hemat storage. Di akhir: `apt-get clean`,
hapus lists dan cache npm.

### Lite — estimasi ±0,9 GB

`ca-certificates curl wget git xz-utils tar gzip unzip python3
build-essential` + NodeSource Node 22 + Freebuff.

### Recommended — estimasi ±1,3 GB

Lite + `ripgrep fd-find jq tree zip p7zip-full sqlite3 python3-pip
python3-venv gh tmux openssh-client rsync cmake pkg-config`.

Catatan: binary `fd-find` di Ubuntu bernama `fdfind`, bukan `fd`.

### Max — estimasi ±1,9 GB (target total < 2 GB)

Recommended + `openjdk-17-jdk-headless clang ffmpeg imagemagick php-cli
postgresql-client mysql-client redis-tools pandoc`.

Estimasi Max paling berisiko meleset (JDK + clang + ffmpeg besar);
bila hasil ukur di device melewati 2 GB, pertimbangkan membuang
`imagemagick`/`pandoc` atau memisahkan sebagian sebagai unduhan opsional.

## Script

| File | Isi |
|---|---|
| `assets/scripts/bootstrap.sh` | Orkestrasi: setup tier → install Freebuff → bersih-bersih |
| `assets/scripts/setup-lite.sh` | apt tier Lite |
| `assets/scripts/setup-recommended.sh` | apt tier Recommended |
| `assets/scripts/setup-max.sh` | apt tier Max |
| `assets/scripts/install-freebuff.sh` | NodeSource Node 22 + `npm install -g freebuff` |
| `assets/scripts/xdg-open` | Shim: tulis URL login ke `/shared/login-url.txt` |
| `assets/manifest.json` | URL rootfs, tier, catatan NodeSource |

Installer menyalin script ke `/root/.freebuff-setup/` dan shim ke
`/usr/local/bin/xdg-open` di rootfs, lalu menjalankan
`bootstrap.sh <tier>` lewat proot sambil mengalirkan output ke UI.

## Yang perlu diverifikasi di device

- Ukuran terpasang sebenarnya per tier (terutama Max < 2 GB).
- `gh` tersedia di repo noble universe untuk arm64; bila tidak, tier
  Recommended/Max gagal di apt dan paket itu perlu sumber lain/dibuang.
- Script NodeSource berjalan mulus di proot (ia memasang repo + keyring
  sendiri dan butuh `curl` + `gnupg`, yang ditarik sebagai dependensi).
- apt/dpkg di proot dengan fake root (`-0`) dan `--link2symlink`,
  termasuk maintainer script paket besar (JDK, ffmpeg).
- Waktu install per tier di jaringan HP.
