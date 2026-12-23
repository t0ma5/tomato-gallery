package tomato.gallery.fragments

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.PictureDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.RelativeLayout
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.exifinterface.media.ExifInterface.*
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.alexvasilkov.gestures.GestureController
import com.alexvasilkov.gestures.State
import com.bumptech.glide.Glide
import com.bumptech.glide.Priority
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.DecodeFormat
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.resource.bitmap.Rotate
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.Target
import com.davemorrissey.labs.subscaleview.DecoderFactory
import com.davemorrissey.labs.subscaleview.ImageDecoder
import com.davemorrissey.labs.subscaleview.ImageRegionDecoder
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import com.awxkee.jxlcoder.JxlCoder
import com.github.penfeizhou.animation.apng.APNGDrawable
import com.github.penfeizhou.animation.avif.AVIFDrawable
import com.github.penfeizhou.animation.webp.WebPDrawable
import com.simplemobiletools.commons.extensions.*
import com.simplemobiletools.commons.helpers.ensureBackgroundThread
import com.simplemobiletools.commons.helpers.isRPlus
import tomato.gallery.R
import tomato.gallery.activities.PanoramaActivity
import tomato.gallery.activities.PhotoActivity
import tomato.gallery.activities.PhotoVideoActivity
import tomato.gallery.activities.ViewPagerActivity
import tomato.gallery.adapters.PortraitPhotosAdapter
import tomato.gallery.databinding.PagerPhotoItemBinding
import tomato.gallery.extensions.config
import tomato.gallery.extensions.logQuietly
import tomato.gallery.extensions.mediumExtra
import tomato.gallery.extensions.sendFakeClick
import tomato.gallery.helpers.*
import tomato.gallery.models.Medium
import tomato.gallery.svg.SvgSoftwareLayerSetter
import com.squareup.picasso.Callback
import com.squareup.picasso.Picasso
import it.sephiroth.android.library.exif2.ExifInterface
import pl.droidsonroids.gif.InputSource
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.ceil

@UnstableApi
class PhotoFragment : ViewPagerFragment() {
    private val DEFAULT_DOUBLE_TAP_ZOOM = 2f
    private val ZOOMABLE_VIEW_LOAD_DELAY = 100L
    private val SAME_ASPECT_RATIO_THRESHOLD = 0.01

    // devices with good displays, but the rest of the hardware not good enough for them
    private val WEIRD_DEVICES = arrayListOf(
        "motorola xt1685",
        "google nexus 5x"
    )

    var mCurrentRotationDegrees = 0
    private var mIsFragmentVisible = false
    private var mIsFullscreen = false
    private var mWasInit = false
    private var mIsPanorama = false
    private var mMotionPhotoInfo: MotionPhotoInfo? = null
    private var mMotionPlayer: ExoPlayer? = null
    private var mMotionExtractedFile: File? = null
    private var mMotionSurface: Surface? = null
    private var mIsSubsamplingVisible = false    // checking view.visibility is unreliable, use an extra variable for it
    private var mShouldResetImage = false
    private var mCurrentPortraitPhotoPath = ""
    private var mOriginalPath = ""
    private var mImageOrientation = -1
    private var mLoadZoomableViewHandler = Handler(Looper.getMainLooper())
    private var mScreenWidth = 0
    private var mScreenHeight = 0
    private var mCurrentGestureViewZoom = 1f
    private var mInitialZoom = 1f
    private var mHasInitialZoom = false

    private var mStoredShowExtendedDetails = false
    private var mStoredHideExtendedDetails = false
    private var mStoredAllowDeepZoomableImages = false
    private var mStoredShowHighestQuality = false
    private var mStoredExtendedDetails = 0

    private lateinit var mView: ViewGroup
    private lateinit var binding: PagerPhotoItemBinding
    private lateinit var mMedium: Medium

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val activity = requireActivity()
        val arguments = requireArguments()

        binding = PagerPhotoItemBinding.inflate(inflater, container, false)
        mView = binding.root
        if (!arguments.getBoolean(SHOULD_INIT_FRAGMENT, true)) {
            return mView
        }

        mMedium = arguments.mediumExtra()
        mOriginalPath = mMedium.path

