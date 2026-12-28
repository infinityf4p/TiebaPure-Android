package dev.infinityf4p.tiebapure.core.media

import androidx.core.net.toUri
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class OfflineMediaKind { Image, Video, Voice }

/** Allows local playback only from private roots registered by the application. */
object OfflineMediaPolicy {
    private const val MAXIMUM_LOCAL_MEDIA_BYTES = 512L * 1_024 * 1_024
    private data class Root(val registeredPrefix: String, val canonicalPrefix: String)
    private val roots = CopyOnWriteArraySet<Root>()

    fun registerRoot(root: File) {
        val canonical = root.canonicalFile
        check(canonical.isDirectory || canonical.mkdirs()) { "Unable to prepare offline media directory" }
        // Older Android releases can expose /data/user/0 through a link to /data/data.
        // Only routing accepts the alias. File access always checks the resolved path.
        roots += Root(root.absolutePath + File.separator, canonical.path + File.separator)
    }

    /** A cheap routing hint only. A file must still pass resolve and per-kind validation. */
    internal fun isFileUrl(rawUrl: String?): Boolean = rawUrl?.startsWith("file:/") == true

    // Compose can select a local candidate without blocking on disk. File consumers
    // still resolve symlinks and check the actual size and type before any use.
    internal fun isCandidate(rawUrl: String): Boolean {
        val path = localPath(rawUrl) ?: return false
        return roots.any { path.startsWith(it.registeredPrefix) || path.startsWith(it.canonicalPrefix) } &&
            path.split('/').none { it == ".." || it == "." }
    }

    private fun localPath(rawUrl: String?): String? {
        if (!isFileUrl(rawUrl)) return null
        val uri = runCatching { rawUrl?.toUri() }.getOrNull() ?: return null
        if (!uri.authority.isNullOrEmpty() || uri.query != null || uri.fragment != null) return null
        return uri.path?.takeIf { it.startsWith('/') }
    }

    private fun isInRoot(path: String): Boolean = roots.any { path.startsWith(it.canonicalPrefix) }

    internal suspend fun playbackFile(rawUrl: String, kind: OfflineMediaKind): File? {
        if (!isFileUrl(rawUrl)) return null
        return withContext(Dispatchers.IO) { resolve(rawUrl)?.takeIf { isSupported(it, kind) } }
    }

    fun resolve(rawUrl: String?): File? {
        val path = localPath(rawUrl) ?: return null
        val file = runCatching { File(path).canonicalFile }.getOrNull() ?: return null
        return file.takeIf { isInRoot(it.path) && it.isFile && it.length() in 1..MAXIMUM_LOCAL_MEDIA_BYTES }
    }

    fun isSupported(file: File, kind: OfflineMediaKind): Boolean {
        if (!file.isFile) return false
        return when (kind) {
            OfflineMediaKind.Image -> file.length() in 1..MAXIMUM_IMAGE_BYTES &&
                MediaFileSignatures.isSupportedImage(file)
            OfflineMediaKind.Video -> file.length() in 1..MAXIMUM_VIDEO_BYTES &&
                MediaFileSignatures.matches(file, "video/mp4", RemoteMediaKind.Video)
            OfflineMediaKind.Voice -> file.length() in 1..MAXIMUM_VOICE_BYTES
        }
    }

    private const val MAXIMUM_IMAGE_BYTES = 96L * 1_024 * 1_024
    private const val MAXIMUM_VIDEO_BYTES = 200L * 1_024 * 1_024
    private const val MAXIMUM_VOICE_BYTES = 8L * 1_024 * 1_024
}
