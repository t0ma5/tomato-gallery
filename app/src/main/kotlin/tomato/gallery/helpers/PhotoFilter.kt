package tomato.gallery.helpers

import android.graphics.Bitmap
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A color filter made of per-channel steps (tone curve, brightness, contrast), folded into one
 * 256-entry table per channel.
 *
 * The presets and the math come from zomato/AndroidPhotoFilters (Apache-2.0). That library is not
 * used directly because its native part is 4 KB aligned and can't load on 16 KB page-size x86_64 systems.
 */
class PhotoFilter private constructor(
    private val red: IntArray,
    private val green: IntArray,
    private val blue: IntArray
) {
    constructor() : this(identity(), identity(), identity())

    private val isIdentity = arrayOf(red, green, blue).all { table -> table.indices.all { table[it] == it } }

    /** Each argument is a list of (input, output) knots, sorted by input and running from 0 to 255. */
    fun toneCurve(
        rgb: List<Pair<Int, Int>>? = null,
        red: List<Pair<Int, Int>>? = null,
        green: List<Pair<Int, Int>>? = null,
        blue: List<Pair<Int, Int>>? = null
    ): PhotoFilter {
        val all = rgb?.let { curveTable(it) } ?: identity()
        val redCurve = red?.let { curveTable(it) } ?: identity()
        val greenCurve = green?.let { curveTable(it) } ?: identity()
        val blueCurve = blue?.let { curveTable(it) } ?: identity()
        return then({ redCurve[all[it]] }, { greenCurve[all[it]] }, { blueCurve[all[it]] })
    }

    fun brightness(value: Int): PhotoFilter {
        val step = { channel: Int -> (channel + value).coerceIn(0, 255) }
        return then(step, step, step)
    }

    fun contrast(value: Float): PhotoFilter {
        val step = { channel: Int -> ((((channel / 255f - 0.5f) * value) + 0.5f) * 255f).toInt().coerceIn(0, 255) }
        return then(step, step, step)
    }

    fun apply(pixel: Int): Int {
        return (pixel and ALPHA_MASK) or
            (red[(pixel shr 16) and 0xFF] shl 16) or
            (green[(pixel shr 8) and 0xFF] shl 8) or
            blue[pixel and 0xFF]
    }

    /** Filters [bitmap] in place and returns it, or returns a filtered copy if it is immutable. */
    fun processFilter(bitmap: Bitmap): Bitmap {
        if (isIdentity) {
            return bitmap
        }

        val output = if (bitmap.isMutable) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val width = output.width
        val height = output.height
        // in strips, so a big photo doesn't need a second full-size buffer
        val pixels = IntArray(width * minOf(STRIP_ROWS, height))
        var top = 0
        while (top < height) {
            val rows = minOf(STRIP_ROWS, height - top)
            output.getPixels(pixels, 0, width, 0, top, width, rows)
            for (i in 0 until width * rows) {
                pixels[i] = apply(pixels[i])
            }
            output.setPixels(pixels, 0, width, 0, top, width, rows)
            top += rows
        }
        return output
    }

    private fun then(redStep: (Int) -> Int, greenStep: (Int) -> Int, blueStep: (Int) -> Int): PhotoFilter {
        return PhotoFilter(
            IntArray(256) { redStep(red[it]) },
            IntArray(256) { greenStep(green[it]) },
            IntArray(256) { blueStep(blue[it]) }
        )
    }

    companion object {
        private const val ALPHA_MASK = 0xFF shl 24
        private const val STRIP_ROWS = 64

        private fun identity() = IntArray(256) { it }

        /** Joins the knots with quadratic Bezier segments and samples the result at every input level. */
        private fun curveTable(knots: List<Pair<Int, Int>>): IntArray {
            require(knots.size >= 3 && knots.first().first == 0 && knots.last().first == 255) { "Bad knots: $knots" }
            val xs = FloatArray(knots.size) { knots[it].first.toFloat() }
            val ys = FloatArray(knots.size) { knots[it].second.toFloat() }
            val controlXs = controlPoints(xs)
            val controlYs = controlPoints(ys)

            var segment = 0
            return IntArray(256) { level ->
                while (segment < knots.size - 2 && level > xs[segment + 1]) {
                    segment++
                }
                val t = segmentPosition(level.toFloat(), xs[segment], controlXs[segment], xs[segment + 1])
                val rest = 1 - t
                val y = rest * rest * ys[segment] + 2 * rest * t * controlYs[segment] + t * t * ys[segment + 1]
                y.roundToInt().coerceIn(0, 255)
            }
        }

        /** Solves x(t) = [x] for a quadratic Bezier segment that only grows in x. */
        private fun segmentPosition(x: Float, start: Float, control: Float, end: Float): Float {
            val distance = x - start
            if (distance <= 0f) {
                return 0f
            }
            val a = start - 2 * control + end
            val b = 2 * (control - start)
            val root = sqrt((b * b + 4 * a * distance).coerceAtLeast(0f))
            return (2 * distance / (b + root)).coerceIn(0f, 1f)
        }

        /** First control points of a smooth spline through [knots] (tridiagonal solve). */
        private fun controlPoints(knots: FloatArray): FloatArray {
            val n = knots.size - 1
            val rhs = FloatArray(n) { i ->
                when (i) {
                    0 -> knots[0] + 2 * knots[1]
                    n - 1 -> (8 * knots[n - 1] + knots[n]) / 2f
                    else -> 4 * knots[i] + 2 * knots[i + 1]
                }
            }
            val result = FloatArray(n)
            val factors = FloatArray(n)
            var b = 1f
            result[0] = rhs[0]
            for (i in 1 until n) {
                factors[i] = 1 / b
                b = (if (i < n - 1) 4f else 3.5f) - factors[i]
                result[i] = (rhs[i] - result[i - 1]) / b
            }
            for (i in 1 until n) {
                result[n - i - 1] -= factors[n - i] * result[n - i]
            }
            return result
        }
    }
}