        binding.apply {
            subsamplingView.setOnClickListener { photoClicked() }
            gesturesView.setOnClickListener { photoClicked() }
            gifView.setOnClickListener { photoClicked() }
            panoramaOutline.setOnClickListener { openPanorama() }
            motionPhotoPlay.setOnClickListener { toggleMotionPhoto() }
            motionPhotoSurface.setOnClickListener { toggleMotionPhoto() }
            instantPrevItem.setOnClickListener { listener?.goToPrevItem() }
            instantNextItem.setOnClickListener { listener?.goToNextItem() }

            // TalkBack: the page is one item named after the file. The image views lie on top of each other,
            // left visible they would be read twice.
            arrayOf(subsamplingView, gesturesView, gifView).forEach {
                it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            photoHolder.contentDescription = mMedium.name
            ViewCompat.replaceAccessibilityAction(photoHolder, AccessibilityActionCompat.ACTION_CLICK, getString(R.string.a11y_toggle_controls)) { _, _ ->
                photoClicked()
                true
            }
            ViewCompat.setScreenReaderFocusable(photoDetails, true)

            instantPrevItem.parentView = container
            instantNextItem.parentView = container

            photoBrightnessController.initialize(activity, slideInfo, true, container, singleTap = { x, y ->
                mView.apply {
                    if (subsamplingView.isVisible()) {
                        subsamplingView.sendFakeClick(x, y)
                    } else {
                        gesturesView.sendFakeClick(x, y)
                    }
                }
            })

            if (context.config.allowDownGesture) {
                gifView.setOnTouchListener { _, event ->
                    abs(gifViewFrame.controller.state.zoom - 1f) < MAX_ZOOM_EQUALITY_TOLERANCE && handleEvent(event)
                }

                setupGesturesViewStateListener()
                gesturesView.setOnTouchListener { _, event ->
                    abs(mCurrentGestureViewZoom - mInitialZoom) < MAX_ZOOM_EQUALITY_TOLERANCE && handleEvent(event)
                }

                subsamplingView.setOnTouchListener { _, event ->
                    subsamplingView.isZoomedOut() && handleEvent(event)
                }
            }
        }

        checkScreenDimensions()
        storeStateVariables()
        if (!mIsFragmentVisible && activity is PhotoActivity) {
            mIsFragmentVisible = true
        }

        if (mMedium.path.startsWith("content://") && !mMedium.path.startsWith("content://mms/")) {
            mMedium.path = requireContext().getRealPathFromURI(Uri.parse(mOriginalPath)) ?: mMedium.path
            if (isRPlus() && !isExternalStorageManager() && mMedium.path.startsWith("/storage/") && mMedium.isHidden()) {
                mMedium.path = mOriginalPath
            }

            if (mMedium.path.isEmpty()) {
                ensureBackgroundThread {
                    val cached = decodeContentUriToCache()
                    activity?.runOnUiThread {
                        if (!isAdded || view == null) {
                            return@runOnUiThread
                        }
                        if (cached == null) {
                            activity?.toast(com.simplemobiletools.commons.R.string.unknown_error_occurred)
                            return@runOnUiThread
                        }
                        mMedium.path = cached
                        initContent()
                    }
                }
                return mView
            }
        }

        initContent()
        return mView
    }

    private fun initContent() {
        mIsFullscreen = listener?.isFullscreen() == true
        loadImage()
        initExtendedDetails()
        mWasInit = true
        updateInstantSwitchWidths()
        ensureBackgroundThread {
            val ctx = context ?: return@ensureBackgroundThread
            val uri = MotionPhotoHelper.pathToUri(mMedium.path)
            val probe = MotionPhotoHelper.readProbe(ctx, uri)
            val probeText = probe?.let { MotionPhotoHelper.probeText(it) }
            checkIfPanorama(probeText)
            checkIfMotionPhoto(ctx, uri, probe, probeText)
        }
    }

    // Content URIs without a real path are decoded off the main thread, bounded to a sane size, into the cache.
    private fun decodeContentUriToCache(): String? {
        val ctx = context ?: return null
        val uri = Uri.parse(mOriginalPath)
        val resolver = ctx.contentResolver
        return try {
            val orientation = try {
                resolver.openInputStream(uri)?.use { stream ->
                    val exif = ExifInterface()
                    exif.readExif(stream, ExifInterface.Options.OPTION_ALL)
                    exif.getTag(ExifInterface.TAG_ORIENTATION)?.getValueAsInt(-1) ?: -1
                } ?: -1
            } catch (_: Exception) {
                -1
            }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null
            }

            val maxEdge = (maxOf(mScreenWidth, mScreenHeight) * 2).coerceIn(1024, 4096)
            var sampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > maxEdge) {
                sampleSize *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val original = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
            val rotated = rotateViaMatrix(original, orientation)
            if (rotated !== original) {
                original.recycle()
            }

            val name = (uri.lastPathSegment ?: "content_image").replace('/', '_')
            val file = File(ctx.externalCacheDir ?: ctx.cacheDir, name)
            FileOutputStream(file).use { rotated.compress(Bitmap.CompressFormat.JPEG, 100, it) }
            rotated.recycle()
            file.absolutePath
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    override fun onPause() {
        super.onPause()
        pauseMotionPhoto()
        activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ColorModeHelper.resetColorMode(activity)
        storeStateVariables()
    }

    override fun onResume() {
        super.onResume()
        val config = requireContext().config
        if (mWasInit && (config.showExtendedDetails != mStoredShowExtendedDetails || config.extendedDetails != mStoredExtendedDetails)) {
            initExtendedDetails()
        }

        if (mWasInit) {
            if (config.allowZoomingImages != mStoredAllowDeepZoomableImages || config.showHighestQuality != mStoredShowHighestQuality) {
                mIsSubsamplingVisible = false
                binding.subsamplingView.beGone()
                loadImage()
            } else if (mMedium.isGIF()) {
                loadGif()
            } else if (mIsSubsamplingVisible && mShouldResetImage) {
                binding.subsamplingView.onGlobalLayout {
                    binding.subsamplingView.resetView()
                }
            }
            mShouldResetImage = false
        }

        if (config.keepScreenOn) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        val allowPhotoGestures = config.allowPhotoGestures
        val allowInstantChange = config.allowInstantChange

        binding.apply {
            photoBrightnessController.beVisibleIf(allowPhotoGestures)
            instantPrevItem.beVisibleIf(allowInstantChange)
            instantNextItem.beVisibleIf(allowInstantChange)
        }

        storeStateVariables()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        releaseMotionPlayer()
        if (activity?.isDestroyed == false) {
            binding.subsamplingView.recycle()

            try {
                if (context != null) {
                    Glide.with(requireContext()).clear(binding.gesturesView)
                }
            } catch (e: Exception) {
                e.logQuietly()
            }
        }

        mLoadZoomableViewHandler.removeCallbacksAndMessages(null)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!mWasInit) {
            return
        }

        // avoid GIFs being skewed, played in wrong aspect ratio
        if (mMedium.isGIF()) {
            mView.onGlobalLayout {
                if (activity != null) {
                    measureScreen()
                    Handler(Looper.getMainLooper()).postDelayed({
                        binding.gifViewFrame.controller.resetState()
                        loadGif()
                    }, 50)
                }
            }
        } else {
            hideZoomableView()
            loadImage()
        }

        measureScreen()
        initExtendedDetails()
        updateInstantSwitchWidths()
        mShouldResetImage = true
    }

