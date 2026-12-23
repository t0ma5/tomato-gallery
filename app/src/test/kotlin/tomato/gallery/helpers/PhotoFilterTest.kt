package tomato.gallery.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoFilterTest {
    private fun gray(level: Int, alpha: Int = 0xFF) = (alpha shl 24) or (level shl 16) or (level shl 8) or level
    private fun red(pixel: Int) = (pixel shr 16) and 0xFF
    private fun green(pixel: Int) = (pixel shr 8) and 0xFF
    private fun blue(pixel: Int) = pixel and 0xFF

    @Test
    fun emptyFilterChangesNothing() {
        val filter = PhotoFilter()
        (0..255).forEach { assertEquals(gray(it), filter.apply(gray(it))) }
    }

    @Test
    fun curvePassesThroughItsKnots() {
        val knots = listOf(0 to 0, 34 to 6, 69 to 23, 100 to 58, 150 to 154, 176 to 196, 207 to 233, 255 to 255)
        val filter = PhotoFilter().toneCurve(rgb = knots)
        knots.forEach { (input, output) -> assertEquals(gray(output), filter.apply(gray(input))) }
    }

    @Test
    fun channelCurveLeavesOtherChannelsAlone() {
        val filter = PhotoFilter().toneCurve(blue = listOf(0 to 0, 165 to 114, 255 to 255))
        val result = filter.apply(gray(165))
        assertEquals(165, red(result))
        assertEquals(165, green(result))
        assertEquals(114, blue(result))
    }

    @Test
    fun brightnessAndContrastClamp() {
        assertEquals(gray(255), PhotoFilter().brightness(30).apply(gray(240)))
        assertEquals(gray(0), PhotoFilter().brightness(-30).apply(gray(10)))
        assertEquals(gray(0), PhotoFilter().contrast(1.5f).apply(gray(20)))
        assertEquals(gray(255), PhotoFilter().contrast(1.5f).apply(gray(240)))
    }

    @Test
    fun presetsKeepAlphaAndNeverStepBackwards() {
        FilterPack.getFilterPack().forEach { (name, filter) ->
            assertEquals(0x40, filter.apply(gray(100, alpha = 0x40)) ushr 24)
            listOf(this::red, this::green, this::blue).forEach { channel ->
                val levels = (0..255).map { channel(filter.apply(gray(it))) }
                assertTrue("$name is not monotonic", levels.zipWithNext().all { (a, b) -> b >= a })
            }
        }
    }
}
