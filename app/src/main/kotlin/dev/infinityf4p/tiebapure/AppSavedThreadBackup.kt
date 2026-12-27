package dev.infinityf4p.tiebapure

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.room.withTransaction
import dev.infinityf4p.tiebapure.core.data.SavedThreadMetadata
import dev.infinityf4p.tiebapure.core.data.TiebaPureDatabase
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

enum class SavedThreadImportMode { Merge, Replace }

data class SavedThreadBackupImportResult(
    val importedThreads: Int,
    val skippedThreads: Int,
)

internal class AppSavedThreadBackupService(
    context: Context,
    private val database: TiebaPureDatabase,
    private val mediaStore: AppSavedThreadMediaStore,
) {
    private val appContext = context.applicationContext

    private val dao = database.savedThreadDao()

    suspend fun export(uriValue: String): Int = withContext(Dispatchers.IO) {
        val rows = dao.metadata().take(MAXIMUM_THREADS)
        check(rows.isNotEmpty()) { "没有可导出的本地帖子。" }
        var bytes = rows.sumOf(SavedThreadMetadata::snapshotByteCount)
        check(bytes <= MAXIMUM_ARCHIVE_BYTES) { "备份内容超过 128 MB，请减少本地帖子后重试。" }

        // Preflight before opening the destination. Retain only the index;
        // each thread's blob and decoded content can be released immediately.
        val assets = mutableMapOf<Long, List<String>>()
        var entryCount = rows.size + 1
        val items = rows.map { row ->
            val entity = checkNotNull(dao.load(row.threadId))
            val snapshot = SavedThreadBlobCodec.decode(entity.snapshotBlob).validated()
            check(snapshot.thread.id == row.threadId && snapshot.savedAtMilliseconds == row.savedAtMilliseconds) {
                "本地保存索引与快照不一致。"
            }
            val directory = mediaStore.threadDirectory(row.threadId).canonicalFile
            assets[row.threadId] = snapshot.mediaAssets.map { asset ->
                currentCoroutineContext().ensureActive()
                val file = File(directory, asset.fileName).canonicalFile
                check(file.parentFile == directory && file.isFile && file.length() == asset.byteCount && sha256(file) == asset.sha256) {
                    "帖子 ${row.threadId} 的离线媒体不完整，未导出。"
                }
                bytes += file.length()
                check(bytes <= MAXIMUM_ARCHIVE_BYTES) { "备份内容超过 128 MB，请减少完全离线帖子后重试。" }
                check(++entryCount <= MAXIMUM_ENTRIES) { "备份文件条目过多，请减少离线媒体。" }
                asset.fileName
            }.sorted()
            ManifestItem(row.threadId, row.savedAtMilliseconds, sha256(entity.snapshotBlob))
        }
        val manifest = encodeManifest(items)
        check(bytes + manifest.size <= MAXIMUM_ARCHIVE_BYTES) { "备份内容超过 128 MB。" }
        val output = appContext.contentResolver.openOutputStream(uriValue.toUri(), "w") ?: error("无法创建备份文件。")
        output.use { raw ->
            val counting = CountingOutputStream(BufferedOutputStream(raw))
            ZipOutputStream(counting).use { zip ->
                zip.setLevel(6)
                zip.writeBytes("manifest.bin", manifest)
                for (item in items) {
                    val blob = checkNotNull(dao.load(item.threadId)).snapshotBlob
                    check(sha256(blob) == item.blobSha256) { "备份期间帖子已变更。" }
                    zip.writeBytes("Threads/${item.threadId}.blob", blob)
                    val directory = mediaStore.threadDirectory(item.threadId)
                    for (name in assets.getValue(item.threadId)) {
                        currentCoroutineContext().ensureActive()
                        zip.writeFile("Media/${item.threadId}/$name", File(directory, name))
                    }
                }
            }
            check(counting.count <= MAXIMUM_ARCHIVE_BYTES) { "生成的备份超过 128 MB。" }
        }
        items.size
    }

    suspend fun import(
        uriValue: String,
        mode: SavedThreadImportMode,
        onCommit: (List<Long>) -> Unit,
    ): SavedThreadBackupImportResult = withContext(Dispatchers.IO) {
        val root = File(appContext.cacheDir, "saved-thread-import-${UUID.randomUUID()}")
        check(root.mkdir()) { "无法创建备份导入暂存目录。" }
        val transactions = mutableListOf<SavedThreadMediaTransaction>()
        try {
            val extracted = extractArchive(uriValue.toUri(), root)
            val manifestFile = File(root, "manifest.bin")
            check(manifestFile.length() in 12L..MAXIMUM_MANIFEST_BYTES.toLong()) { "备份清单大小无效。" }
            val manifest = decodeManifest(manifestFile.readBytes())
            val selected = selectImports(manifest, mode)
            val expected = mutableSetOf("manifest.bin")
            for (item in manifest) {
                currentCoroutineContext().ensureActive()
                val (_, snapshot) = item.read(root)
                expected += "Threads/${item.threadId}.blob"
                snapshot.mediaAssets.forEach { expected += "Media/${item.threadId}/${it.fileName}" }
                if (item in selected) {
                    val directory = File(root, "Media/${item.threadId}").apply { mkdirs() }
                    transactions += mediaStore.prepareImported(snapshot, directory).transaction
                }
            }
            check(extracted == expected) { "备份包含缺失或无法识别的文件。" }
            currentCoroutineContext().ensureActive()
            // Re-read each checked file inside one transaction instead of
            // holding every decoded post plus a second copy of every blob.
            withContext(NonCancellable) {
                transactions.forEach(SavedThreadMediaTransaction::commit)
                database.withTransaction {
                    if (mode == SavedThreadImportMode.Replace) dao.clear()
                    for (item in selected) {
                        val (blob, snapshot) = item.read(root)
                        dao.upsert(snapshot.toEntity(blob))
                    }
                }
                transactions.forEach { runCatching { it.finish() } }
                transactions.clear()
                onCommit(selected.map(ManifestItem::threadId))
            }
            SavedThreadBackupImportResult(selected.size, manifest.size - selected.size)
        } catch (error: Throwable) {
            transactions.asReversed().forEach { runCatching { it.rollback() } }
            throw error
        } finally {
            root.deleteRecursively()
        }
    }

    private suspend fun selectImports(
        manifest: List<ManifestItem>,
        mode: SavedThreadImportMode,
    ): Set<ManifestItem> {
        if (mode == SavedThreadImportMode.Replace) return manifest.toSet()
        val local = dao.metadata().associate { it.threadId to it.savedAtMilliseconds }
        val newer = manifest.filter { it.savedAtMilliseconds > (local[it.threadId] ?: 0L) }
        // Apply the same cap and tie break as the DAO before staging media.
        val retained = (local + newer.associate { it.threadId to it.savedAtMilliseconds }).entries
            .sortedWith(compareByDescending<Map.Entry<Long, Long>> { it.value }.thenByDescending { it.key })
            .take(MAXIMUM_THREADS).mapTo(mutableSetOf()) { it.key }
        return newer.filterTo(linkedSetOf()) { it.threadId in retained }
    }

    private fun ManifestItem.read(root: File): Pair<ByteArray, SavedThreadSnapshot> {
        val file = File(root, "Threads/$threadId.blob")
        check(file.isFile && file.length() in 1..MAXIMUM_SNAPSHOT_BYTES) { "备份帖子快照缺失。" }
        val bytes = file.readBytes()
        check(sha256(bytes) == blobSha256) { "备份帖子快照校验失败。" }
        val snapshot = SavedThreadBlobCodec.decode(bytes).validated()
        check(snapshot.thread.id == threadId && snapshot.savedAtMilliseconds == savedAtMilliseconds) {
            "备份清单与帖子快照不一致。"
        }
        return bytes to snapshot
    }

    private fun extractArchive(uri: Uri, root: File): Set<String> {
        val declaredLength = appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        check(declaredLength < 0 || declaredLength <= MAXIMUM_ARCHIVE_BYTES) { "备份文件超过 128 MB。" }
        val input = appContext.contentResolver.openInputStream(uri) ?: error("无法读取备份文件。")
        val names = linkedSetOf<String>()
        var totalBytes = 0L
        ZipInputStream(BufferedInputStream(input)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                check(!entry.isDirectory && entry.name.matches(ENTRY_PATTERN)) { "备份文件路径无效。" }
                check(names.add(entry.name) && names.size <= MAXIMUM_ENTRIES) { "备份文件条目重复或过多。" }
                val destination = File(root, entry.name).canonicalFile
                check(destination.path.startsWith(root.canonicalPath + File.separator)) { "备份文件路径越界。" }
                check(destination.parentFile?.mkdirs() != false || destination.parentFile?.isDirectory == true)
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        totalBytes += count
                        check(totalBytes <= MAXIMUM_ARCHIVE_BYTES) { "备份解压后超过 128 MB。" }
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
                zip.closeEntry()
            }
        }
        check(names.isNotEmpty() && totalBytes > 0) { "备份文件为空。" }
        return names
    }

    private fun encodeManifest(items: List<ManifestItem>): ByteArray = ByteArrayOutputStream().use { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeInt(MANIFEST_MAGIC)
            output.writeInt(MANIFEST_VERSION)
            output.writeInt(items.size)
            items.forEach { item ->
                output.writeLong(item.threadId)
                output.writeLong(item.savedAtMilliseconds)
                output.writeUTF(item.blobSha256)
            }
        }
        bytes.toByteArray()
    }

    private fun decodeManifest(bytes: ByteArray): List<ManifestItem> {
        check(bytes.size in 12..MAXIMUM_MANIFEST_BYTES) { "备份清单大小无效。" }
        return DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            check(input.readInt() == MANIFEST_MAGIC && input.readInt() == MANIFEST_VERSION) { "备份版本不受支持。" }
            val count = input.readInt()
            check(count in 1..MAXIMUM_THREADS) { "备份帖子数量无效。" }
            List(count) {
                ManifestItem(input.readLong(), input.readLong(), input.readUTF()).also { item ->
                    check(item.threadId > 0 && item.savedAtMilliseconds > 0 && item.blobSha256.matches(DIGEST_PATTERN))
                }
            }.also { values ->
                check(values.map(ManifestItem::threadId).distinct().size == values.size && input.available() == 0) {
                    "备份清单重复或包含多余数据。"
                }
            }
        }
    }

    private data class ManifestItem(val threadId: Long, val savedAtMilliseconds: Long, val blobSha256: String)

    private companion object {
        const val MANIFEST_MAGIC = 0x5450424B
        const val MANIFEST_VERSION = 1
        const val MAXIMUM_THREADS = 100
        const val MAXIMUM_ENTRIES = 5_000
        const val MAXIMUM_MANIFEST_BYTES = 256 * 1_024
        const val MAXIMUM_SNAPSHOT_BYTES = 16L * 1_024 * 1_024
        const val MAXIMUM_ARCHIVE_BYTES = 128L * 1_024 * 1_024
        val DIGEST_PATTERN = Regex("^[0-9a-f]{64}$")
        val ENTRY_PATTERN = Regex(
            "^(manifest\\.bin|Threads/[1-9][0-9]*\\.blob|Media/[1-9][0-9]*/[a-z0-9_-]{1,100}\\.[a-z0-9]{1,8})$",
        )
    }
}

private class CountingOutputStream(output: OutputStream) : FilterOutputStream(output) {
    var count: Long = 0
        private set

    override fun write(value: Int) {
        out.write(value)
        count += 1
        check(count <= 128L * 1_024 * 1_024) { "备份文件超过 128 MB。" }
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        out.write(buffer, offset, length)
        count += length
        check(count <= 128L * 1_024 * 1_024) { "备份文件超过 128 MB。" }
    }
}

private fun ZipOutputStream.writeBytes(name: String, bytes: ByteArray) {
    putNextEntry(ZipEntry(name).apply { time = 0L })
    write(bytes)
    closeEntry()
}

private fun ZipOutputStream.writeFile(name: String, file: File) {
    putNextEntry(ZipEntry(name).apply { time = 0L })
    file.inputStream().use { it.copyTo(this) }
    closeEntry()
}

private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
