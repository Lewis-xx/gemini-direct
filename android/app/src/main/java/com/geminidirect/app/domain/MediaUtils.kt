package com.geminidirect.app.domain

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

object MediaUtils {

    private fun mediaDir(context: Context): File {
        return File(context.filesDir, "media").apply { mkdirs() }
    }

    fun getDisplayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                val name = cursor.getString(idx)
                if (!name.isNullOrBlank()) return name
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "file_${System.currentTimeMillis()}"
    }

    suspend fun copyAndCompressImage(
        context: Context,
        uri: Uri,
        maxDimension: Int = 1600,
        quality: Int = 82
    ): Pair<File, String> = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("无法读取图片")

        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)

        var sampleSize = 1
        while (options.outWidth / sampleSize > maxDimension * 2 ||
            options.outHeight / sampleSize > maxDimension * 2
        ) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
            ?: error("图片解码失败")

        val scaled = if (bitmap.width > maxDimension || bitmap.height > maxDimension) {
            val ratio = maxDimension.toFloat() / maxOf(bitmap.width, bitmap.height).toFloat()
            val w = (bitmap.width * ratio).toInt().coerceAtLeast(1)
            val h = (bitmap.height * ratio).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, w, h, true).also {
                if (it != bitmap) bitmap.recycle()
            }
        } else {
            bitmap
        }

        val outFile = File(mediaDir(context), "img_${UUID.randomUUID()}.jpg")
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        scaled.recycle()
        outFile.writeBytes(baos.toByteArray())
        outFile to "image/jpeg"
    }

    suspend fun copyUriToLocalFile(context: Context, uri: Uri, displayName: String): File =
        withContext(Dispatchers.IO) {
            val ext = displayName.substringAfterLast('.', "bin").take(10)
            val outFile = File(mediaDir(context), "att_${UUID.randomUUID()}.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            } ?: error("无法读取文件")
            outFile
        }

    suspend fun saveBase64ImageToLocal(
        context: Context,
        base64Data: String,
        mimeType: String
    ): File = withContext(Dispatchers.IO) {
        val raw = Base64.decode(base64Data, Base64.DEFAULT)
        val ext = when {
            mimeType.contains("jpeg") || mimeType.contains("jpg") -> "jpg"
            mimeType.contains("webp") -> "webp"
            else -> "png"
        }
        val outFile = File(mediaDir(context), "gen_${UUID.randomUUID()}.$ext")
        outFile.writeBytes(raw)
        outFile
    }

    suspend fun encodeFileToBase64(file: File): String = withContext(Dispatchers.IO) {
        Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
    }

    suspend fun saveImageToGallery(context: Context, localFile: File, mimeType: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val filename = "GeminiDirect_${System.currentTimeMillis()}.${localFile.extension.ifBlank { "png" }}"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/GeminiDirect")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@runCatching false
                resolver.openOutputStream(uri)?.use { out ->
                    localFile.inputStream().use { input -> input.copyTo(out) }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                true
            }.getOrDefault(false)
        }
}