    override fun setMenuVisibility(menuVisible: Boolean) {
        super.setMenuVisibility(menuVisible)
        mIsFragmentVisible = menuVisible
        if (mWasInit) {
            if (!mMedium.isGIF() && !mMedium.isWebP() && !mMedium.isApng() && !mMedium.isAvif() && !mMedium.isJxl()) {
                photoFragmentVisibilityChanged(menuVisible)
            }
        }
    }

    private fun storeStateVariables() {
        requireContext().config.apply {
            mStoredShowExtendedDetails = showExtendedDetails
            mStoredHideExtendedDetails = hideExtendedDetails
            mStoredAllowDeepZoomableImages = allowZoomingImages
            mStoredShowHighestQuality = showHighestQuality
            mStoredExtendedDetails = extendedDetails
        }
    }

    private fun checkScreenDimensions() {
        if (mScreenWidth == 0 || mScreenHeight == 0) {
            measureScreen()
        }
    }

    private fun measureScreen() {
        val metrics = DisplayMetrics()
        activity?.windowManager?.defaultDisplay?.getRealMetrics(metrics)
        mScreenWidth = metrics.widthPixels
        mScreenHeight = metrics.heightPixels
    }

    private fun photoFragmentVisibilityChanged(isVisible: Boolean) {
        if (isVisible) {
            applyProperColorMode(binding.gesturesView.drawable)
            scheduleZoomableView()
        } else {
            hideZoomableView()
            pauseMotionPhoto()
            ColorModeHelper.resetColorMode(activity)
        }
    }

    private fun degreesForRotation(orientation: Int) = when (orientation) {
        ORIENTATION_ROTATE_270, ORIENTATION_TRANSPOSE -> 270
        ORIENTATION_ROTATE_180 -> 180
        ORIENTATION_ROTATE_90, ORIENTATION_TRANSVERSE -> 90
        else -> 0
    }

    private fun rotateViaMatrix(original: Bitmap, orientation: Int): Bitmap {
        val matrix = OrientationTransformation.getMatrix(orientation)
        return if (matrix.isIdentity) {
            original
        } else {
            Bitmap.createBitmap(original, 0, 0, original.width, original.height, matrix, true)
        }
    }

    private fun loadImage() {
        mHasInitialZoom = false
        checkScreenDimensions()

        if (mMedium.isPortrait() && context != null) {
            showPortraitStripe()
        } else if (mMedium.stackMembers.size > 1) {
            showStackStripe()
        }

        ensureBackgroundThread {
            mImageOrientation = getImageOrientation()
            activity?.runOnUiThread {
                when {
                    mMedium.isGIF() -> loadGif()
                    mMedium.isSVG() -> loadSVG()
                    mMedium.isApng() -> loadAPNG()
                    mMedium.isAvif() -> loadAVIF()
                    mMedium.isJxl() -> loadJXL()
                    else -> loadBitmap()
                }
            }
        }
    }

    private fun loadGif() {
        try {
            val pathToLoad = getPathToLoad(mMedium)
            val source = if (pathToLoad.startsWith("content://") || pathToLoad.startsWith("file://")) {
                InputSource.UriSource(requireContext().contentResolver, Uri.parse(pathToLoad))
            } else {
                InputSource.FileSource(pathToLoad)
            }

            binding.apply {
                gesturesView.beGone()
                gifViewFrame.beVisible()
                ensureBackgroundThread {
                    gifView.setInputSource(source)
                }
            }
        } catch (e: Exception) {
            loadBitmap()
        } catch (e: OutOfMemoryError) {
            loadBitmap()
        }
    }

    private fun loadSVG() {
        if (context != null) {
            Glide.with(requireContext())
                .`as`(PictureDrawable::class.java)
                .listener(SvgSoftwareLayerSetter())
                .load(mMedium.path)
                .into(binding.gesturesView)
        }
    }

    private fun loadAPNG() {
        if (context != null) {
            val drawable = APNGDrawable.fromFile(mMedium.path)
            showZoomableDrawable(drawable)
        }
    }

    private fun loadAVIF() {
        if (context != null) {
            val drawable = try {
                AVIFDrawable.fromFile(mMedium.path)
            } catch (_: Exception) {
                loadBitmap()
                return
            }
            if (drawable == null || drawable.intrinsicWidth == 0 || drawable.intrinsicHeight == 0) {
                loadBitmap()
                return
            }

            showZoomableDrawable(drawable)
        }
    }

