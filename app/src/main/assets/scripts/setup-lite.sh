#!/bin/bash
# Paket tier Lite. Node TIDAK dari apt Ubuntu (Node 18 EOL, terpecah
# ratusan paket); Node dipasang dari NodeSource di install-freebuff.sh.
set -euo pipefail

export DEBIAN_FRONTEND=noninteractive
export TZ=Etc/UTC
export LANG=C.UTF-8

apt-get update
apt-get install -y --no-install-recommends \
  ca-certificates \
  curl \
  wget \
  git \
  xz-utils \
  tar \
  gzip \
  unzip \
  python3 \
  build-essential

apt-get clean
rm -rf /var/lib/apt/lists/*
