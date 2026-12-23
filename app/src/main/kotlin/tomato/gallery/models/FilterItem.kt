package tomato.gallery.models

import android.graphics.Bitmap
import tomato.gallery.helpers.PhotoFilter

data class FilterItem(var bitmap: Bitmap, val filter: PhotoFilter, val name: String)
