package dev.infinityf4p.tiebapure.core.media

import android.content.Context
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

private val imageClient by lazy { OkHttpClient() }

class OriginalImageLoader internal constructor(
    private val cacheDirectory: File,
    client: OkHttpClient,
) {
    private class PendingImage {
        val mutex = Mutex()
        var users = 0
    }

    private val pending = mutableMapOf<String, PendingImage>()
    private val downloader = SecureMediaDownloader(
        directory = cacheDirectory,
        suppliedClient = client,
        maximumBytes = MAXIMUM_IMAGE_BYTES,
        kind = RemoteMediaKind.Image,
    )

    suspend fun load(
        url: String,
        onProgress: (Float) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        OfflineMediaPolicy.resolve(url)?.let { local ->
            require(OfflineMediaPolicy.isSupported(local, OfflineMediaKind.Image)) { "Unsupported local image" }
            onProgress(1f)
            return@withContext local
        }
        require(MediaUrlPolicy.isAllowed(url)) { "Unsupported media URL" }
        // A thumbnail, the viewer and an offline save can request the same
        // source together. Recheck the cache after the current owner finishes.
        // Cancellation releases this caller only. A waiter can take over.
        val key = url.sha256()
        val request = synchronized(pending) {
            pending.getOrPut(key, ::PendingImage).also { it.users++ }
        }
        try {
            request.mutex.withLock { loadRemote(url, File(cacheDirectory, key), onProgress) }
        } finally {
            synchronized(pending) {
                if (--request.users == 0) pending.remove(key)
            }
        }
    }

    private suspend fun loadRemote(url: String, destination: File, onProgress: (Float) -> Unit): File {
        if (destination.isFile &&
            destination.length() in 1..MAXIMUM_IMAGE_BYTES &&
            MediaFileSignatures.isSupportedImage(destination)
        ) {
            destination.setLastModified(System.currentTimeMillis())
            onProgress(1f)
            return destination
        }
        destination.delete()

        val downloaded = downloader.download(url, onProgress)
        val committed = downloaded.lease.use { it.moveTo(destination) }
        pruneMediaCache(cacheDirectory, MAXIMUM_IMAGE_CACHE_BYTES, committed)
        return committed
    }

    companion object {
        private const val MAXIMUM_IMAGE_BYTES = 96L * 1_024 * 1_024
        private const val MAXIMUM_IMAGE_CACHE_BYTES = 256L * 1_024 * 1_024

        @Volatile private var instance: OriginalImageLoader? = null

        fun shared(context: Context): OriginalImageLoader = instance ?: synchronized(this) {
            instance ?: OriginalImageLoader(File(context.applicationContext.cacheDir, "trusted-images"), imageClient)
                .also { instance = it }
        }
    }
}

/**
 * A validated private file for an explicit user-requested image save.
 * Copy it to MediaStore and always call [release] (or use [close]) afterwards.
 */
class DownloadedImageLease internal constructor(
    val file: File,
    val mimeType: String,
    val byteCount: Long,
    private val lease: TemporaryMediaFileLease,
) : AutoCloseable {
    val fileExtension: String get() = MediaFileSignatures.imageExtension(mimeType)

    fun release() = lease.release()

    override fun close() = release()
}

/** Fetches an image without exposing redirects or untrusted response bytes to DownloadManager. */
class SecureImageDownloadClient internal constructor(
    context: Context,
    client: OkHttpClient,
) {
    constructor(context: Context) : this(context, imageClient)

    private val directory = File(context.cacheDir, "image-exports")
    private val downloader = SecureMediaDownloader(
        directory = directory,
        suppliedClient = client,
        maximumBytes = MAXIMUM_IMAGE_BYTES,
        kind = RemoteMediaKind.Image,
    )

    suspend fun download(
        url: String,
        onProgress: (Float) -> Unit = {},
    ): DownloadedImageLease {
        if (OfflineMediaPolicy.isFileUrl(url)) {
            val temporary = downloader.createTemporaryFile()
            val lease = TemporaryMediaFileLease(temporary)
            try {
                val exported = withContext(Dispatchers.IO) {
                    val local = requireNotNull(OfflineMediaPolicy.resolve(url)) { "Unsupported local image" }
                    require(local.length() in 1..MAXIMUM_IMAGE_BYTES) { "Invalid local image size" }
                    val bytes = local.inputStream().use { input ->
                        temporary.outputStream().use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var copied = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                copied += count
                                require(copied <= MAXIMUM_IMAGE_BYTES) { "Local image too large" }
                                output.write(buffer, 0, count)
                            }
                            copied
                        }
                    }
                    val mime = requireNotNull(MediaFileSignatures.imageMimeType(temporary)) { "Unsupported local image" }
                    DownloadedImageLease(temporary, mime, bytes, lease)
                }
                onProgress(1f)
                return exported
            } catch (error: Throwable) {
                lease.release()
                throw error
            }
        }
        val downloaded = downloader.download(url, onProgress)
        return DownloadedImageLease(
            file = downloaded.lease.file,
            mimeType = downloaded.mimeType,
            byteCount = downloaded.byteCount,
            lease = downloaded.lease,
        )
    }

    private companion object {
        const val MAXIMUM_IMAGE_BYTES = 96L * 1_024 * 1_024
    }
}

internal fun pruneMediaCache(directory: File, maximumBytes: Long, preserving: File) {
    val cached = directory.listFiles().orEmpty().filter { !it.name.startsWith("TiebaPure-") && it.isFile }
    var totalBytes = cached.sumOf(File::length)
    if (totalBytes <= maximumBytes) return
    for (candidate in cached.sortedBy(File::lastModified)) {
        if (candidate == preserving) continue
        val size = candidate.length()
        if (candidate.delete()) totalBytes -= size
        if (totalBytes <= maximumBytes) return
    }
}

private fun String.sha256(): String = MessageDigest.getInstance("SHA-256")
    .digest(toByteArray())
    .joinToString("") { byte -> "%02x".format(byte) }
