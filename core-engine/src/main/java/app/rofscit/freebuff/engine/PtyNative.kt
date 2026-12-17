package app.rofscit.freebuff.engine

/**
 * Jembatan JNI ke libpty.so (PTY asli; Freebuff interaktif-only dan
 * membutuhkan terminal sungguhan).
 *
 * Kontrak native (diimplementasikan pekerja native):
 * - [create] membuka PTY, fork+exec [cmd] dengan [env] dan [cwd],
 *   mengembalikan fd master PTY (atau -1 bila gagal) dan menulis pid
 *   child ke outPid[0].
 * - [read] blocking; mengembalikan jumlah byte, 0/-1 saat EOF/error.
 * - [write] mengembalikan jumlah byte tertulis.
 * - [kill] mengirim sinyal POSIX ke pid.
 * - [waitPid] menunggu child selesai, mengembalikan exit code.
 */
object PtyNative {

    init {
        System.loadLibrary("pty")
    }

    external fun create(
        cmd: Array<String>,
        env: Array<String>,
        cwd: String,
        rows: Int,
        cols: Int,
        outPid: IntArray,
    ): Int

    external fun write(fd: Int, data: ByteArray): Int

    external fun read(fd: Int, buffer: ByteArray): Int

    external fun resize(fd: Int, rows: Int, cols: Int)

    external fun kill(pid: Int, signal: Int): Int

    external fun close(fd: Int)

    external fun waitPid(pid: Int): Int
}
