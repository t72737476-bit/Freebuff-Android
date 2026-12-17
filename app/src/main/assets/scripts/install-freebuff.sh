#!/bin/bash
# Install Node.js 22 dari NodeSource + Freebuff CLI via npm.
#
# JANGAN pakai apt nodejs/npm Ubuntu 24.04: itu Node 18 (EOL) dan
# terpecah menjadi ratusan paket. Paket NodeSource `nodejs` tunggal
# sudah termasuk npm.
set -euo pipefail

export DEBIAN_FRONTEND=noninteractive
export TZ=Etc/UTC
export LANG=C.UTF-8

# Pasang NodeSource hanya bila Node belum ada / terlalu lama (< 20).
NEED_NODE=1
if command -v node >/dev/null 2>&1; then
  NODE_MAJOR="$(node -v 2>/dev/null | sed -E 's/^v([0-9]+).*/\1/' || echo 0)"
  if [ "${NODE_MAJOR:-0}" -ge 20 ] 2>/dev/null; then
    NEED_NODE=0
  fi
fi

if [ "$NEED_NODE" -eq 1 ]; then
  echo "Menyiapkan repo NodeSource (Node 22)..."
  curl -fsSL https://deb.nodesource.com/setup_22.x | bash -
  apt-get install -y --no-install-recommends nodejs
fi

echo "Node: $(node -v), npm: $(npm -v)"

echo "Menginstall Freebuff CLI..."
npm install -g freebuff

# Verifikasi binary ada (jangan jalankan freebuff interaktif di sini).
if ! command -v freebuff >/dev/null 2>&1; then
  echo "freebuff tidak ditemukan di PATH setelah npm install" >&2
  exit 1
fi
echo "Freebuff terpasang: $(command -v freebuff)"

npm cache clean --force || true
apt-get clean || true
rm -rf /var/lib/apt/lists/* /root/.npm/_cacache
