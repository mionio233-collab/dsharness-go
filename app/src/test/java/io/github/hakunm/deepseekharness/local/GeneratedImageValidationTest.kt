package io.github.hakunm.deepseekharness.local

import org.junit.Assert.assertThrows
import org.junit.Test

class GeneratedImageValidationTest {
    private fun raw(vararg pixels: IntArray): ByteArray = ByteArray(12) + pixels.flatMap { it.toList() }.map { it.toByte() }.toByteArray()

    @Test fun rejectsWhiteAndBlackEvenWithOpaqueAlpha() {
        assertThrows(BlankGeneratedImageException::class.java) {
            GeneratedImageValidation.requireNonBlank(raw(intArrayOf(255,255,255), intArrayOf(255,255,255)), 3)
        }
        assertThrows(BlankGeneratedImageException::class.java) {
            GeneratedImageValidation.requireNonBlank(raw(intArrayOf(0,0,0,255), intArrayOf(0,0,0,255)), 4)
        }
    }
    @Test fun rejectsUniformColorWithoutConfusingChannelDifferencesForDetail() {
        assertThrows(BlankGeneratedImageException::class.java) {
            GeneratedImageValidation.requireNonBlank(raw(intArrayOf(255,0,0), intArrayOf(255,0,0)), 3)
        }
    }
    @Test fun acceptsSpatialDetailInRgbAndRgba() {
        GeneratedImageValidation.requireNonBlank(raw(intArrayOf(20,30,40), intArrayOf(80,90,100)), 3)
        GeneratedImageValidation.requireNonBlank(raw(intArrayOf(20,30,40,255), intArrayOf(80,90,100,255)), 4)
    }
}
