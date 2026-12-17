#!/bin/bash
# Bootstrap install pertama di dalam proot Ubuntu 24.04.
# Pemakaian: bootstrap.sh <lite|recommended|max>
# Idempotent sebisa mungkin: aman dijalankan ulang untuk resume.
set -euo pipefail

TIER="${1:-lite}"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

export DEBIAN_FRONTEND=noninteractive
export TZ=Etc/UTC
export LANG=C.UTF-8

case "$TIER" in
  lite|recommended|max) ;;
  *)
    echo "Tier tidak dikenal: $TIER (pilih lite|recommended|max)" >&2
    exit 1
    ;;
esac

echo "== Setup paket tier: $TIER =="
bash "$SCRIPT_DIR/setup-$TIER.sh"

echo "== Install Node.js (NodeSource) + Freebuff =="
bash "$SCRIPT_DIR/install-freebuff.sh"

echo "== Bersih-bersih cache apt/npm =="
apt-get clean || true
rm -rf /var/lib/apt/lists/* /var/cache/apt/archives/*.deb
rm -rf /root/.npm/_cacache /tmp/* 2>/dev/null || true

echo "== Bootstrap selesai =="