    private fun loadJXL() {
        if (context == null) {
            return
        }

        ensureBackgroundThread {
            try {
                val pathToLoad = getPathToLoad(mMedium)
                val bytes = if (pathToLoad.startsWith("content://") || pathToLoad.startsWith("file://")) {
                    requireContext().contentResolver.openInputStream(Uri.parse(pathToLoad))?.use { it.readBytes() }
                } else {
                    File(pathToLoad).readBytes()
                } ?: return@ensureBackgroundThread

                val animated = try {
                    com.awxkee.jxlcoder.JxlAnimatedImage(bytes)
                } catch (_: Throwable) {
                    null
                }
                if (animated != null && animated.numberOfFrames > 1) {
                    val maxEdge = maxOf(mScreenWidth, mScreenHeight, 1)
                    val drawable = JxlAnimatedDrawable(animated, maxEdge)
                    activity?.runOnUiThread {
                        if (!isAdded) {
                            drawable.release()
                            return@runOnUiThread
                        }
                        showZoomableDrawable(drawable)
                        drawable.start()
                    }
                    return@ensureBackgroundThread
                }
                val bitmap = if (animated != null) {
                    try {
                        val srcW = animated.getWidth().coerceAtLeast(1)
                        val srcH = animated.getHeight().coerceAtLeast(1)
                        val maxEdge = (maxOf(mScreenWidth, mScreenHeight, 1) * 2).coerceAtMost(4096)
                        val scale = minOf(1f, maxEdge.toFloat() / maxOf(srcW, srcH))
                        animated.getFrame(0, (srcW * scale).toInt().coerceAtLeast(1), (srcH * scale).toInt().coerceAtLeast(1))
                    } finally {
                        animated.close()
                    }
                } else {
                    JxlCoder.decode(bytes)
                }
                activity?.runOnUiThread {
                    if (!isAdded) {
                        return@runOnUiThread
                    }
                    binding.gesturesView.setImageBitmap(bitmap)
                    binding.gesturesView.controller.settings.isZoomEnabled = true
                    applyProperColorMode(BitmapDrawable(resources, bitmap))
                }
            } catch (_: OutOfMemoryError) {
                activity?.runOnUiThread { loadBitmap() }
            } catch (_: Exception) {
                activity?.runOnUiThread { loadBitmap() }
            }
        }
    }

    private fun loadBitmap(addZoomableView: Boolean = true) {
        mHasInitialZoom = false
        if (context == null) {
            return
        }

        val path = getFilePathToShow()
        if (path.isWebP()) {
            val drawable = WebPDrawable.fromFile(path)
            if (drawable.intrinsicWidth == 0) {
                loadWithGlide(path, addZoomableView)
            } else {
                showZoomableDrawable(drawable)
            }
        } else {
            loadWithGlide(path, addZoomableView)
        }
    }

    private fun showZoomableDrawable(drawable: Drawable) {
        binding.gesturesView.setImageDrawable(drawable)
        binding.gesturesView.controller.settings.isZoomEnabled = true
    }

    private fun loadWithGlide(path: String, addZoomableView: Boolean) {
        val priority = if (mIsFragmentVisible) Priority.IMMEDIATE else Priority.NORMAL
        val options = RequestOptions()
            .signature(mMedium.getKey())
            .format(DecodeFormat.PREFER_ARGB_8888)
            .priority(priority)
            .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
            .fitCenter()

        if (mCurrentRotationDegrees != 0) {
            options.transform(Rotate(mCurrentRotationDegrees))
            options.diskCacheStrategy(DiskCacheStrategy.NONE)
        }

        Glide.with(requireContext())
            .load(path)
            .apply(options)
            .listener(object : RequestListener<Drawable> {
                override fun onLoadFailed(e: GlideException?, model: Any?, target: Target<Drawable>, isFirstResource: Boolean): Boolean {
                    if (activity != null && !activity!!.isDestroyed && !activity!!.isFinishing) {
                        tryLoadingWithPicasso(addZoomableView)
                    }
                    return false
                }

                override fun onResourceReady(
                    resource: Drawable,
                    model: Any,
                    target: Target<Drawable>,
                    dataSource: DataSource,
                    isFirstResource: Boolean
                ): Boolean {
                    applyProperColorMode(resource)
                    val allowZoomingImages = context?.config?.allowZoomingImages ?: true
                    binding.gesturesView.controller.settings.isZoomEnabled = mMedium.isRaw() || mCurrentRotationDegrees != 0 || allowZoomingImages == false
                    if (mIsFragmentVisible && addZoomableView) {
                        scheduleZoomableView()
                    }
                    return false
                }
            }).into(binding.gesturesView)
    }

    private fun tryLoadingWithPicasso(addZoomableView: Boolean) {
        var pathToLoad = if (getFilePathToShow().startsWith("content://")) getFilePathToShow() else "file://${getFilePathToShow()}"
        pathToLoad = pathToLoad.replace("%", "%25").replace("#", "%23")

        try {
            val picasso = Picasso.get()
                .load(pathToLoad)
                .centerInside()
                .stableKey(mMedium.getSignature())
                .resize(mScreenWidth, mScreenHeight)

            if (mCurrentRotationDegrees != 0) {
                picasso.rotate(mCurrentRotationDegrees.toFloat())
            } else {
                degreesForRotation(mImageOrientation).toFloat()
            }

            picasso.into(binding.gesturesView, object : Callback {
                override fun onSuccess() {
                    applyProperColorMode(binding.gesturesView.drawable)
                    binding.gesturesView.controller.settings.isZoomEnabled =
                        mMedium.isRaw() || mCurrentRotationDegrees != 0 || context?.config?.allowZoomingImages == false
                    if (mIsFragmentVisible && addZoomableView) {
                        scheduleZoomableView()
                    }
                }

                override fun onError(e: Exception?) {
                    if (mMedium.path != mOriginalPath) {
                        mMedium.path = mOriginalPath
                        loadImage()
                    }
                }
            })
        } catch (e: Exception) {
            e.logQuietly()
        }
    }

