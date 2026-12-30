package io.github.hakunm.deepseekharness.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val thumbnails = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
}

@Composable
internal fun LocalFileThumbnail(path: String) {
    val bitmap by produceState<Bitmap?>(thumbnails.get(path), path) {
        value = thumbnails.get(path) ?: withContext(Dispatchers.IO) {
            runCatching {
                val file = File(path)
                require(file.isFile)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                require(bounds.outWidth > 0 && bounds.outHeight > 0)
                var sample = 1
                while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > 192) sample *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?.also { thumbnails.put(path, it) }
            }.getOrNull()
        }
    }
    val frame = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))
    val image = bitmap
    if (image != null) Image(image.asImageBitmap(), "本地图片缩略图", frame, contentScale = ContentScale.Crop)
    else Box(frame.background(MaterialTheme.colorScheme.surfaceVariant))
}
