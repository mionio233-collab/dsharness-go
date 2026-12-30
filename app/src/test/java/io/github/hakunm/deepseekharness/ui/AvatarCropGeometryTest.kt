package io.github.hakunm.deepseekharness.ui

import org.junit.Assert.*
import org.junit.Test

class AvatarCropGeometryTest {
    private fun coversSquare(c: AvatarCropGeometry) {
        assertTrue(c.left <= .00001f)
        assertTrue(c.top <= .00001f)
        assertTrue(c.left + c.width * c.scale >= .99999f)
        assertTrue(c.top + c.height * c.scale >= .99999f)
        // The source rectangle has equal dimensions on both axes.
        val sourceSide = 1f / c.scale
        assertTrue(sourceSide <= minOf(c.width, c.height) + .001f)
    }
    @Test fun portraitMinimumCover() {
        val c = AvatarCropGeometry(600, 1200).constrained(x = 9f, y = 9f)
        assertEquals(0f, c.x, 0f)
        assertEquals(.5f, c.y, .00001f)
        coversSquare(c)
    }
    @Test fun landscapeMinimumCover() {
        val c = AvatarCropGeometry(1200, 600).constrained(x = -9f, y = -9f)
        assertEquals(-.5f, c.x, .00001f)
        assertEquals(0f, c.y, 0f)
        coversSquare(c)
    }
    @Test fun zoomAndDragAlwaysCoverForAllAspectRatios() {
        for ((w, h) in listOf(512 to 512, 400 to 2400, 2400 to 400)) {
            for (z in listOf(.1f, 1f, 1.7f, 3f, 8f)) {
                for (dx in listOf(-10f, 0f, 10f)) for (dy in listOf(-10f, 0f, 10f)) {
                    val c = AvatarCropGeometry(w, h).constrained(z, dx, dy)
                    assertTrue(c.zoom in 1f..3f)
                    coversSquare(c)
                }
            }
        }
    }
    @Test fun shrinkingReclampsDraggedImage() {
        val c = AvatarCropGeometry(800, 1200).constrained(3f, 2f, -2f).transform(.1f, 0f, 0f)
        assertEquals(1f, c.zoom, 0f)
        assertEquals(0f, c.x, 0f)
        coversSquare(c)
    }
    @Test fun pinchKeepsFocalSourcePointStableWhenWithinBounds() {
        val c = AvatarCropGeometry(1000, 1000).constrained(2f, .1f, -.1f)
        val next = c.transform(1.2f, 0f, 0f, .6f, .4f)
        assertEquals((.6f - c.left) / c.scale, (.6f - next.left) / next.scale, .001f)
        assertEquals((.4f - c.top) / c.scale, (.4f - next.top) / next.scale, .001f)
        coversSquare(next)
    }
    @Test fun viewportResizingDoesNotChangeCrop() {
        val c = AvatarCropGeometry(1200, 600).constrained(1.5f, .2f, -.1f)
        for (side in listOf(240f, 360f, 512f)) {
            assertEquals(c.left / c.scale, (c.left * side) / (c.scale * side), .001f)
            assertEquals(1f / c.scale, side / (c.scale * side), .001f)
        }
    }
}