    private fun showPortraitStripe() {
        val files = File(mMedium.parentPath).listFiles()?.toMutableList() as? ArrayList<File>
        if (files != null) {
            val screenWidth = requireContext().realScreenSize.x
            val itemWidth =
                resources.getDimension(R.dimen.portrait_photos_stripe_height).toInt() + resources.getDimension(com.simplemobiletools.commons.R.dimen.one_dp)
                    .toInt()
            val sideWidth = screenWidth / 2 - itemWidth / 2
            val fakeItemsCnt = ceil(sideWidth / itemWidth.toDouble()).toInt()

            val paths = fillPhotoPaths(files, fakeItemsCnt)
            var curWidth = itemWidth
            while (curWidth < screenWidth) {
                curWidth += itemWidth
            }

            val sideElementWidth = curWidth - screenWidth
            val adapter = PortraitPhotosAdapter(requireContext(), paths, sideElementWidth) { position, x ->
                if (mIsFullscreen) {
                    return@PortraitPhotosAdapter
                }

                binding.photoPortraitStripe.smoothScrollBy((x + itemWidth / 2) - screenWidth / 2, 0)
                if (paths[position] != mCurrentPortraitPhotoPath) {
                    mCurrentPortraitPhotoPath = paths[position]
                    hideZoomableView()
                    loadBitmap()
                }
            }

            binding.photoPortraitStripe.adapter = adapter
            setupStripeBottomMargin()

            val coverIndex = getCoverImageIndex(paths)
            if (coverIndex != -1) {
                mCurrentPortraitPhotoPath = paths[coverIndex]
                setupStripeUpListener(adapter, screenWidth, itemWidth)

                binding.photoPortraitStripe.onGlobalLayout {
                    binding.photoPortraitStripe.scrollBy((coverIndex - fakeItemsCnt) * itemWidth, 0)
                    adapter.setCurrentPhoto(coverIndex)
                    binding.photoPortraitStripeWrapper.beVisible()
                    if (mIsFullscreen) {
                        binding.photoPortraitStripeWrapper.alpha = 0f
                    }
                }
            }
        }
    }

    private fun fillPhotoPaths(files: ArrayList<File>, fakeItemsCnt: Int): ArrayList<String> {
        val paths = ArrayList<String>()
        for (i in 0 until fakeItemsCnt) {
            paths.add("")
        }

        files.forEach {
            paths.add(it.absolutePath)
        }

        for (i in 0 until fakeItemsCnt) {
            paths.add("")
        }
        return paths
    }

    private fun setupStripeBottomMargin() {
        var bottomMargin = requireContext().navigationBarHeight + resources.getDimension(com.simplemobiletools.commons.R.dimen.normal_margin).toInt()
        if (requireContext().config.bottomActions) {
            bottomMargin += resources.getDimension(R.dimen.bottom_actions_height).toInt()
        }
        (binding.photoPortraitStripeWrapper.layoutParams as RelativeLayout.LayoutParams).bottomMargin = bottomMargin
    }

    private fun getCoverImageIndex(paths: ArrayList<String>): Int {
        var coverIndex = -1
        paths.forEachIndexed { index, path ->
            if (path.contains("cover", true)) {
                coverIndex = index
            }
        }

        if (coverIndex == -1) {
            paths.forEachIndexed { index, path ->
                if (path.isNotEmpty()) {
                    coverIndex = index
                }
            }
        }
        return coverIndex
    }

