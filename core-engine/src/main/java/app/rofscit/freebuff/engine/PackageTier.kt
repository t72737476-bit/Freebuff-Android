package app.rofscit.freebuff.engine

/**
 * Tier paket install pertama.
 *
 * [aptPackages] TIDAK memuat nodejs/npm Ubuntu (Node 18 EOL dan terpecah
 * ratusan paket); Node dipasang dari NodeSource (satu paket `nodejs` yang
 * sudah termasuk npm) lewat scripts/install-freebuff.sh.
 *
 * [estimatedSizeGb] adalah ESTIMASI total terpasang di storage (rootfs +
 * paket apt + Node + Freebuff, setelah apt clean). Belum terverifikasi di
 * device; lihat docs/PAKET-INSTALL.md.
 */
private val LITE_PACKAGES = listOf(
    "ca-certificates", "curl", "wget", "git", "xz-utils", "tar",
    "gzip", "unzip", "python3", "build-essential",
)

private val RECOMMENDED_PACKAGES = LITE_PACKAGES + listOf(
    "ripgrep", "fd-find", "jq", "tree", "zip", "p7zip-full",
    "sqlite3", "python3-pip", "python3-venv", "gh", "tmux",
    "openssh-client", "rsync", "cmake", "pkg-config",
)

enum class PackageTier(
    val label: String,
    val estimatedSizeGb: Double,
    val description: String,
    val aptPackages: List<String>,
    val extraSetup: List<String>,
) {
    LITE(
        label = "Lite",
        estimatedSizeGb = 0.9,
        description = "Dasar untuk menjalankan Freebuff: git, Python, " +
            "compiler dasar, dan alat unduh/arsip.",
        aptPackages = LITE_PACKAGES,
        extraSetup = listOf(
            "Node.js 22 dari NodeSource (termasuk npm)",
            "Freebuff CLI via npm install -g freebuff",
        ),
    ),
    RECOMMENDED(
        label = "Recommended",
        estimatedSizeGb = 1.3,
        description = "Lite ditambah alat yang membantu AI bekerja: " +
            "ripgrep, fd, jq, gh, tmux, sqlite3, cmake, dan lainnya.",
        aptPackages = LITE_PACKAGES + listOf(
            "ripgrep", "fd-find", "jq", "tree", "zip", "p7zip-full",
            "sqlite3", "python3-pip", "python3-venv", "gh", "tmux",
            "openssh-client", "rsync", "cmake", "pkg-config",
        ),
        extraSetup = listOf(
            "Node.js 22 dari NodeSource (termasuk npm)",
            "Freebuff CLI via npm install -g freebuff",
        ),
    ),
    MAX(
        label = "Max",
        estimatedSizeGb = 1.9,
        description = "Recommended ditambah JDK 17, clang, ffmpeg, " +
            "ImageMagick, PHP, klien database, dan pandoc. " +
            "Target total di bawah 2 GB (estimasi, belum terverifikasi).",
        aptPackages = RECOMMENDED_PACKAGES + listOf(
            "openjdk-17-jdk-headless", "clang", "ffmpeg", "imagemagick",
            "php-cli", "postgresql-client", "mysql-client", "redis-tools",
            "pandoc",
        ),
        extraSetup = listOf(
            "Node.js 22 dari NodeSource (termasuk npm)",
            "Freebuff CLI via npm install -g freebuff",
        ),
    );

    companion object {
        /** Nama script setup di assets untuk tier ini. */
        fun setupScriptName(tier: PackageTier): String = when (tier) {
            LITE -> "setup-lite.sh"
            RECOMMENDED -> "setup-recommended.sh"
            MAX -> "setup-max.sh"
        }
    }
}

/** Progress install pertama yang dilaporkan ke UI. */
data class InstallProgress(
    /** Nama tahap, mis. "Mengunduh Ubuntu", "Memasang paket". */
    val stage: String,
    /** Fraksi 0f..1f bila diketahui, null bila tidak tentu. */
    val fraction: Float?,
    /** Satu baris log terbaru (output script/apt), bila ada. */
    val logLine: String?,
)
