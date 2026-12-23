package tomato.gallery.helpers

data class NamedFilter(val name: String, val filter: PhotoFilter)

/** The editor's presets, with the values of zomato/AndroidPhotoFilters' SampleFilters (Apache-2.0). */
object FilterPack {
    fun getFilterPack(): List<NamedFilter> {
        return listOf(
            NamedFilter(
                "StarLit",
                PhotoFilter().toneCurve(
                    rgb = listOf(0 to 0, 34 to 6, 69 to 23, 100 to 58, 150 to 154, 176 to 196, 207 to 233, 255 to 255)
                )
            ),
            NamedFilter(
                "Blue Mess",
                PhotoFilter()
                    .toneCurve(red = listOf(0 to 0, 86 to 34, 117 to 41, 146 to 80, 170 to 151, 200 to 214, 225 to 242, 255 to 255))
                    .brightness(30)
                    .contrast(1f)
            ),
            NamedFilter(
                "Struck",
                PhotoFilter().toneCurve(
                    rgb = listOf(0 to 0, 80 to 43, 149 to 102, 201 to 173, 255 to 255),
                    red = listOf(0 to 0, 125 to 147, 177 to 199, 213 to 228, 255 to 255),
                    green = listOf(0 to 0, 57 to 76, 103 to 130, 167 to 192, 211 to 229, 255 to 255),
                    blue = listOf(0 to 0, 38 to 62, 75 to 112, 116 to 158, 171 to 204, 212 to 233, 255 to 255)
                )
            ),
            NamedFilter(
                "Lime",
                PhotoFilter().toneCurve(blue = listOf(0 to 0, 165 to 114, 255 to 255))
            ),
            NamedFilter(
                "Whisper",
                PhotoFilter()
                    .contrast(1.5f)
                    .toneCurve(
                        rgb = listOf(0 to 0, 174 to 109, 255 to 255),
                        red = listOf(0 to 0, 70 to 114, 157 to 145, 255 to 255),
                        green = listOf(0 to 0, 109 to 138, 255 to 255),
                        blue = listOf(0 to 0, 113 to 152, 255 to 255)
                    )
            ),
        )
    }
}
