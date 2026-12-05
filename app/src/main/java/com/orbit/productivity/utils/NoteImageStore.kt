package com.orbit.productivity.utils

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import com.orbit.productivity.data.entity.NoteImageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.Clock
import java.util.UUID

class NoteImageStore(
    context: Context,
    private val clock: Clock,
    private val privateRoot: File = context.filesDir
) {
    private val app = context.applicationContext
    data class CameraCapture(val name: String, val uri: Uri)

    fun file(relativePath: String): File {
        require(relativePath.startsWith("note_images/") && !relativePath.contains("..") && !relativePath.contains('\\'))
        return File(privateRoot, relativePath)
    }

    suspend fun import(noteId: Long, uris: List<Uri>): List<NoteImageEntity> {
        val imported = mutableListOf<NoteImageEntity>()
        return try {
            withContext(Dispatchers.IO) {
                for (uri in uris) imported += copyImage(noteId, uri)
                imported
            }
        } catch (failure: Exception) {
            withContext(NonCancellable + Dispatchers.IO) { imported.forEach { delete(it.relativePath) } }
            throw failure
        }
    }

    private fun copyImage(noteId: Long, uri: Uri): NoteImageEntity {
        val directory = File(privateRoot, "note_images")
        if (!directory.exists() && !directory.mkdirs()) throw IOException("Not enough storage to import this image.")
        val id = UUID.randomUUID().toString()
        val staging = File(directory, "$id.part")
        var destination: File? = null
        try {
            val input = app.contentResolver.openInputStream(uri)
                ?: throw IOException("Image is unavailable. Download it to this device and try again.")
            input.use { source ->
                FileOutputStream(staging).use { target -> source.copyTo(target); target.fd.sync() }
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(staging.absolutePath, bounds)
            val mime = bounds.outMimeType
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || mime == null || !mime.startsWith("image/")) {
                throw IOException("This file is not a readable image.")
            }
            val extension = when (mime) {
                "image/jpeg" -> "jpg"; "image/png" -> "png"; "image/webp" -> "webp"
                "image/gif" -> "gif"; "image/heif", "image/heic" -> "heic"
                "image/bmp" -> "bmp"; "image/avif" -> "avif"
                else -> "img"
            }
            val relative = "note_images/$id.$extension"
            destination = file(relative)
            if (!staging.renameTo(destination)) throw IOException("Unable to finish the image copy. Check available storage.")
            return NoteImageEntity(id, noteId, relative, mime, bounds.outWidth, bounds.outHeight, clock.millis())
        } catch (failure: SecurityException) {
            destination?.delete()
            throw IOException("Image access was denied. Select the image again.", failure)
        } catch (failure: IOException) {
            destination?.delete()
            throw IOException(failure.message ?: "Unable to copy image. Check available storage and local image access.", failure)
        } finally {
            staging.delete()
        }
    }

    suspend fun discard(images: List<NoteImageEntity>) = withContext(Dispatchers.IO) { images.forEach { delete(it.relativePath) }; Unit }
    fun delete(relativePath: String) { file(relativePath).delete() }

    suspend fun createCameraCapture(): CameraCapture {
        var staging: File? = null
        return try {
            withContext(Dispatchers.IO) {
                val directory = File(app.cacheDir, "camera_staging")
                if (!directory.exists() && !directory.mkdirs()) throw IOException("Unable to create camera file. Check available storage.")
                val name = "${UUID.randomUUID()}.jpg"
                val target = File(directory, name)
                staging = target
                if (!target.createNewFile()) throw IOException("Unable to create camera file.")
                CameraCapture(name, FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", target))
            }
        } catch (failure: Exception) {
            withContext(NonCancellable + Dispatchers.IO) { staging?.delete() }
            throw failure
        }
    }

    fun cameraUri(name: String): Uri {
        require(name.matches(Regex("[a-fA-F0-9-]+\\.jpg")))
        return FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", File(File(app.cacheDir, "camera_staging"), name))
    }
    suspend fun cancelCamera(name: String) = withContext(Dispatchers.IO) {
        require(name.matches(Regex("[a-fA-F0-9-]+\\.jpg")))
        File(File(app.cacheDir, "camera_staging"), name).delete()
        Unit
    }
}