    private fun setupStripeUpListener(adapter: PortraitPhotosAdapter, screenWidth: Int, itemWidth: Int) {
        binding.photoPortraitStripe.setOnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_UP || event.action == MotionEvent.ACTION_CANCEL) {
                var closestIndex = -1
                var closestDistance = Integer.MAX_VALUE
                val center = screenWidth / 2
                for ((key, value) in adapter.views) {
                    val distance = Math.abs(value.x.toInt() + itemWidth / 2 - center)
                    if (distance < closestDistance) {
                        closestDistance = distance
                        closestIndex = key
                    }
                }

                Handler(Looper.getMainLooper()).postDelayed({
                    adapter.performClickOn(closestIndex)
                }, 100)
            }
            false
        }
    }

    private fun getFilePathToShow() = mCurrentPortraitPhotoPath.ifEmpty { getPathToLoad(mMedium) }

    private fun openPanorama() {
        Intent(context, PanoramaActivity::class.java).apply {
            putExtra(PATH, mMedium.path)
            startActivity(this)
        }
    }

    // probeText is the file head shared with the motion photo check, so the XMP is read once per page.
    private fun checkIfPanorama(probeText: String?) {
        val xmp = probeText ?: ""
        mIsPanorama = xmp.contains("GPano:UsePanoramaViewer=\"True\"", true) ||
            xmp.contains("<GPano:UsePanoramaViewer>True</GPano:UsePanoramaViewer>", true) ||
            xmp.contains("GPano:FullPanoWidthPixels=") ||
            xmp.contains("GPano:ProjectionType>Equirectangular")

        activity?.runOnUiThread {
            binding.panoramaOutline.beVisibleIf(mIsPanorama && mMotionPhotoInfo == null)
            if (mIsFullscreen) {
                binding.panoramaOutline.alpha = 0f
            }
        }
    }

    private fun checkIfMotionPhoto(ctx: Context, uri: Uri, probe: ByteArray?, probeText: String?) {
        val info = try {
            if (probe != null && probeText != null) MotionPhotoHelper.parseInfo(ctx, uri, probe, probeText) else null
        } catch (_: Exception) {
            null
        }
        mMotionPhotoInfo = info
        activity?.runOnUiThread {
            if (!isAdded) {
                return@runOnUiThread
            }
            binding.motionPhotoPlay.beVisibleIf(info != null)
            if (mIsFullscreen) {
                binding.motionPhotoPlay.alpha = 0f
            }
            (activity as? ViewPagerActivity)?.refreshMenuItems()
        }
    }

    private fun toggleMotionPhoto() {
        val info = mMotionPhotoInfo ?: return
        if (mMotionPlayer?.isPlaying == true) {
            pauseMotionPhoto()
            return
        }

        val existing = mMotionPlayer
        if (existing != null) {
            existing.play()
            binding.motionPhotoSurface.beVisible()
            binding.motionPhotoPlay.beGone()
            return
        }

        ensureBackgroundThread {
            val ctx = context ?: return@ensureBackgroundThread
            val file = MotionPhotoHelper.extractVideo(ctx, MotionPhotoHelper.pathToUri(mMedium.path), info)
            activity?.runOnUiThread {
                if (!isAdded) {
                    file?.delete()
                    return@runOnUiThread
                }
                if (file == null) {
                    activity?.toast(com.simplemobiletools.commons.R.string.unknown_error_occurred)
                    return@runOnUiThread
                }
                mMotionExtractedFile?.delete()
                mMotionExtractedFile = file
                startMotionPlayer(file)
            }
        }
    }

    private fun startMotionPlayer(file: File) {
        if (!isAdded) {
            return
        }

        val player = ExoPlayer.Builder(requireContext()).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            repeatMode = Player.REPEAT_MODE_ONE
            prepare()
            play()
        }
        mMotionPlayer = player
        val texture = binding.motionPhotoSurface
        texture.beVisible()
        binding.motionPhotoPlay.beGone()
        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                attachMotionSurface(player, surface)
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                if (mMotionPlayer === player) {
                    player.clearVideoSurface()
                }
                mMotionSurface?.release()
                mMotionSurface = null
                return true
            }

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
        }
        val surfaceTexture = texture.surfaceTexture
        if (texture.isAvailable && surfaceTexture != null) {
            attachMotionSurface(player, surfaceTexture)
        }
    }

    private fun attachMotionSurface(player: ExoPlayer, surfaceTexture: SurfaceTexture) {
        if (mMotionPlayer !== player) {
            return
        }
        mMotionSurface?.release()
        val surface = Surface(surfaceTexture)
        mMotionSurface = surface
        player.setVideoSurface(surface)
    }

    private fun pauseMotionPhoto() {
        mMotionPlayer?.pause()
        if (mMotionPhotoInfo != null) {
            binding.motionPhotoPlay.beVisible()
        }
    }

    private fun releaseMotionPlayer() {
        mMotionPlayer?.release()
        mMotionPlayer = null
        mMotionSurface?.release()
        mMotionSurface = null
        mMotionExtractedFile?.delete()
        mMotionExtractedFile = null
        if (::binding.isInitialized) {
            binding.motionPhotoSurface.beGone()
        }
    }

    fun hasMotionPhoto() = mMotionPhotoInfo != null

    private fun showStackStripe() {
        val files = mMedium.stackMembers.map { File(it) }.filter { it.exists() }
        if (files.size < 2) {
            return
        }
        showPathStripe(ArrayList(files))
    }

    private fun showPathStripe(files: ArrayList<File>) {
        val screenWidth = requireContext().realScreenSize.x
        val itemWidth =
            resources.getDimension(R.dimen.portrait_photos_stripe_height).toInt() + resources.getDimension(com.simplemobiletools.commons.R.dimen.one_dp)
                .toInt()
        val sideWidth = screenWidth / 2 - itemWidth / 2
        val fakeItemsCnt = ceil(sideWidth / itemWidth.toDouble()).toInt()
        val paths = fillPhotoPaths(files, fakeItemsCnt)
        var curWidth = itemWidth
        while (curWidth < screenWidth) {
            curWidth += itemWidth
        }
        val sideElementWidth = curWidth - screenWidth
        val adapter = PortraitPhotosAdapter(requireContext(), paths, sideElementWidth) { position, x ->
            if (mIsFullscreen) {
                return@PortraitPhotosAdapter
            }
            binding.photoPortraitStripe.smoothScrollBy((x + itemWidth / 2) - screenWidth / 2, 0)
            if (paths[position].isNotEmpty() && paths[position] != mCurrentPortraitPhotoPath) {
                mCurrentPortraitPhotoPath = paths[position]
                hideZoomableView()
                loadBitmap()
            }
        }

        binding.photoPortraitStripe.adapter = adapter
        setupStripeBottomMargin()
        val coverIndex = paths.indexOfFirst { it == mMedium.path }.takeIf { it >= 0 } ?: getCoverImageIndex(paths)
        if (coverIndex != -1) {
            mCurrentPortraitPhotoPath = paths[coverIndex]
            setupStripeUpListener(adapter, screenWidth, itemWidth)
            binding.photoPortraitStripe.onGlobalLayout {
                binding.photoPortraitStripe.scrollBy((coverIndex - fakeItemsCnt) * itemWidth, 0)
                adapter.setCurrentPhoto(coverIndex)
                binding.photoPortraitStripeWrapper.beVisible()
                if (mIsFullscreen) {
                    binding.photoPortraitStripeWrapper.alpha = 0f
                }
            }
        }
    }

    private fun scheduleZoomableView() {
        mLoadZoomableViewHandler.removeCallbacksAndMessages(null)
        mLoadZoomableViewHandler.postDelayed({
            if (mIsFragmentVisible && context?.config?.allowZoomingImages == true && (mMedium.isImage() || mMedium.isPortrait()) && !mIsSubsamplingVisible) {
                addZoomableView()
            }
        }, ZOOMABLE_VIEW_LOAD_DELAY)
    }

    private fun addZoomableView() {
        mIsSubsamplingVisible = true
        val config = requireContext().config
        val showHighestQuality = config.showHighestQuality
        val minTileDpi = if (showHighestQuality) -1 else getMinTileDpi()

        val bitmapDecoder = object : DecoderFactory<ImageDecoder> {
            override fun make() = MyGlideImageDecoder(mImageOrientation, mMedium.getKey())
        }

        val regionDecoder = object : DecoderFactory<ImageRegionDecoder> {
            override fun make() = PicassoRegionDecoder(showHighestQuality, mScreenWidth, mScreenHeight, minTileDpi, mImageOrientation)
        }

        var newOrientation = mCurrentRotationDegrees % 360
        if (newOrientation < 0) {
            newOrientation += 360
        }

        binding.subsamplingView.apply {
            setMaxTileSize(if (showHighestQuality) Integer.MAX_VALUE else 4096)
            setMinimumTileDpi(minTileDpi)
            background = ColorDrawable(Color.TRANSPARENT)
            bitmapDecoderFactory = bitmapDecoder
            regionDecoderFactory = regionDecoder
            maxScale = 10f
            beVisible()
            rotationEnabled = config.allowRotatingWithGestures
            isOneToOneZoomEnabled = config.allowOneToOneZoom
            orientation = newOrientation
            setImage(getFilePathToShow())

            onImageEventListener = object : SubsamplingScaleImageView.OnImageEventListener {
                override fun onReady() {
                    background = ColorDrawable(
                        if (config.blackBackground) {
                            Color.BLACK
                        } else {
                            context.getProperBackgroundColor()
                        }
                    )

                    val swapped = OrientationTransformation.whSwapped(mImageOrientation)
                    val useWidth = if (swapped) sHeight else sWidth
                    val useHeight = if (swapped) sWidth else sHeight
                    doubleTapZoomScale = getDoubleTapZoomScale(useWidth, useHeight)
                }

                override fun onImageLoadError(e: Exception) {
                    binding.gesturesView.controller.settings.isZoomEnabled = true
                    background = ColorDrawable(Color.TRANSPARENT)
                    mIsSubsamplingVisible = false
                    beGone()
                }

                override fun onImageRotation(degrees: Int) {
                    val useWidth = if (degrees == 90 || degrees == 270) sHeight else sWidth
                    val useHeight = if (degrees == 90 || degrees == 270) sWidth else sHeight
                    doubleTapZoomScale = getDoubleTapZoomScale(useWidth, useHeight)
                    mCurrentRotationDegrees = (mCurrentRotationDegrees + degrees) % 360
                    loadBitmap(false)

                    // ugly, but it works
                    (activity as? ViewPagerActivity)?.refreshMenuItems()
                    (activity as? PhotoVideoActivity)?.refreshMenuItems()
                }

                override fun onUpEvent() {
                    mShouldResetImage = false
                }
            }
        }
    }

    private fun getMinTileDpi(): Int {
        val metrics = resources.displayMetrics
        val averageDpi = (metrics.xdpi + metrics.ydpi) / 2
        val device = "${Build.BRAND} ${Build.MODEL}".lowercase()
        return when {
            WEIRD_DEVICES.contains(device) -> WEIRD_TILE_DPI
            averageDpi > 400 -> HIGH_TILE_DPI
            averageDpi > 300 -> NORMAL_TILE_DPI
            else -> LOW_TILE_DPI
        }
    }

    private fun getImageOrientation(): Int {
        val defaultOrientation = -1
        var orient = defaultOrientation

        try {
            val path = getFilePathToShow()
            orient = if (path.startsWith("content:/")) {
                requireContext().contentResolver.openInputStream(Uri.parse(path))?.use { inputStream ->
                    val exif = ExifInterface()
                    exif.readExif(inputStream, ExifInterface.Options.OPTION_ALL)
                    exif.getTag(ExifInterface.TAG_ORIENTATION)?.getValueAsInt(defaultOrientation)
                } ?: defaultOrientation
            } else {
                val exif = androidx.exifinterface.media.ExifInterface(path)
                exif.getAttributeInt(TAG_ORIENTATION, defaultOrientation)
            }

            // second full EXIF pass only where the first could not read the file (OTG); content URIs already used this parser
            if (!path.startsWith("content:/") && requireContext().isPathOnOTG(path)) {
                val uri = if (path.startsWith("content:/")) Uri.parse(path) else Uri.fromFile(File(path))
                orient = requireContext().contentResolver.openInputStream(uri)?.use { inputStream ->
                    val exif2 = ExifInterface()
                    exif2.readExif(inputStream, ExifInterface.Options.OPTION_ALL)
                    exif2.getTag(ExifInterface.TAG_ORIENTATION)?.getValueAsInt(defaultOrientation)
                } ?: defaultOrientation
            }
        } catch (e: Exception) {
            e.logQuietly()
        } catch (ignored: OutOfMemoryError) {
        }
        return orient
    }

    private fun getDoubleTapZoomScale(width: Int, height: Int): Float {
        val bitmapAspectRatio = height / width.toFloat()
        val screenAspectRatio = mScreenHeight / mScreenWidth.toFloat()

        return if (context == null || Math.abs(bitmapAspectRatio - screenAspectRatio) < SAME_ASPECT_RATIO_THRESHOLD) {
            DEFAULT_DOUBLE_TAP_ZOOM
        } else if (requireContext().portrait && bitmapAspectRatio <= screenAspectRatio) {
            mScreenHeight / height.toFloat()
        } else if (requireContext().portrait && bitmapAspectRatio > screenAspectRatio) {
            mScreenWidth / width.toFloat()
        } else if (!requireContext().portrait && bitmapAspectRatio >= screenAspectRatio) {
            mScreenWidth / width.toFloat()
        } else if (!requireContext().portrait && bitmapAspectRatio < screenAspectRatio) {
            mScreenHeight / height.toFloat()
        } else {
            DEFAULT_DOUBLE_TAP_ZOOM
        }
    }

    fun rotateImageViewBy(degrees: Int) {
        if (mIsSubsamplingVisible) {
            binding.subsamplingView.rotateBy(degrees)
        } else {
            mCurrentRotationDegrees = (mCurrentRotationDegrees + degrees) % 360
            mLoadZoomableViewHandler.removeCallbacksAndMessages(null)
            mIsSubsamplingVisible = false
            loadBitmap()
        }
    }

    private fun initExtendedDetails() {
        val ctx = context ?: return
        if (ctx.config.showExtendedDetails) {
            binding.photoDetails.beInvisible()   // make it invisible so we can measure it, but not show yet
            loadExtendedDetails(mMedium) { details ->
                if (context?.config?.showExtendedDetails != true) {
                    return@loadExtendedDetails
                }
                binding.photoDetails.apply {
                    text = details
                    onGlobalLayout {
                        if (isAdded) {
                            val realY = getExtendedDetailsY(height)
                            if (realY > 0) {
                                y = realY
                                beVisibleIf(text.isNotEmpty())
                                val hideExtendedDetails = context?.config?.hideExtendedDetails == true
                                alpha = if (!hideExtendedDetails || !mIsFullscreen) 1f else 0f
                            }
                        }
                    }
                }
            }
        } else {
            binding.photoDetails.beGone()
        }
    }

    private fun hideZoomableView() {
        if (context?.config?.allowZoomingImages == true) {
            mIsSubsamplingVisible = false
            binding.subsamplingView.recycle()
            binding.subsamplingView.beGone()
            mLoadZoomableViewHandler.removeCallbacksAndMessages(null)
        }
    }

    private fun photoClicked() {
        listener?.fragmentClicked()
    }

    private fun updateInstantSwitchWidths() {
        binding.instantPrevItem.layoutParams.width = mScreenWidth / 7
        binding.instantNextItem.layoutParams.width = mScreenWidth / 7
    }

    override fun fullscreenToggled(isFullscreen: Boolean) {
        this.mIsFullscreen = isFullscreen
        binding.apply {
            photoDetails.apply {
                if (mStoredShowExtendedDetails && isVisible() && context != null && resources != null) {
                    animate().y(getExtendedDetailsY(height))

                    if (mStoredHideExtendedDetails) {
                        animate().alpha(if (isFullscreen) 0f else 1f).start()
                    }
                }
            }

            if (mIsPanorama) {
                panoramaOutline.animate().alpha(if (isFullscreen) 0f else 1f).start()
                panoramaOutline.isClickable = !isFullscreen
            }
            if (mMotionPhotoInfo != null) {
                motionPhotoPlay.animate().alpha(if (isFullscreen) 0f else 1f).start()
                motionPhotoPlay.isClickable = !isFullscreen
            }

            if (mWasInit && (mMedium.isPortrait() || mMedium.stackMembers.size > 1)) {
                photoPortraitStripeWrapper.animate().alpha(if (isFullscreen) 0f else 1f).start()
            }
        }
    }

    private fun getExtendedDetailsY(height: Int): Float {
        val smallMargin = context?.resources?.getDimension(com.simplemobiletools.commons.R.dimen.small_margin) ?: return 0f
        val fullscreenOffset = smallMargin + if (mIsFullscreen) 0 else requireContext().navigationBarHeight
        val actionsHeight = if (requireContext().config.bottomActions && !mIsFullscreen) resources.getDimension(R.dimen.bottom_actions_height) else 0f
        return requireContext().realScreenSize.y - height - actionsHeight - fullscreenOffset
    }

    private fun setupGesturesViewStateListener() {
        binding.gesturesView.controller.addOnStateChangeListener(object : GestureController.OnStateChangeListener {
            override fun onStateChanged(state: State) {
                val settings = binding.gesturesView.controller.settings
                if (settings.hasImageSize() && settings.hasViewportSize() && !mHasInitialZoom) {
                    val zoomByWidth = settings.viewportWidth.toFloat() / settings.imageWidth
                    val zoomByHeight = settings.viewportHeight.toFloat() / settings.imageHeight
                    val fitZoom = maxOf(zoomByWidth, zoomByHeight)
                    mInitialZoom = state.zoom
                    var target = fitZoom
                    if (kotlin.math.abs(target - mInitialZoom) < MAX_ZOOM_EQUALITY_TOLERANCE) {
                        target = mInitialZoom * DEFAULT_DOUBLE_TAP_ZOOM
                    }
                    settings.doubleTapZoom = target.coerceAtMost(settings.maxZoom)
                    mHasInitialZoom = true
                }
                mCurrentGestureViewZoom = state.zoom
            }
        })
    }

    private fun applyProperColorMode(resource: Drawable?) {
        if (mIsFragmentVisible && activity != null) {
            ColorModeHelper.setColorModeForImage(
                activity = requireActivity(),
                bitmap = (resource as? BitmapDrawable)?.bitmap,
                ultraHdr = context?.config?.ultraHdrRendering ?: true
            )
        }
    }
}
