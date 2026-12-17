/*
 * libpty — JNI PTY bridge for Freebuff-Android (app.rofscit.freebuff).
 *
 * Kotlin side (created separately):
 *   package app.rofscit.freebuff.engine
 *   object PtyNative {
 *       external fun create(cmd: Array<String>, env: Array<String>, cwd: String?,
 *                           rows: Int, cols: Int, outPid: IntArray): Int
 *       external fun write(fd: Int, data: ByteArray): Int
 *       external fun read(fd: Int, buffer: ByteArray): Int
 *       external fun resize(fd: Int, rows: Int, cols: Int)
 *       external fun kill(pid: Int, signal: Int): Int
 *       external fun close(fd: Int)
 *       external fun waitPid(pid: Int): Int
 *   }
 *
 * PTY allocation is done manually (posix_openpt/grantpt/unlockpt/ptsname_r
 * + setsid + TIOCSCTTY) instead of openpty/forkpty: bionic has no -lutil,
 * and the manual path behaves identically on every API level we target
 * (minSdk 26). All of posix_openpt/grantpt/unlockpt/ptsname_r are in
 * bionic libc since API 21 or earlier.
 */

#define _GNU_SOURCE
#include <jni.h>

#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/resource.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

/* ------------------------------------------------------------------ */
/* helpers                                                             */
/* ------------------------------------------------------------------ */

/* Convert a Java String[] to a NULL-terminated char** (strdup'ed).
 * Returns NULL on failure (including empty array when require_nonempty). */
static char **jstring_array_to_c(JNIEnv *env, jobjectArray array, int require_nonempty) {
    if (array == NULL) {
        if (require_nonempty) return NULL;
        char **empty = calloc(1, sizeof(char *));
        return empty;
    }
    jsize n = (*env)->GetArrayLength(env, array);
    if (require_nonempty && n == 0) return NULL;
    char **out = calloc((size_t)n + 1, sizeof(char *));
    if (!out) return NULL;
    for (jsize i = 0; i < n; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, array, i);
        if (!s) { /* null element: treat as empty string */
            out[i] = strdup("");
        } else {
            const char *utf = (*env)->GetStringUTFChars(env, s, NULL);
            out[i] = utf ? strdup(utf) : NULL;
            if (utf) (*env)->ReleaseStringUTFChars(env, s, utf);
            (*env)->DeleteLocalRef(env, s);
        }
        if (!out[i]) {
            for (jsize j = 0; j < i; j++) free(out[j]);
            free(out);
            return NULL;
        }
    }
    out[n] = NULL;
    return out;
}

static void free_c_array(char **array) {
    if (!array) return;
    for (size_t i = 0; array[i]; i++) free(array[i]);
    free(array);
}

/* execve with PATH lookup taken from envp (execvp would search using the
 * parent's environ PATH, not the child's). Never returns on success. */
static void exec_with_env(char **argv, char **envp) {
    if (strchr(argv[0], '/') != NULL) {
        execve(argv[0], argv, envp);
        return;
    }
    const char *path = NULL;
    for (size_t i = 0; envp && envp[i]; i++) {
        if (strncmp(envp[i], "PATH=", 5) == 0) { path = envp[i] + 5; break; }
    }
    if (!path || !*path) path = "/system/bin:/system/xbin:/bin:/usr/bin";

    char *path_copy = strdup(path);
    if (!path_copy) return;
    int saved_errno = ENOENT;
    for (char *dir = strtok(path_copy, ":"); dir; dir = strtok(NULL, ":")) {
        char candidate[PATH_MAX];
        int len = snprintf(candidate, sizeof(candidate), "%s/%s",
                           *dir ? dir : ".", argv[0]);
        if (len < 0 || (size_t)len >= sizeof(candidate)) continue;
        execve(candidate, argv, envp);
        if (errno != ENOENT && errno != ENOTDIR) saved_errno = errno;
    }
    free(path_copy);
    errno = saved_errno;
}

/* ------------------------------------------------------------------ */
/* create                                                              */
/* ------------------------------------------------------------------ */

