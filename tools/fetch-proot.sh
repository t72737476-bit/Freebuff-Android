#!/usr/bin/env bash
# fetch-proot.sh — reproduksi persis binary native pihak ketiga di
# app/src/main/jniLibs/arm64-v8a/ dari paket resmi Termux (aarch64).
#
# Versi terpinn (lihat tools/native-manifest.md untuk hash):
#   proot            5.1.107.105
#   libtalloc        2.5.0
#   libandroid-shmem 0.7
#
# Patch yang diterapkan (string-table ELF, pengganti lebih pendek + NUL pad,
# diverifikasi tepat 1 kemunculan per string):
#   libproot.so         DT_NEEDED "libtalloc.so.2" -> "libtalloc.so"
#                       (jniLibs Android hanya menerima nama lib*.so)
#   libtalloc.so        SONAME    "libtalloc.so.2" -> "libtalloc.so"
#   ketiganya           RUNPATH "/data/data/com.termux/files/usr/lib" -> "$ORIGIN"
#                       (path Termux tidak ada di dalam app; dependensi ada
#                        di direktori yang sama, nativeLibraryDir)
# libproot-loader.so tidak di-patch (statis). loader32 tidak disertakan
# (target arm64 saja).
set -euo pipefail

BASE="https://packages.termux.dev/apt/termux-main"
PROOT_DEB="pool/main/p/proot/proot_5.1.107.105_aarch64.deb"
PROOT_SHA256="da329490a50b9708d3be17357013cb3cd1c20b84c1849b51d437cb19ea2b1439"
TALLOC_DEB="pool/main/libt/libtalloc/libtalloc_2.5.0_aarch64.deb"
TALLOC_SHA256="556591f43bb773ad8777e1a29522640866a55f95dab71914418b94a8c58ad5a7"
SHMEM_DEB="pool/main/liba/libandroid-shmem/libandroid-shmem_0.7_aarch64.deb"
SHMEM_SHA256="0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6"

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$REPO_ROOT/app/src/main/jniLibs/arm64-v8a"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$DEST"

fetch() { # $1 = path pool, $2 = sha256 terpinn
    local file="$WORK/$(basename "$1")"
    curl -fsSL -o "$file" "$BASE/$1"
    echo "$2  $file" | sha256sum -c - >&2
    local dir="$WORK/x-$(basename "$1" .deb)"
    mkdir -p "$dir"
    (cd "$dir" && ar x "$file" && tar -xf data.tar.xz)
    echo "$dir/data/data/com.termux/files/usr"
}

PROOT_USR="$(fetch "$PROOT_DEB" "$PROOT_SHA256")"
TALLOC_USR="$(fetch "$TALLOC_DEB" "$TALLOC_SHA256")"
SHMEM_USR="$(fetch "$SHMEM_DEB" "$SHMEM_SHA256")"

install -m 755 "$PROOT_USR/bin/proot"            "$DEST/libproot.so"
install -m 755 "$PROOT_USR/libexec/proot/loader" "$DEST/libproot-loader.so"
install -m 755 "$TALLOC_USR/lib/libtalloc.so.2.5.0" "$DEST/libtalloc.so"
install -m 755 "$SHMEM_USR/lib/libandroid-shmem.so" "$DEST/libandroid-shmem.so"

python3 - "$DEST" <<'PY'
import os, sys
dest = sys.argv[1]
def patch(path, old, new):
    b = open(path, 'rb').read()
    assert len(new) <= len(old), (old, new)
    n = b.count(old + b'\x00')
    assert n == 1, (path, old, n)
    b = b.replace(old + b'\x00', new + b'\x00' * (len(old) - len(new) + 1))
    open(path, 'wb').write(b)
    print('patched', os.path.basename(path), old, '->', new)

patch(f'{dest}/libproot.so',  b'libtalloc.so.2', b'libtalloc.so')   # DT_NEEDED
patch(f'{dest}/libtalloc.so', b'libtalloc.so.2', b'libtalloc.so')   # SONAME
for f in ('libproot.so', 'libtalloc.so', 'libandroid-shmem.so'):    # RUNPATH
    patch(f'{dest}/{f}', b'/data/data/com.termux/files/usr/lib', b'$ORIGIN')
PY

echo "--- hasil ---"
file "$DEST"/*.so
sha256sum "$DEST"/*.so
echo "Bandingkan dengan tools/native-manifest.md."
