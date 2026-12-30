package io.github.hakunm.deepseekharness.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Gallery sources are read only. Only confirmed square crops are stored privately. */
class AvatarStore(context: Context, private val namespace: String = "pocket_avatar") {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(namespace, Context.MODE_PRIVATE)
    var uri: Uri?
        get() = prefs.getString("avatar_uri", null)?.let(Uri::parse)
        private set(value) { prefs.edit().putString("avatar_uri", value?.toString()).apply() }

    suspend fun decode(source: Uri): Bitmap = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, source)) { decoder, info, _ ->
                val ratio = minOf(1f, 2048f / maxOf(info.size.width, info.size.height))
                decoder.setTargetSize(maxOf(1, (info.size.width * ratio).toInt()), maxOf(1, (info.size.height * ratio).toInt()))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            } // ImageDecoder applies EXIF rotation and mirroring.
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            app.contentResolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Invalid image" }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
            val bitmap = app.contentResolver.openInputStream(source)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: error("Image unavailable")
            val orientation = app.contentResolver.openInputStream(source)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
            val matrix = Matrix().apply {
                when (orientation) {
                    2 -> setScale(-1f, 1f)
                    3 -> setRotate(180f)
                    4 -> setScale(1f, -1f)
                    5 -> { setRotate(90f); postScale(-1f, 1f) }
                    6 -> setRotate(90f)
                    7 -> { setRotate(270f); postScale(-1f, 1f) }
                    8 -> setRotate(270f)
                }
            }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            rotated
        }
    }

    suspend fun saveCrop(bitmap: Bitmap, crop: AvatarCropGeometry): Uri = withContext(Dispatchers.IO) {
        val c = crop.constrained()
        val output = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val directory = File(app.filesDir, if (namespace == "pocket_avatar") "avatars" else namespace).apply { check(isDirectory || mkdirs()) }
        val temp = File(directory, "${UUID.randomUUID()}.tmp")
        val target = File(directory, "${UUID.randomUUID()}.png")
        try {
            Canvas(output).drawBitmap(bitmap, null, RectF(c.left * 512, c.top * 512,
                (c.left + bitmap.width * c.scale) * 512, (c.top + bitmap.height * c.scale) * 512),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            temp.outputStream().use { check(output.compress(Bitmap.CompressFormat.PNG, 100, it)); it.fd.sync() }
            check(temp.renameTo(target))
            val result = Uri.fromFile(target)
            // Commit only after the entire new file exists; failure preserves the previous avatar.
            check(prefs.edit().putString("avatar_uri", result.toString()).commit())
            directory.listFiles()?.filter { it != target }?.forEach { it.delete() }
            result
        } finally {
            output.recycle()
            temp.delete()
        }
    }
}
