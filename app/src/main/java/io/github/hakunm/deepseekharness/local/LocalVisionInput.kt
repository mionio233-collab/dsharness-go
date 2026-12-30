package io.github.hakunm.deepseekharness.local

import android.graphics.ImageDecoder
import java.io.File

internal object LocalVisionInput {
    const val MARKER = "<__media__>"
    data class Routed(val messages: List<LocalMessage>, val images: List<LocalAttachment>)

    fun route(messages: List<LocalMessage>, visionSupported: Boolean): Routed {
        val images = mutableListOf<LocalAttachment>()
        val routed = messages.map { message ->
            require(MARKER !in message.content) { "消息含保留的图像标记，请移除 $MARKER" }
            val content = StringBuilder(message.content)
            message.attachments.forEach { attachment ->
                when {
                    attachment.isImage -> {
                        require(visionSupported) { "当前本地模型仅支持文本；请移除图片或选择 Gemma 4 E2B/E4B 并下载视觉投影。" }
                        require(message.role == "user") { "图片附件仅支持用户消息" }
                        images += attachment
                        content.append('\n').append(MARKER).append('\n')
                    }
                    !attachment.textContent.isNullOrBlank() -> {
                        require(MARKER !in attachment.textContent) { "附件包含保留的图像标记" }
                        content.append("\n附件 ").append(attachment.name).append(":\n").append(attachment.textContent)
                    }
                    else -> error("本地推理无法读取附件 ${attachment.name}；仅支持图片和已提取文本的文档，不支持音频/视频。")
                }
            }
            message.copy(content = content.toString(), attachments = emptyList())
        }
        require(images.size <= 4) { "本地视觉每次最多处理 4 张图片（含历史消息）；请开启新对话或减少图片。" }
        return Routed(routed, images)
    }

    /** Android decodes JPEG/PNG/WebP etc., applies orientation, and bounds memory before allocation. */
    fun addImage(session: Long, image: LocalAttachment) {
        val file = File(image.localPath)
        require(file.isFile) { "图片已不存在：${image.name}，请重新添加附件。" }
        val bitmap = try {
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))
                    val scale = minOf(1.0, 1536.0 / maxOf(info.size.width, info.size.height))
                    decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
                }
            } else {
                val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(file.path, options)
                require(options.outWidth > 0 && options.outHeight > 0) { "Invalid image dimensions" }
                options.inJustDecodeBounds = false
                options.inSampleSize = 1
                while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1536) options.inSampleSize *= 2
                options.inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                val decoded = requireNotNull(android.graphics.BitmapFactory.decodeFile(file.path, options))
                try {
                    val orientation = runCatching {
                        android.media.ExifInterface(file.path).getAttributeInt(
                            android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
                    }.getOrDefault(android.media.ExifInterface.ORIENTATION_NORMAL)
                    val matrix = android.graphics.Matrix().apply {
                        when (orientation) {
                            2 -> setScale(-1f, 1f)
                            3 -> setRotate(180f)
                            4 -> setScale(1f, -1f)
                            5 -> { setRotate(90f); postScale(-1f, 1f) }
                            6 -> setRotate(90f)
                            7 -> { setRotate(-90f); postScale(-1f, 1f) }
                            8 -> setRotate(-90f)
                        }
                    }
                    android.graphics.Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                        .also { if (it !== decoded) decoded.recycle() }
                } catch (e: Exception) { decoded.recycle(); throw e }
            }
        } catch (e: Exception) {
            throw IllegalArgumentException("无法解码图片 ${image.name}；请使用有效 JPEG、PNG 或 WebP 图片。", e)
        }
        try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val rgb = ByteArray(pixels.size * 3)
            pixels.forEachIndexed { index, pixel ->
                val alpha = pixel ushr 24
                for (channel in 0..2) {
                    val value = (pixel ushr (16 - channel * 8)) and 255
                    rgb[index * 3 + channel] = ((value * alpha + 255 * (255 - alpha)) / 255).toByte()
                }
            }
            LlamaCppBridge.addImage(session, rgb, bitmap.width, bitmap.height)
        } finally { bitmap.recycle() }
    }
}
