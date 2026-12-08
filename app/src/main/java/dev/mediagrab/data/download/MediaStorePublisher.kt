package dev.mediagrab.data.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import dev.mediagrab.debug.Redactor
import dev.mediagrab.debug.Telemetry
import dev.mediagrab.util.MimeTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

data class PublishResult(
    val uri: Uri,
    val relativePath: String?,
)

/**
 * Two-phase MediaStore commit: insert with IS_PENDING=1, stream the bytes in, then clear the
 * flag. Devices without scoped storage (API 26-28) fall back to the public directory.
 */
class MediaStorePublisher(
    private val context: Context,
    private val telemetry: Telemetry = Telemetry.disabled(),
) {

    suspend fun publish(
        source: File,
        displayName: String,
        mimeType: String,
        albumFolder: String = FOLDER,
    ): PublishResult = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        try {
            val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                publishScoped(source, displayName, mimeType, albumFolder)
            } else {
                publishLegacy(source, displayName, mimeType, albumFolder)
            }
            telemetry.log(
                "publish_ok",
                "dir" to result.relativePath,
                "mime" to mimeType,
                "bytes" to source.length(),
                "durationMs" to (System.currentTimeMillis() - startedAt),
            )
            result
        } catch (error: Exception) {
            telemetry.log(
                "publish_failed",
                "mime" to mimeType,
                "message" to Redactor.message(error.message),
                "durationMs" to (System.currentTimeMillis() - startedAt),
            )
            throw error
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun publishScoped(source: File, displayName: String, mimeType: String, albumFolder: String): PublishResult {
        val resolver = context.contentResolver
        val relativePath = "${baseDirectoryFor(mimeType)}/$albumFolder"
        val collection = collectionFor(mimeType)

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = resolver.insert(collection, values)
            ?: error("Could not create a MediaStore entry for $displayName")

        try {
            resolver.openOutputStream(uri)?.use { output ->
                FileInputStream(source).use { input -> input.copyTo(output, DEFAULT_BUFFER_SIZE) }
            } ?: error("Could not open $uri for writing")

            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            return PublishResult(uri, "$relativePath/$displayName")
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }

    @Suppress("DEPRECATION")
    private fun publishLegacy(source: File, displayName: String, mimeType: String, albumFolder: String): PublishResult {
        val directory = File(
            Environment.getExternalStoragePublicDirectory(baseDirectoryFor(mimeType)),
            albumFolder,
        )
        if (!directory.exists() && !directory.mkdirs()) {
            error("Could not create ${directory.absolutePath}")
        }
        val target = File(directory, displayName)
        source.inputStream().use { input ->
            target.outputStream().use { output -> input.copyTo(output, DEFAULT_BUFFER_SIZE) }
        }
        MediaScannerBridge.scan(context, target)
        return PublishResult(Uri.fromFile(target), target.absolutePath)
    }

    private fun baseDirectoryFor(mimeType: String): String = when {
        MimeTypes.isVideo(mimeType) -> Environment.DIRECTORY_MOVIES
        MimeTypes.isAudio(mimeType) -> Environment.DIRECTORY_MUSIC
        MimeTypes.isImage(mimeType) -> Environment.DIRECTORY_PICTURES
        else -> Environment.DIRECTORY_DOWNLOADS
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun collectionFor(mimeType: String): Uri = when {
        MimeTypes.isVideo(mimeType) -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        MimeTypes.isAudio(mimeType) -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        MimeTypes.isImage(mimeType) -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    }

    /** Removes a previously published item from MediaStore (best effort). */
    suspend fun delete(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false)
    }

    companion object {
        const val FOLDER = "MediaGrab"
    }
}

private object MediaScannerBridge {
    @Suppress("DEPRECATION")
    fun scan(context: Context, file: File) {
        runCatching {
            android.media.MediaScannerConnection.scanFile(
                context,
                arrayOf(file.absolutePath),
                null,
                null,
            )
        }
    }
}
