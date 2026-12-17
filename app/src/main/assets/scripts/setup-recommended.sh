#!/bin/bash
# Paket tier Recommended = Lite + alat bantu AI.
# Node TIDAK dari apt Ubuntu; lihat install-freebuff.sh (NodeSource).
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
  build-essential \
  ripgrep \
  fd-find \
  jq \
  tree \
  zip \
  p7zip-full \
  sqlite3 \
  python3-pip \
  python3-venv \
  gh \
  tmux \
  openssh-client \
  rsync \
  cmake \
  pkg-config

apt-get clean
rm -rf /var/lib/apt/lists/*
