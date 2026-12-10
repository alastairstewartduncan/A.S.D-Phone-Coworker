package com.asd.coworker.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.asd.coworker.ai.ImageData
import java.io.ByteArrayOutputStream
import java.io.File

/** Photos and videos: preparing them for vision models, thumbnails and sharing. */
object Media {
    private val imageExt = setOf("jpg", "jpeg", "png", "webp", "heic", "gif")
    private val videoExt = setOf("mp4", "3gp", "webm", "mkv", "mov")

    fun isImage(path: String) = path.substringAfterLast('.').lowercase() in imageExt
    fun isVideo(path: String) = path.substringAfterLast('.').lowercase() in videoExt
    fun isPdf(path: String) = path.substringAfterLast('.').lowercase() == "pdf"

    /** Renders the first [pages] pages of a PDF so vision models can read it. */
    fun pdfPages(file: File, pages: Int = 5, maxSide: Int = 1400): List<Bitmap> = runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                (0 until minOf(pages, renderer.pageCount)).map { i ->
                    renderer.openPage(i).use { page ->
                        val scale = maxSide.toFloat() / maxOf(page.width, page.height)
                        val bmp = Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp
                    }
                }
            }
        }
    }.getOrElse { emptyList() }

    fun authority(context: Context) = "${context.packageName}.files"

    fun uriFor(context: Context, file: File): Uri = FileProvider.getUriForFile(context, authority(context), file)

    /** Opens a project file in the phone's viewer (Photos, video player…). */
    fun open(context: Context, file: File) {
        val type = when {
            isImage(file.name) -> "image/*"
            isVideo(file.name) -> "video/*"
            isPdf(file.name) -> "application/pdf"
            else -> "*/*"
        }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uriFor(context, file), type)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Decodes an image no larger than [maxSide] px, upright per EXIF. */
    fun decodeScaled(file: File, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scaled = scaleDown(bitmap, maxSide)
        val rotation = runCatching {
            when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        if (rotation == 0f) return scaled
        return Bitmap.createBitmap(scaled, 0, 0, scaled.width, scaled.height, Matrix().apply { postRotate(rotation) }, true)
    }

    private fun scaleDown(bitmap: Bitmap, maxSide: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxSide) return bitmap
        val ratio = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt(), (bitmap.height * ratio).toInt(), true)
    }

    private fun toImageData(bitmap: Bitmap): ImageData {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return ImageData("image/jpeg", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
    }

    /** A few evenly spaced frames from a video, so models that only take images can "watch" it. */
    fun videoFrames(file: File, count: Int = 4, maxSide: Int = 1024): List<Bitmap> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.path)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            (0 until count).mapNotNull { i ->
                val atUs = if (durationMs <= 0) 0L else (durationMs * 1000L) * (2 * i + 1) / (2 * count)
                retriever.getFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { scaleDown(it, maxSide) }
            }
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** Images to send for one attachment: the photo itself, or frames from a video. */
    fun forModel(file: File): List<ImageData> = when {
        isImage(file.name) -> listOfNotNull(decodeScaled(file, 1568)?.let { toImageData(it) })
        isVideo(file.name) -> videoFrames(file).map { toImageData(it) }
        isPdf(file.name) -> pdfPages(file).map { toImageData(it) }
        else -> emptyList()
    }

    fun thumbnail(file: File, size: Int = 320): Bitmap? = when {
        isImage(file.name) -> decodeScaled(file, size)
        isVideo(file.name) -> videoFrames(file, count = 1, maxSide = size).firstOrNull()
        isPdf(file.name) -> pdfPages(file, pages = 1, maxSide = size).firstOrNull()
        else -> null
    }
}
