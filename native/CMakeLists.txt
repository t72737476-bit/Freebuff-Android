# libpty — JNI PTY bridge (see pty.c).
#
# The shipped app/src/main/jniLibs/arm64-v8a/libpty.so is a prebuilt binary
# (same pattern as libproot.so) so CI does not need the NDK. This file is
# kept for documentation / rebuilding:
#
#   cmake -S native -B /tmp/pty-build \
#     -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake \
#     -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 \
#     -DCMAKE_BUILD_TYPE=Release
#   cmake --build /tmp/pty-build
#   cp /tmp/pty-build/libpty.so app/src/main/jniLibs/arm64-v8a/
#
# Equivalent one-liner actually used for the shipped binary (NDK r27c):
#   $NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/clang \
#     --target=aarch64-linux-android26 -shared -fPIC -O2 -s \
#     -Wall -Wextra -Wl,-z,max-page-size=16384 -o libpty.so native/pty.c

cmake_minimum_required(VERSION 3.22)
project(pty C)

add_library(pty SHARED pty.c)
target_compile_options(pty PRIVATE -O2 -Wall -Wextra)
# No extra link libraries: posix_openpt/grantpt/unlockpt/ptsname_r,
# TIOCSCTTY/TIOCSWINSZ and waitpid are all in bionic libc.
