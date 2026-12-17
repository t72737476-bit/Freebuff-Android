package app.rofscit.freebuff.engine

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * Membangun command line proot untuk menjalankan perintah di rootfs Ubuntu.
 *
 * Binary native dibundle sebagai jniLibs: libproot.so, libproot-loader.so,
 * libtalloc.so, libandroid-shmem.so. PROOT_LOADER menunjuk loader, dan
 * LD_LIBRARY_PATH menunjuk nativeLibraryDir agar libtalloc/libandroid-shmem
 * ketemu.
 */
class ProotRuntime(context: Context, private val paths: EnginePaths) {

    private val nativeLibraryDir: String =
        context.applicationContext.applicationInfo.nativeLibraryDir

    /**
     * Command lengkap untuk [ProcessBuilder] atau PtyNative.create.
     * [guestArgs] adalah argv di dalam guest, mis. listOf("freebuff").
     * [guestCwd] path guest, mis. "/sdcard/Project" atau "/root".
     */
    fun command(guestArgs: List<String>, guestCwd: String): List<String> {
        @Suppress("DEPRECATION")
        val externalStorage =
            Environment.getExternalStorageDirectory()?.path ?: "/sdcard"
        val cmd = mutableListOf(
            File(nativeLibraryDir, "libproot.so").path,
            "--link2symlink",
            "-0", // fake root (uid/gid 0 di guest)
            "-r", paths.rootfsDir.path,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "$externalStorage:/sdcard",
            "-b", "${paths.sharedDir.path}:/shared",
            "-w", guestCwd,
            "/usr/bin/env", "-i",
            "HOME=/root",
            "USER=root",
            "LOGNAME=root",
            "SHELL=/bin/bash",
            "TERM=xterm-256color",
            "COLORTERM=truecolor",
            "LANG=C.UTF-8",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "TMPDIR=/tmp",
            // Shim ini menulis URL login ke /shared/login-url.txt alih-alih
            // membuka browser (tidak ada browser di dalam rootfs).
            "BROWSER=/usr/local/bin/xdg-open",
        )
        cmd.addAll(guestArgs)
        return cmd
    }

    /** Environment host untuk proses proot itu sendiri. */
    fun env(): Array<String> = arrayOf(
        "PROOT_LOADER=${File(nativeLibraryDir, "libproot-loader.so").path}",
        "PROOT_TMP_DIR=${paths.tmpDir.path}",
        "LD_LIBRARY_PATH=$nativeLibraryDir",
        "TMPDIR=${paths.tmpDir.path}",
        "HOME=${paths.homeDir.path}",
        "TERM=xterm-256color",
        "LANG=C.UTF-8",
        "PATH=/usr/bin:/bin",
    )
}
