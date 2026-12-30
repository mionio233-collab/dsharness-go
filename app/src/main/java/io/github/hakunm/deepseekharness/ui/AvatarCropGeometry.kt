package io.github.hakunm.deepseekharness.ui

import kotlin.math.max
import kotlin.math.min

/** Coordinates are normalized to the square viewport, independent of density/layout size. */
data class AvatarCropGeometry(val width: Int, val height: Int, val zoom: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    init { require(width > 0 && height > 0) }
    val scale: Float get() = zoom.coerceIn(1f, 3f) / min(width, height)
    val left: Float get() = (1f - width * scale) / 2f + x
    val top: Float get() = (1f - height * scale) / 2f + y
    fun constrained(zoom: Float = this.zoom, x: Float = this.x, y: Float = this.y): AvatarCropGeometry {
        val z = zoom.coerceIn(1f, 3f)
        val s = z / min(width, height)
        val limitX = max(0f, (width * s - 1f) / 2f)
        val limitY = max(0f, (height * s - 1f) / 2f)
        return copy(zoom = z, x = x.coerceIn(-limitX, limitX), y = y.coerceIn(-limitY, limitY))
    }
    fun transform(zoomFactor: Float, panX: Float, panY: Float, focalX: Float = .5f, focalY: Float = .5f): AvatarCropGeometry {
        val z = (zoom * zoomFactor).coerceIn(1f, 3f)
        val ratio = z / zoom
        return constrained(z, x * ratio + (focalX - .5f) * (1f - ratio) + panX,
            y * ratio + (focalY - .5f) * (1f - ratio) + panY)
    }
}