JNIEXPORT jint JNICALL
Java_app_rofscit_freebuff_engine_PtyNative_create(
        JNIEnv *env, jobject thiz, jobjectArray cmd, jobjectArray env_array,
        jstring cwd, jint rows, jint cols, jintArray out_pid) {
    (void)thiz;

    char **argv = jstring_array_to_c(env, cmd, 1);
    if (!argv) return -1;
    char **envp = jstring_array_to_c(env, env_array, 0);
    if (!envp) { free_c_array(argv); return -1; }

    char *cwd_c = NULL;
    if (cwd != NULL) {
        const char *utf = (*env)->GetStringUTFChars(env, cwd, NULL);
        if (utf) {
            cwd_c = strdup(utf);
            (*env)->ReleaseStringUTFChars(env, cwd, utf);
        }
    }

    int master = posix_openpt(O_RDWR | O_NOCTTY);
    if (master < 0) goto fail;
    if (grantpt(master) != 0 || unlockpt(master) != 0) goto fail_master;

    char slave_name[128];
    if (ptsname_r(master, slave_name, sizeof(slave_name)) != 0) goto fail_master;

    /* Window size must be set before the child starts so the first
     * TIOCGWINSZ / SIGWINCH the program sees is already correct. */
    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short)(rows > 0 ? rows : 24);
    ws.ws_col = (unsigned short)(cols > 0 ? cols : 80);
    ioctl(master, TIOCSWINSZ, &ws);

    int slave = open(slave_name, O_RDWR | O_NOCTTY);
    if (slave < 0) goto fail_master;

    pid_t pid = fork();
    if (pid < 0) {
        close(slave);
        goto fail_master;
    }

    if (pid == 0) {
        /* ---- child ---- */
        setsid();
        ioctl(slave, TIOCSCTTY, 0);

        /* Reset signal dispositions and mask inherited from the JVM. */
        struct sigaction sa;
        memset(&sa, 0, sizeof(sa));
        sa.sa_handler = SIG_DFL;
        sigemptyset(&sa.sa_mask);
        for (int sig = 1; sig < NSIG; sig++) {
            if (sig == SIGKILL || sig == SIGSTOP) continue;
            sigaction(sig, &sa, NULL);
        }
        sigset_t empty_mask;
        sigemptyset(&empty_mask);
        sigprocmask(SIG_SETMASK, &empty_mask, NULL);

        dup2(slave, STDIN_FILENO);
        dup2(slave, STDOUT_FILENO);
        dup2(slave, STDERR_FILENO);

        /* Close every other fd (master, slave, JVM/app fds). close() is
         * async-signal-safe; a bounded loop avoids malloc/opendir in the
         * forked child of a multithreaded process. */
        struct rlimit rl;
        long max_fd = 4096;
        if (getrlimit(RLIMIT_NOFILE, &rl) == 0 && rl.rlim_cur != RLIM_INFINITY)
            max_fd = (long)rl.rlim_cur;
        if (max_fd > 65536) max_fd = 65536;
        for (long fd = 3; fd < max_fd; fd++) close((int)fd);

        if (cwd_c && *cwd_c) {
            if (chdir(cwd_c) != 0) _exit(126);
        }
        exec_with_env(argv, envp);
        _exit(127); /* exec failed */
    }

    /* ---- parent ---- */
    close(slave);
    fcntl(master, F_SETFD, FD_CLOEXEC);

    if (out_pid != NULL && (*env)->GetArrayLength(env, out_pid) >= 1) {
        jint pid_j = (jint)pid;
        (*env)->SetIntArrayRegion(env, out_pid, 0, 1, &pid_j);
    }

    free_c_array(argv);
    free_c_array(envp);
    free(cwd_c);
    return master;

fail_master:
    close(master);
fail:
    free_c_array(argv);
    free_c_array(envp);
    free(cwd_c);
    return -1;
}

/* ------------------------------------------------------------------ */
/* I/O                                                                 */
/* ------------------------------------------------------------------ */

JNIEXPORT jint JNICALL
Java_app_rofscit_freebuff_engine_PtyNative_write(
        JNIEnv *env, jobject thiz, jint fd, jbyteArray data) {
    (void)thiz;
    if (fd < 0 || data == NULL) return -1;
    jsize len = (*env)->GetArrayLength(env, data);
    if (len == 0) return 0;
    jbyte *buf = (*env)->GetByteArrayElements(env, data, NULL);
    if (!buf) return -1;

    jsize written = 0;
    while (written < len) {
        ssize_t n = write(fd, buf + written, (size_t)(len - written));
        if (n < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (n == 0) break;
        written += (jsize)n;
    }
    (*env)->ReleaseByteArrayElements(env, data, buf, JNI_ABORT);
    return written > 0 ? written : -1;
}

JNIEXPORT jint JNICALL
Java_app_rofscit_freebuff_engine_PtyNative_read(
        JNIEnv *env, jobject thiz, jint fd, jbyteArray buffer) {
    (void)thiz;
    if (fd < 0 || buffer == NULL) return -1;
    jsize len = (*env)->GetArrayLength(env, buffer);
    if (len == 0) return -1;

    /* Read into a native buffer: holding a critical array section across a
     * blocking read would stall the GC. */
    char *buf = malloc((size_t)len);
    if (!buf) return -1;

    ssize_t n;
    do {
        n = read(fd, buf, (size_t)len);
    } while (n < 0 && errno == EINTR);

    if (n <= 0) { /* 0 = EOF (slave closed), <0 = error (incl. EIO) */
        free(buf);
        return -1;
    }
    (*env)->SetByteArrayRegion(env, buffer, 0, (jsize)n, (const jbyte *)buf);
    free(buf);
    return (jint)n;
}

JNIEXPORT void JNICALL
Java_app_rofscit_freebuff_engine_PtyNative_resize(
        JNIEnv *env, jobject thiz, jint fd, jint rows, jint cols) {
    (void)env;
    (void)thiz;
    if (fd < 0) return;
    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short)(rows > 0 ? rows : 24);
    ws.ws_col = (unsigned short)(cols > 0 ? cols : 80);
    ioctl(fd, TIOCSWINSZ, &ws); /* kernel sends SIGWINCH to fg process group */
}

JNIEXPORT jint JNICALL
Java_app_rofscit_freebuff_engine_PtyNative_kill(
        JNIEnv *env, jobject thiz, jint pid, jint signal) {
    (void)env;
    (void)thiz;
    if (pid <= 0) return -1;
    return kill((pid_t)pid, (int)signal) == 0 ? 0 : -1;
}

JNIEXPORT void JNICALL
Java_app_rofscit_freebuff_engine_PtyNative_close(
        JNIEnv *env, jobject thiz, jint fd) {
    (void)env;
    (void)thiz;
    if (fd >= 0) close(fd);
}

JNIEXPORT jint JNICALL
Java_app_rofscit_freebuff_engine_PtyNative_waitPid(
        JNIEnv *env, jobject thiz, jint pid) {
    (void)env;
    (void)thiz;
    if (pid <= 0) return -1;
    int status;
    pid_t r;
    do {
        r = waitpid((pid_t)pid, &status, 0);
    } while (r < 0 && errno == EINTR);
    if (r < 0) return -1;
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return -1;
}
