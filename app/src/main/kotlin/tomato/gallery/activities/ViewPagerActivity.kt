package tomato.gallery.activities

import android.animation.Animator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.res.Configuration
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore.Images
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.RelativeLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.exifinterface.media.ExifInterface
import androidx.print.PrintHelper
import androidx.viewpager.widget.ViewPager
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.Target
import com.simplemobiletools.commons.dialogs.ConfirmationDialog
import com.simplemobiletools.commons.dialogs.PropertiesDialog
import com.simplemobiletools.commons.dialogs.RenameItemDialog
import com.simplemobiletools.commons.extensions.*
import com.simplemobiletools.commons.helpers.*
import com.simplemobiletools.commons.models.FileDirItem
import tomato.gallery.BuildConfig
import tomato.gallery.R
import tomato.gallery.adapters.MyPagerAdapter
import tomato.gallery.asynctasks.GetMediaAsynctask
import tomato.gallery.databinding.ActivityMediumBinding
import tomato.gallery.databinding.DialogCopyTextProgressBinding
import tomato.gallery.dialogs.CopyTextDialog
import tomato.gallery.dialogs.DeleteWithRememberDialog
import tomato.gallery.dialogs.OptimizeJpegsDialog
import tomato.gallery.dialogs.SaveAsDialog
import tomato.gallery.dialogs.SlideshowDialog
import tomato.gallery.extensions.*
import tomato.gallery.fragments.PhotoFragment
import tomato.gallery.fragments.VideoFragment
import tomato.gallery.fragments.ViewPagerFragment
import tomato.gallery.helpers.*
import tomato.gallery.models.Medium
import tomato.gallery.models.ThumbnailItem
import java.io.File
import kotlin.math.min

private const val SAVED_CURRENT_PATH = "saved_current_path"

@Suppress("UNCHECKED_CAST")
class ViewPagerActivity : SimpleActivity(), ViewPager.OnPageChangeListener, ViewPagerFragment.FragmentListener, ViewerMotionHost {
    private var mPath = ""
    private var copyTextInProgress = false
    private var mDirectory = ""
    private var mIsFullScreen = false
    private var mPos = -1
    private var mShowAll = false
    private var mIsSlideshowActive = false
    private var mPrevHashcode = 0
    private var mExitBypass = false
    private var mSlideshowAnimator: ValueAnimator? = null
    private lateinit var viewerMotion: ViewerMotion
    private lateinit var actionSheet: ActionSheetController

    private var mSlideshowHandler = Handler(Looper.getMainLooper())
    private var mSlideshowInterval = SLIDESHOW_DEFAULT_INTERVAL
    private var mSlideshowMoveBackwards = false
    private var mSlideshowMedia = mutableListOf<Medium>()
    private var mRestoredPath = ""
    private var mIsPathFromMediaStore = false
    private var mAreSlideShowMediaVisible = false

    private var mTemporarilyShowHiddenForView = false
    private var mIsTogglingVisibility = false
    private var mOriginalBrightness: Float? = null
    private var mIsOrientationLocked = false

    private var mMediaFiles = ArrayList<Medium>()
    private var mFavoritePaths = ArrayList<String>()
    private var mFavoritesLoaded = false
    private var mIgnoredPaths = ArrayList<String>()

    private val binding by viewBinding(ActivityMediumBinding::inflate)
    private val viewVideoLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            if (result.data!!.getBooleanExtra(GO_TO_NEXT_ITEM, false)) {
                goToNextItem()
            } else if (result.data!!.getBooleanExtra(GO_TO_PREV_ITEM, false)) {
                goToPrevItem()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        showTransparentTop = true
        super.onCreate(savedInstanceState)
        mRestoredPath = savedInstanceState?.getString(SAVED_CURRENT_PATH).orEmpty()
        setContentView(binding.root)
        setupEdgeToEdge(padBottomSystem = listOf(binding.bottomActions.bottomActionsWrapper))
        setupOptionsMenu()
        refreshMenuItems()

        window.decorView.setBackgroundColor(Color.TRANSPARENT)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        binding.viewerScrim.setBackgroundColor(if (config.blackBackground) Color.BLACK else getProperBackgroundColor())
        binding.bottomActions.bottomMore.setImageResource(com.simplemobiletools.commons.R.drawable.ic_three_dots_vector)
        binding.bottomActions.bottomMore.setColorFilter(Color.WHITE)
        binding.bottomActions.bottomMore.setOnLongClickListener { toast(R.string.more_actions); true }
        viewerMotion = ViewerMotion(
            this,
            binding.viewPager,
            binding.viewerScrim,
            { getCurrentPath() },
            { ViewerTransition.photoRect(it) },
        )
        actionSheet = ActionSheetController(binding.viewerMoreSheet, binding.viewerSheetDim, binding.bottomActions.bottomMore)
        actionSheet.wire()
        binding.viewPager.setOnTouchListener { _, event ->
            if (mIsSlideshowActive && event.actionMasked == MotionEvent.ACTION_DOWN && binding.viewPager.isFakeDragging) {
                mSlideshowAnimator?.cancel()
                if (binding.viewPager.isFakeDragging) {
                    try {
                        binding.viewPager.endFakeDrag()
                    } catch (e: Exception) {
                        e.logQuietly()
                    }
                }
            }
            false
        }
        binding.topShadow.layoutParams.height = statusBarHeight + actionBarHeight
        checkNotchSupport()
        (MediaActivity.mMedia.clone() as ArrayList<ThumbnailItem>).filterIsInstanceTo(mMediaFiles, Medium::class.java)

        handleMediaAccess {
            if (it) {
                ensureAppUnlocked {
                    initViewPager()
                }
            } else {
                toast(com.simplemobiletools.commons.R.string.no_storage_permissions)
                finish()
            }
        }

        initFavorites()
        if (savedInstanceState == null) {
            ensureBackgroundThread { MotionPhotoHelper.clearStaleExtractions(applicationContext) }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!hasMediaAccess()) {
            finish()
            return
        }

        if (config.bottomActions) {
            window.navigationBarColor = Color.TRANSPARENT
        } else {
            setTranslucentNavigation()
        }

        initBottomActions()
        mOriginalBrightness = window.applyMaxBrightness(config.maxBrightness, mOriginalBrightness)

        setupOrientation()
        refreshMenuItems()

        val filename = getCurrentMedium()?.name ?: mPath.getFilenameFromPath()
        binding.mediumViewerToolbar.title = filename
    }

    override fun onPause() {
        super.onPause()
        stopSlideshow()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        getCurrentPath().takeIf { it.isNotEmpty() }?.let { outState.putString(SAVED_CURRENT_PATH, it) }
    }

    override fun onDestroy() {
        super.onDestroy()
        window.applyMaxBrightness(false, mOriginalBrightness)
        if (mTemporarilyShowHiddenForView) {
            config.temporarilyShowHidden = false
        }

        if (config.isThirdPartyIntent) {
            config.isThirdPartyIntent = false

            if (intent.extras == null || isExternalIntent()) {
                mMediaFiles.clear()
            }
        }
    }

    fun refreshMenuItems() {
        val currentMedium = getCurrentMedium() ?: return
        val visibleBottomActions = if (config.bottomActions) config.visibleBottomActions else 0

        runOnUiThread {
            if (mFavoritesLoaded) {
                currentMedium.isFavorite = mFavoritePaths.contains(currentMedium.path)
            }
            val rotationDegrees = getCurrentPhotoFragment()?.mCurrentRotationDegrees ?: 0
            binding.mediumViewerToolbar.menu.apply {
                findItem(R.id.menu_show_on_map).isVisible = visibleBottomActions and BOTTOM_ACTION_SHOW_ON_MAP == 0
                findItem(R.id.menu_slideshow).isVisible = visibleBottomActions and BOTTOM_ACTION_SLIDESHOW == 0
                findItem(R.id.menu_properties).isVisible = visibleBottomActions and BOTTOM_ACTION_PROPERTIES == 0
                findItem(R.id.menu_delete).isVisible = visibleBottomActions and BOTTOM_ACTION_DELETE == 0
                findItem(R.id.menu_share).isVisible = visibleBottomActions and BOTTOM_ACTION_SHARE == 0
                findItem(R.id.menu_edit).isVisible = visibleBottomActions and BOTTOM_ACTION_EDIT == 0 && !currentMedium.isSVG()
                findItem(R.id.menu_rename).isVisible = visibleBottomActions and BOTTOM_ACTION_RENAME == 0 && !currentMedium.getIsInRecycleBin()
                findItem(R.id.menu_rotate).isVisible = currentMedium.isImage() && visibleBottomActions and BOTTOM_ACTION_ROTATE == 0
                findItem(R.id.menu_set_as).isVisible = visibleBottomActions and BOTTOM_ACTION_SET_AS == 0
                findItem(R.id.menu_copy_to).isVisible = visibleBottomActions and BOTTOM_ACTION_COPY == 0
                findItem(R.id.menu_copy_to_clipboard).isVisible = currentMedium.isImage()
                findItem(R.id.menu_copy_text).isVisible = currentMedium.isImage()
        findItem(R.id.menu_move_to).isVisible = visibleBottomActions and BOTTOM_ACTION_MOVE == 0 && !currentMedium.getIsInRecycleBin()
                findItem(R.id.menu_save_as).isVisible = rotationDegrees != 0
                findItem(R.id.menu_print).isVisible = currentMedium.isImage() || currentMedium.isRaw()
                findItem(R.id.menu_resize).isVisible = visibleBottomActions and BOTTOM_ACTION_RESIZE == 0 && currentMedium.isImage()
                findItem(R.id.menu_optimize_jpeg).isVisible = JpegOptim.isAvailable && currentMedium.path.isJpg()
                findItem(R.id.menu_add_tag).isVisible = !currentMedium.getIsInRecycleBin()
                findItem(R.id.menu_trim_video).isVisible = currentMedium.isVideo()
                findItem(R.id.menu_save_frame).isVisible = currentMedium.isVideo()
                findItem(R.id.menu_save_motion_video).isVisible = currentMedium.isImage() && (getCurrentPhotoFragment()?.hasMotionPhoto() == true)
                findItem(R.id.menu_remove_location).isVisible = currentMedium.isImage() || currentMedium.isRaw()
                findItem(R.id.menu_remove_metadata).isVisible = currentMedium.isImage() || currentMedium.isRaw()
                findItem(R.id.menu_hide).isVisible =
                    (!isRPlus() || isExternalStorageManager()) && !currentMedium.isHidden() && visibleBottomActions and BOTTOM_ACTION_TOGGLE_VISIBILITY == 0 && !currentMedium.getIsInRecycleBin()

                findItem(R.id.menu_unhide).isVisible =
                    (!isRPlus() || isExternalStorageManager()) && currentMedium.isHidden() && visibleBottomActions and BOTTOM_ACTION_TOGGLE_VISIBILITY == 0 && !currentMedium.getIsInRecycleBin()

                findItem(R.id.menu_add_to_favorites).isVisible =
                    !currentMedium.isFavorite && visibleBottomActions and BOTTOM_ACTION_TOGGLE_FAVORITE == 0 && !currentMedium.getIsInRecycleBin()

                findItem(R.id.menu_remove_from_favorites).isVisible =
                    currentMedium.isFavorite && visibleBottomActions and BOTTOM_ACTION_TOGGLE_FAVORITE == 0 && !currentMedium.getIsInRecycleBin()

                findItem(R.id.menu_restore_file).isVisible = currentMedium.path.startsWith(recycleBinPath)
                findItem(R.id.menu_create_shortcut).isVisible = isOreoPlus()
                findItem(R.id.menu_change_orientation).isVisible = rotationDegrees == 0 && visibleBottomActions and BOTTOM_ACTION_CHANGE_ORIENTATION == 0
                findItem(R.id.menu_change_orientation).icon = resources.getDrawable(getChangeOrientationIcon())
                findItem(R.id.menu_rotate).setShowAsAction(
                    if (rotationDegrees != 0) {
                        MenuItem.SHOW_AS_ACTION_ALWAYS
                    } else {
                        MenuItem.SHOW_AS_ACTION_IF_ROOM
                    }
                )
            }

            if (visibleBottomActions != 0) {
                updateBottomActionIcons(currentMedium)
            }
        }
    }

    private fun setupOptionsMenu() {
        (binding.mediumViewerAppbar.layoutParams as RelativeLayout.LayoutParams).topMargin = statusBarHeight
        binding.mediumViewerToolbar.apply {
            setTitleTextColor(Color.WHITE)
            overflowIcon = resources.getColoredDrawableWithColor(com.simplemobiletools.commons.R.drawable.ic_three_dots_vector, Color.WHITE)
            navigationIcon = resources.getColoredDrawableWithColor(com.simplemobiletools.commons.R.drawable.ic_arrow_left_vector, Color.WHITE)
        }

        updateMenuItemColors(binding.mediumViewerToolbar.menu, forceWhiteIcons = true)
        binding.mediumViewerToolbar.setOnMenuItemClickListener { menuItem ->
            if (getCurrentMedium() == null) {
                return@setOnMenuItemClickListener true
            }

            when (menuItem.itemId) {
                R.id.menu_set_as -> setAs(getCurrentPath())
                R.id.menu_slideshow -> initSlideshow()
                R.id.menu_copy_to -> checkMediaManagementAndCopy(true)
                R.id.menu_copy_to_clipboard -> copyImageToClipboard()
                R.id.menu_copy_text -> copyTextFromPhoto()
                R.id.menu_move_to -> moveFileTo()
                R.id.menu_open_with -> openPath(getCurrentPath(), true)
                R.id.menu_hide -> toggleFileVisibility(true)
                R.id.menu_unhide -> toggleFileVisibility(false)
                R.id.menu_share -> shareMediumPath(getCurrentPath())
                R.id.menu_delete -> checkDeleteConfirmation()
                R.id.menu_rename -> checkMediaManagementAndRename()
                R.id.menu_print -> printFile()
                R.id.menu_edit -> openEditor(getCurrentPath())
                R.id.menu_properties -> showProperties()
                R.id.menu_show_on_map -> showFileOnMap(getCurrentPath())
                R.id.menu_rotate_right -> rotateImage(90)
                R.id.menu_rotate_left -> rotateImage(-90)
                R.id.menu_rotate_one_eighty -> rotateImage(180)
                R.id.menu_add_to_favorites -> toggleFavorite()
                R.id.menu_remove_from_favorites -> toggleFavorite()
                R.id.menu_restore_file -> restoreFile()
                R.id.menu_force_portrait -> toggleOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
                R.id.menu_force_landscape -> toggleOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
                R.id.menu_force_landscape_reverse -> toggleOrientation(ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE)
                R.id.menu_default_orientation -> toggleOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
                R.id.menu_save_as -> saveImageAs()
                R.id.menu_create_shortcut -> createShortcut()
                R.id.menu_resize -> resizeImage()
                R.id.menu_optimize_jpeg -> optimizeJpeg()
                R.id.menu_add_tag -> addTagToCurrent()
                R.id.menu_trim_video -> trimCurrentVideo()
                R.id.menu_save_frame -> saveCurrentVideoFrame()
                R.id.menu_save_motion_video -> saveMotionPhotoVideo()
                R.id.menu_remove_location -> stripMetadata(gpsOnly = true)
                R.id.menu_remove_metadata -> stripMetadata(gpsOnly = false)
                R.id.menu_settings -> launchSettings()
                else -> return@setOnMenuItemClickListener false
            }
            return@setOnMenuItemClickListener true
        }

        binding.mediumViewerToolbar.setNavigationOnClickListener {
            finish()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        if (requestCode == REQUEST_EDIT_IMAGE && resultCode == Activity.RESULT_OK && resultData != null) {
            mPos = -1
            mPrevHashcode = 0
            refreshViewPager()
        } else if (requestCode == REQUEST_SET_AS && resultCode == Activity.RESULT_OK) {
            toast(R.string.wallpaper_set_successfully)
        }
        super.onActivityResult(requestCode, resultCode, resultData)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        initBottomActionsLayout()
        (binding.mediumViewerAppbar.layoutParams as RelativeLayout.LayoutParams).topMargin = statusBarHeight
    }

    private fun initViewPager() {
        val trusted = intent.isTrustedInternal()
        val uri = intent.data
        if (uri != null) {
            var cursor: Cursor? = null
            try {
                val authority = uri.authority
                val trustMediaStore = authority == "media" || authority == "com.android.providers.media.documents"
                if (trustMediaStore) {
                    val proj = arrayOf(Images.Media.DATA)
                    cursor = contentResolver.query(uri, proj, null, null, null)
                    if (cursor?.moveToFirst() == true) {
                        mPath = cursor.getStringValue(Images.Media.DATA)
                        mIsPathFromMediaStore = true
                    }
                }
            } finally {
                cursor?.close()
            }
        } else {
            try {
                mPath = intent.getStringExtra(PATH) ?: ""

                // make sure "Open Recycle Bin" works well with "Show all folders content"
                mShowAll = config.showAll && (mPath.isNotEmpty() && !mPath.startsWith(recycleBinPath))
            } catch (e: Exception) {
                showErrorToast(e)
                finish()
                return
            }
        }

        if (trusted && intent.extras?.containsKey(REAL_FILE_PATH) == true) {
            mPath = intent.extras!!.getString(REAL_FILE_PATH)!!
        }

        // exported (REVIEW): an outside caller must not reach the recycle bin or any other app-private file
        if (!trusted && (isInsideAppPrivateDirs(mPath) || isInsideAppPrivateDirs(getPortraitPath()))) {
            toast(com.simplemobiletools.commons.R.string.unknown_error_occurred)
            finish()
            return
        }

        // recreated (dark mode toggle, process death): reopen on the file that was on screen, not the intent's
        if (mRestoredPath.isNotEmpty() && mPath.isNotEmpty()) {
            mPath = mRestoredPath
            mRestoredPath = ""
        }

        if (mPath.isEmpty()) {
            toast(com.simplemobiletools.commons.R.string.unknown_error_occurred)
            finish()
            return
        }

        if (!trusted && mPath.isThisOrParentFolderHidden() && !config.shouldShowHidden) {
            toast(com.simplemobiletools.commons.R.string.unknown_error_occurred)
            finish()
            return
        }

        if (mPath.isPortrait() && getPortraitPath() == "") {
            val newIntent = Intent(this, ViewPagerActivity::class.java)
            newIntent.putExtras(intent!!.extras!!)
            if (trusted) {
                newIntent.putInternalNonce()
            }
            newIntent.putExtra(PORTRAIT_PATH, mPath)
            newIntent.putExtra(PATH, "${mPath.getParentPath().getParentPath()}/${mPath.getFilenameFromPath()}")

            startActivity(newIntent)
            finish()
            return
        }

        if (!getDoesFilePathExist(mPath) && getPortraitPath() == "") {
            finish()
            return
        }

        showSystemUI(true)

        val skipAuth = trusted && intent.getBooleanExtra(SKIP_AUTHENTICATION, false)
        if (skipAuth) {
            initContinue(trusted)
        } else {
            handleLockedFolderOpening(mPath.getParentPath()) { success ->
                if (success) {
                    initContinue(trusted)
                } else {
                    finish()
                }
            }
        }
    }

    private fun initContinue(trusted: Boolean = intent.isTrustedInternal()) {
        val isViewIntent = if (trusted) {
            intent.extras?.containsKey(IS_VIEW_INTENT) == true
        } else {
            intent.data != null || intent.action == Intent.ACTION_VIEW || intent.action == "android.provider.action.REVIEW" || intent.action == "com.android.camera.action.REVIEW"
        }

        if (isViewIntent) {
            if (isShowHiddenFlagNeeded()) {
                if (!config.isHiddenPasswordProtectionOn && !config.shouldShowHidden) {
                    mTemporarilyShowHiddenForView = true
                    config.temporarilyShowHidden = true
                }
            }

            config.isThirdPartyIntent = true
        }

        val isShowingFavorites = trusted && intent.getBooleanExtra(SHOW_FAVORITES, false)
        val isShowingRecycleBin = trusted && intent.getBooleanExtra(SHOW_RECYCLE_BIN, false)
        mDirectory = when {
            isShowingFavorites -> FAVORITES
            isShowingRecycleBin -> RECYCLE_BIN
            else -> mPath.getParentPath()
        }
        binding.mediumViewerToolbar.title = mPath.getFilenameFromPath()

        binding.viewPager.onGlobalLayout {
            if (!isDestroyed) {
                if (mMediaFiles.isNotEmpty()) {
                    gotMedia(mMediaFiles as ArrayList<ThumbnailItem>, refetchViewPagerPosition = true)
                    checkSlideshowOnEnter()
                }
            }
        }

        // show the selected image asap, while loading the rest in the background to allow swiping between them. Might be needed at third party intents
        if (mMediaFiles.isEmpty() && mPath.isNotEmpty() && mDirectory != FAVORITES) {
            val filename = mPath.getFilenameFromPath()
            val folder = mPath.getParentPath()
            val type = getTypeFromPath(mPath)
            val medium = Medium(null, filename, mPath, folder, 0, 0, 0, type, 0, false, 0L, 0L)
            mMediaFiles.add(medium)
            gotMedia(mMediaFiles as ArrayList<ThumbnailItem>, refetchViewPagerPosition = true)
        }

        refreshViewPager(true)
        binding.viewPager.offscreenPageLimit = 2
        binding.viewPager.post { viewerMotion.playEnter(ViewerTransition.takePending(mPath)) }

        if (config.hideSystemUI) {
            binding.viewPager.onGlobalLayout {
                Handler(Looper.getMainLooper()).postDelayed({
                    fragmentClicked()
                }, HIDE_SYSTEM_UI_DELAY)
            }
        }

        // never store a path an outside caller made up: only our own launches and paths MediaStore itself returned
        if ((trusted || mIsPathFromMediaStore) && intent.action == "com.android.camera.action.REVIEW") {
            ensureBackgroundThread {
                if (mediaDB.getMediaFromPath(mPath).isEmpty()) {
                    val filename = mPath.getFilenameFromPath()
                    val parent = mPath.getParentPath()
                    val type = getTypeFromPath(mPath)
                    val isFavorite = favoritesDB.isFavorite(mPath)
                    val duration = if (type == TYPE_VIDEOS) getDuration(mPath) ?: 0 else 0
                    val ts = System.currentTimeMillis()
                    val medium = Medium(null, filename, mPath, parent, ts, ts, File(mPath).length(), type, duration, isFavorite, 0, 0L)
                    mediaDB.insert(medium)
                }
            }
        }
    }

    private fun getTypeFromPath(path: String): Int {
        return when {
            path.isVideoFast() -> TYPE_VIDEOS
            path.isGif() -> TYPE_GIFS
            path.isSvg() -> TYPE_SVGS
            path.isRawFast() -> TYPE_RAWS
            path.isPortrait() -> TYPE_PORTRAITS
            else -> TYPE_IMAGES
        }
    }

    private fun initBottomActions() {
        initBottomActionButtons()
        initBottomActionsLayout()
    }

    private fun initFavorites() {
        ensureBackgroundThread {
            val favorites = getFavoritePaths()
            runOnUiThread {
                mFavoritePaths = favorites
                mFavoritesLoaded = true
                if (!isDestroyed) {
                    refreshMenuItems()
                }
            }
        }
    }

    private fun setupOrientation() {
        if (!mIsOrientationLocked) {
            if (config.screenRotation == ROTATE_BY_DEVICE_ROTATION) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
            } else if (config.screenRotation == ROTATE_BY_SYSTEM_SETTING) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    private fun updatePagerItems(media: MutableList<Medium>) {
        val pagerAdapter = MyPagerAdapter(this, supportFragmentManager, media)
        if (!isDestroyed) {
            pagerAdapter.shouldInitFragment = mPos < 5
            binding.viewPager.apply {
                // must remove the listener before changing adapter, otherwise it might cause `mPos` to be set to 0
                removeOnPageChangeListener(this@ViewPagerActivity)
                adapter = pagerAdapter
                pagerAdapter.shouldInitFragment = true
                addOnPageChangeListener(this@ViewPagerActivity)
                currentItem = mPos
            }
        }
    }

    private fun checkSlideshowOnEnter() {
        if (intent.isTrustedInternal() && intent.getBooleanExtra(SLIDESHOW_START_ON_ENTER, false)) {
            initSlideshow()
        }
    }

    private fun initSlideshow() {
        SlideshowDialog(this) {
            startSlideshow()
        }
    }

    private fun startSlideshow() {
        if (getMediaForSlideshow()) {
            binding.viewPager.onGlobalLayout {
                if (!isDestroyed) {
                    if (config.slideshowAnimation == SLIDESHOW_ANIMATION_FADE) {
                        binding.viewPager.setPageTransformer(false, FadePageTransformer())
                    }

                    hideSystemUI(true)
                    mSlideshowInterval = config.slideshowInterval
                    mSlideshowMoveBackwards = config.slideshowMoveBackwards
                    mIsSlideshowActive = true
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    scheduleSwipe()
                }
            }
        }
    }

    private fun goToNextMedium(forward: Boolean) {
        val oldPosition = binding.viewPager.currentItem
        val newPosition = if (forward) oldPosition + 1 else oldPosition - 1
        if (newPosition == -1 || newPosition > binding.viewPager.adapter!!.count - 1) {
            slideshowEnded(forward)
        } else {
            binding.viewPager.setCurrentItem(newPosition, false)
        }
    }

    private fun animatePagerTransition(forward: Boolean) {
        val oldPosition = binding.viewPager.currentItem
        val animator = ValueAnimator.ofInt(0, binding.viewPager.width)
        mSlideshowAnimator = animator
        animator.addListener(object : Animator.AnimatorListener {
            override fun onAnimationEnd(animation: Animator) {
                if (binding.viewPager.isFakeDragging) {
                    try {
                        binding.viewPager.endFakeDrag()
                    } catch (ignored: Exception) {
                        stopSlideshow()
                    }

                    if (binding.viewPager.currentItem == oldPosition) {
                        slideshowEnded(forward)
                    }
                }
            }

            override fun onAnimationCancel(animation: Animator) {
                if (binding.viewPager.isFakeDragging) {
                    try {
                        binding.viewPager.endFakeDrag()
                    } catch (e: Exception) {
                        e.logQuietly()
                    }
                }
            }

            override fun onAnimationStart(animation: Animator) {}

            override fun onAnimationRepeat(animation: Animator) {}
        })

        if (config.slideshowAnimation == SLIDESHOW_ANIMATION_SLIDE) {
            animator.interpolator = DecelerateInterpolator()
            animator.duration = SLIDESHOW_SLIDE_DURATION
        } else {
            animator.duration = SLIDESHOW_FADE_DURATION
        }

        animator.addUpdateListener(object : ValueAnimator.AnimatorUpdateListener {
            var oldDragPosition = 0
            override fun onAnimationUpdate(animation: ValueAnimator) {
                if (binding.viewPager?.isFakeDragging == true) {
                    val dragPosition = animation.animatedValue as Int
                    val dragOffset = dragPosition - oldDragPosition
                    oldDragPosition = dragPosition
                    try {
                        binding.viewPager.fakeDragBy(dragOffset * (if (forward) -1f else 1f))
                    } catch (e: Exception) {
                        stopSlideshow()
                    }
                }
            }
        })

        binding.viewPager.beginFakeDrag()
        animator.start()
    }

    private fun slideshowEnded(forward: Boolean) {
        if (config.loopSlideshow) {
            if (forward) {
                binding.viewPager.setCurrentItem(0, false)
            } else {
                binding.viewPager.setCurrentItem(binding.viewPager.adapter!!.count - 1, false)
            }
        } else {
            stopSlideshow()
            toast(R.string.slideshow_ended)
        }
    }

    private fun stopSlideshow() {
        if (mIsSlideshowActive) {
            binding.viewPager.setPageTransformer(false, DefaultPageTransformer())
            mIsSlideshowActive = false
            showSystemUI(true)
            mSlideshowHandler.removeCallbacksAndMessages(null)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

            // the pager still holds the filtered/shuffled slideshow list, put the full list back on the same file,
            // else mPos indexes the wrong list and delete/share/favorite hit another file
            mPath = getCurrentPath()
            mAreSlideShowMediaVisible = false
            if (binding.viewPager.isFakeDragging) {
                try {
                    binding.viewPager.endFakeDrag()
                } catch (e: Exception) {
                    e.logQuietly()
                }
            }
            if (mMediaFiles.isNotEmpty() && !isDestroyed) {
                mPos = getPositionInList(mMediaFiles)
                updatePagerItems(mMediaFiles)
            }
        }
    }

    private fun scheduleSwipe() {
        mSlideshowHandler.removeCallbacksAndMessages(null)
        if (mIsSlideshowActive) {
            val medium = getCurrentMedium() ?: return
            if (medium.isImage() || medium.isGIF() || medium.isPortrait()) {
                mSlideshowHandler.postDelayed({
                    if (mIsSlideshowActive && !isDestroyed) {
                        swipeToNextMedium()
                    }
                }, mSlideshowInterval * 1000L)
            } else {
                (getCurrentFragment() as? VideoFragment)?.playVideo()
            }
        }
    }

    private fun swipeToNextMedium() {
        if (config.slideshowAnimation == SLIDESHOW_ANIMATION_NONE) {
            goToNextMedium(!mSlideshowMoveBackwards)
        } else {
            animatePagerTransition(!mSlideshowMoveBackwards)
        }
    }

    private fun getMediaForSlideshow(): Boolean {
        mSlideshowMedia = mMediaFiles.filter {
            it.isImage() || it.isPortrait() || (config.slideshowIncludeVideos && it.isVideo() || (config.slideshowIncludeGIFs && it.isGIF()))
        }.toMutableList()

        if (config.slideshowRandomOrder) {
            mSlideshowMedia.shuffle()
            mPos = 0
        } else {
            mPath = getCurrentPath()
            mPos = getPositionInList(mSlideshowMedia)
        }

        return if (mSlideshowMedia.isEmpty()) {
            toast(R.string.no_media_for_slideshow)
            false
        } else {
            updatePagerItems(mSlideshowMedia)
            mAreSlideShowMediaVisible = true
            true
        }
    }

    private fun moveFileTo() {
        handleDeletePasswordProtection {
            checkMediaManagementAndCopy(false)
        }
    }

    private fun checkMediaManagementAndCopy(isCopyOperation: Boolean) {
        handleMediaManagementPrompt {
            copyMoveTo(isCopyOperation)
        }
    }

    private fun copyMoveTo(isCopyOperation: Boolean) {
        val currPath = getCurrentPath()
        if (!isCopyOperation && currPath.startsWith(recycleBinPath)) {
            toast(com.simplemobiletools.commons.R.string.moving_recycle_bin_items_disabled, Toast.LENGTH_LONG)
            return
        }

        val fileDirItems = arrayListOf(FileDirItem(currPath, currPath.getFilenameFromPath()))
        tryCopyMoveFilesTo(fileDirItems, isCopyOperation) {
            val newPath = "$it/${currPath.getFilenameFromPath()}"
            rescanPaths(arrayListOf(newPath)) {
                fixDateTaken(arrayListOf(newPath), false)
            }

            config.tempFolderPath = ""
            if (!isCopyOperation) {
                refreshViewPager()
                updateFavoritePaths(fileDirItems, it)
            }
        }
    }

    private fun toggleFileVisibility(hide: Boolean, callback: (() -> Unit)? = null) {
        if (mIsTogglingVisibility) {
            return
        }
        mIsTogglingVisibility = true
        val started = toggleFileVisibility(getCurrentPath(), hide) {
            val newFileName = it.getFilenameFromPath()
            binding.mediumViewerToolbar.title = newFileName

            getCurrentMedium()!!.apply {
                name = newFileName
                path = it
                getCurrentMedia()[mPos] = this
            }

            refreshMenuItems()
            mIsTogglingVisibility = false
            callback?.invoke()
        }
        if (!started) {
            mIsTogglingVisibility = false
        }
    }

    private fun rotateImage(degrees: Int) {
        val currentPath = getCurrentPath()
        if (needsStupidWritePermissions(currentPath)) {
            handleSAFDialog(currentPath) {
                if (it) {
                    rotateBy(degrees)
                }
            }
        } else {
            rotateBy(degrees)
        }
    }

    private fun rotateBy(degrees: Int) {
        getCurrentPhotoFragment()?.rotateImageViewBy(degrees)
        refreshMenuItems()
    }

    private fun toggleOrientation(orientation: Int) {
        requestedOrientation = orientation
        mIsOrientationLocked = orientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        refreshMenuItems()
    }

    private fun getChangeOrientationIcon(): Int {
        return if (mIsOrientationLocked) {
            if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) {
                com.simplemobiletools.commons.R.drawable.ic_orientation_portrait_vector
            } else {
                com.simplemobiletools.commons.R.drawable.ic_orientation_landscape_vector
            }
        } else {
            com.simplemobiletools.commons.R.drawable.ic_orientation_auto_vector
        }
    }

    private fun saveImageAs() {
        val currPath = getCurrentPath()
        SaveAsDialog(this, currPath, false) {
            val newPath = it
            handleSAFDialog(it) {
                if (!it) {
                    return@handleSAFDialog
                }

                toast(com.simplemobiletools.commons.R.string.saving)
                ensureBackgroundThread {
                    val photoFragment = getCurrentPhotoFragment() ?: return@ensureBackgroundThread
                    saveRotatedImageToFile(currPath, newPath, photoFragment.mCurrentRotationDegrees, true) {
                        toast(com.simplemobiletools.commons.R.string.file_saved)
                        getCurrentPhotoFragment()?.mCurrentRotationDegrees = 0
                        refreshMenuItems()
                    }
                }
            }
        }
    }

    private fun createShortcut() {
        if (!isOreoPlus()) {
            return
        }

        val manager = getSystemService(ShortcutManager::class.java)
        if (manager.isRequestPinShortcutSupported) {
            val medium = getCurrentMedium() ?: return
            val path = medium.path
            val drawable = resources.getDrawable(R.drawable.shortcut_image).mutate()
            getShortcutImage(path, drawable) {
                val intent = Intent(this, ViewPagerActivity::class.java).apply {
                    putExtra(PATH, path)
                    putExtra(SHOW_ALL, config.showAll)
                    putExtra(SHOW_FAVORITES, path == FAVORITES)
                    putExtra(SHOW_RECYCLE_BIN, path == RECYCLE_BIN)
                    action = Intent.ACTION_VIEW
                    flags = flags or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                }

                val shortcut = ShortcutInfo.Builder(this, path)
                    .setShortLabel(medium.name)
                    .setIcon(Icon.createWithBitmap(drawable.convertToBitmap()))
                    .setIntent(intent)
                    .build()

                manager.requestPinShortcut(shortcut, null)
            }
        }
    }

    override fun finish() {
        if (!mExitBypass && ::viewerMotion.isInitialized && viewerMotion.interceptFinish {
                mExitBypass = true
                finish()
            }
        ) {
            return
        }
        if (::viewerMotion.isInitialized && viewerMotion.isExiting) {
            mExitBypass = true
        }
        val path = try {
            getCurrentPath()
        } catch (_: Exception) {
            ""
        }
        if (path.isNotEmpty()) {
            setResult(Activity.RESULT_OK, Intent().putExtra(PATH, path))
        }
        super.finish()
        if (mExitBypass) {
            overridePendingTransition(0, 0)
        }
    }

    override fun onViewerTouch(event: MotionEvent): Boolean {
        if (mIsSlideshowActive) return false
        return if (::viewerMotion.isInitialized) viewerMotion.onTouch(event) else false
    }

    private fun getCurrentPhotoFragment() = getCurrentFragment() as? PhotoFragment

    private fun getPortraitPath() = intent.getStringExtra(PORTRAIT_PATH) ?: ""

    private fun isShowHiddenFlagNeeded(): Boolean {
        val file = File(mPath)
        if (file.isHidden) {
            return true
        }

        var parent = file.parentFile ?: return false
        while (true) {
            if (parent.isHidden || parent.list()?.any { it.startsWith(NOMEDIA) } == true) {
                return true
            }

            if (parent.absolutePath == "/") {
                break
            }
            parent = parent.parentFile ?: return false
        }

        return false
    }

    private fun getCurrentFragment() = (binding.viewPager.adapter as? MyPagerAdapter)?.getCurrentFragment(binding.viewPager.currentItem)

    private fun showProperties() {
        if (getCurrentMedium() != null) {
            PropertiesDialog(this, getCurrentPath(), false)
        }
    }

    private fun initBottomActionsLayout() {
        binding.bottomActions.root.layoutParams.height = resources.getDimension(R.dimen.bottom_actions_height).toInt() + navigationBarHeight
        if (config.bottomActions) {
            binding.bottomActions.root.beVisible()
        } else {
            binding.bottomActions.root.beGone()
        }

        if (!portrait && navigationBarOnSide && navigationBarWidth > 0) {
            binding.mediumViewerToolbar.setPadding(0, 0, navigationBarWidth, 0)
        } else {
            binding.mediumViewerToolbar.setPadding(0, 0, 0, 0)
        }
    }

    private fun initBottomActionButtons() {
        binding.bottomActions.bottomFavorite.setOnLongClickListener { toast(R.string.toggle_favorite); true }
        binding.bottomActions.bottomFavorite.setOnClickListener {
            toggleFavorite()
        }

        binding.bottomActions.bottomEdit.setOnLongClickListener { toast(R.string.edit); true }
        binding.bottomActions.bottomEdit.setOnClickListener {
            openEditor(getCurrentPath())
        }

        binding.bottomActions.bottomShare.setOnLongClickListener { toast(com.simplemobiletools.commons.R.string.share); true }
        binding.bottomActions.bottomShare.setOnClickListener {
            shareMediumPath(getCurrentPath())
        }

        binding.bottomActions.bottomDelete.setOnLongClickListener { toast(com.simplemobiletools.commons.R.string.delete); true }
        binding.bottomActions.bottomDelete.setOnClickListener {
            checkDeleteConfirmation()
        }

        binding.bottomActions.bottomRotate.setOnLongClickListener { toast(R.string.rotate); true }
        binding.bottomActions.bottomRotate.setOnClickListener {
            rotateImage(90)
        }

        binding.bottomActions.bottomProperties.applyColorFilter(Color.WHITE)
        binding.bottomActions.bottomProperties.setOnLongClickListener { toast(com.simplemobiletools.commons.R.string.properties); true }
        binding.bottomActions.bottomProperties.setOnClickListener {
            showProperties()
        }

        binding.bottomActions.bottomChangeOrientation.setOnLongClickListener { toast(R.string.change_orientation); true }
        binding.bottomActions.bottomChangeOrientation.setOnClickListener {
            requestedOrientation = when (requestedOrientation) {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            mIsOrientationLocked = requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            updateBottomActionIcons(getCurrentMedium())
        }

        binding.bottomActions.bottomSlideshow.setOnLongClickListener { toast(R.string.slideshow); true }
        binding.bottomActions.bottomSlideshow.setOnClickListener {
            initSlideshow()
        }

        binding.bottomActions.bottomShowOnMap.setOnLongClickListener { toast(R.string.show_on_map); true }
        binding.bottomActions.bottomShowOnMap.setOnClickListener {
            showFileOnMap(getCurrentPath())
        }

        binding.bottomActions.bottomToggleFileVisibility.setOnLongClickListener {
            toast(if (getCurrentMedium()?.isHidden() == true) com.simplemobiletools.commons.R.string.unhide else com.simplemobiletools.commons.R.string.hide); true
        }

        binding.bottomActions.bottomToggleFileVisibility.setOnClickListener {
            if (mIsTogglingVisibility) {
                return@setOnClickListener
            }
            val currentMedium = getCurrentMedium()
            currentMedium?.apply {
                toggleFileVisibility(!isHidden()) {
                    updateBottomActionIcons(currentMedium)
                }
            }
        }

        binding.bottomActions.bottomRename.setOnLongClickListener { toast(com.simplemobiletools.commons.R.string.rename); true }
        binding.bottomActions.bottomRename.setOnClickListener {
            checkMediaManagementAndRename()
        }

        binding.bottomActions.bottomSetAs.setOnLongClickListener { toast(com.simplemobiletools.commons.R.string.set_as); true }
        binding.bottomActions.bottomSetAs.setOnClickListener {
            setAs(getCurrentPath())
        }

        binding.bottomActions.bottomCopy.setOnLongClickListener { toast(com.simplemobiletools.commons.R.string.copy); true }
        binding.bottomActions.bottomCopy.setOnClickListener {
            checkMediaManagementAndCopy(true)
        }

        binding.bottomActions.bottomMove.setOnLongClickListener { toast(com.simplemobiletools.commons.R.string.move); true }
        binding.bottomActions.bottomMove.setOnClickListener {
            moveFileTo()
        }

        binding.bottomActions.bottomResize.setOnLongClickListener { toast(com.simplemobiletools.commons.R.string.resize); true }
        binding.bottomActions.bottomResize.setOnClickListener {
            resizeImage()
        }
        syncMoreSheet()
    }

    // Visibility comes from config and the current medium only. Secondary actions stay gone and are listed in the More sheet.
    private fun syncMoreSheet() {
        if (!::actionSheet.isInitialized) return
        val medium = getCurrentMedium()
        val visibleBottomActions = if (config.bottomActions) config.visibleBottomActions else 0
        fun enabled(action: Int) = visibleBottomActions and action != 0
        val isImage = medium?.isImage() == true
        binding.bottomActions.bottomFavorite.beVisibleIf(enabled(BOTTOM_ACTION_TOGGLE_FAVORITE) && medium?.getIsInRecycleBin() == false)
        binding.bottomActions.bottomEdit.beVisibleIf(enabled(BOTTOM_ACTION_EDIT) && medium?.isSVG() == false)
        binding.bottomActions.bottomShare.beVisibleIf(enabled(BOTTOM_ACTION_SHARE))
        binding.bottomActions.bottomDelete.beVisibleIf(enabled(BOTTOM_ACTION_DELETE))
        val secondary = listOf<Pair<View, Boolean>>(
            binding.bottomActions.bottomRotate to (enabled(BOTTOM_ACTION_ROTATE) && isImage),
            binding.bottomActions.bottomProperties to enabled(BOTTOM_ACTION_PROPERTIES),
            binding.bottomActions.bottomChangeOrientation to enabled(BOTTOM_ACTION_CHANGE_ORIENTATION),
            binding.bottomActions.bottomSlideshow to enabled(BOTTOM_ACTION_SLIDESHOW),
            binding.bottomActions.bottomShowOnMap to enabled(BOTTOM_ACTION_SHOW_ON_MAP),
            binding.bottomActions.bottomToggleFileVisibility to enabled(BOTTOM_ACTION_TOGGLE_VISIBILITY),
            binding.bottomActions.bottomRename to (enabled(BOTTOM_ACTION_RENAME) && medium?.getIsInRecycleBin() == false),
            binding.bottomActions.bottomSetAs to enabled(BOTTOM_ACTION_SET_AS),
            binding.bottomActions.bottomCopy to enabled(BOTTOM_ACTION_COPY),
            binding.bottomActions.bottomMove to enabled(BOTTOM_ACTION_MOVE),
            binding.bottomActions.bottomResize to (enabled(BOTTOM_ACTION_RESIZE) && isImage),
        )
        secondary.forEach { it.first.beGone() }
        actionSheet.bind(secondary.filter { it.second }.map { it.first })
    }

    private fun updateBottomActionIcons(medium: Medium?) {
        if (medium == null) {
            return
        }

        val favoriteIcon =
            if (medium.isFavorite) com.simplemobiletools.commons.R.drawable.ic_star_vector else com.simplemobiletools.commons.R.drawable.ic_star_outline_vector
        binding.bottomActions.bottomFavorite.setImageResource(favoriteIcon)
        // TalkBack: say what a tap does now, like the grid star. The More sheet shows the same text.
        binding.bottomActions.bottomFavorite.contentDescription = getString(
            if (medium.isFavorite) com.simplemobiletools.commons.R.string.remove_from_favorites else com.simplemobiletools.commons.R.string.add_to_favorites
        )

        val hideIcon =
            if (medium.isHidden()) com.simplemobiletools.commons.R.drawable.ic_unhide_vector else com.simplemobiletools.commons.R.drawable.ic_hide_vector
        binding.bottomActions.bottomToggleFileVisibility.setImageResource(hideIcon)
        binding.bottomActions.bottomToggleFileVisibility.contentDescription = getString(
            if (medium.isHidden()) com.simplemobiletools.commons.R.string.unhide else com.simplemobiletools.commons.R.string.hide
        )

        binding.bottomActions.bottomChangeOrientation.setImageResource(getChangeOrientationIcon())
        syncMoreSheet()
    }

    private fun toggleFavorite() {
        val medium = getCurrentMedium() ?: return
        medium.isFavorite = !medium.isFavorite
        val isFavorite = medium.isFavorite
        if (isFavorite) {
            if (!mFavoritePaths.contains(medium.path)) mFavoritePaths.add(medium.path)
        } else {
            mFavoritePaths.remove(medium.path)
        }
        ensureBackgroundThread {
            updateFavorite(medium.path, isFavorite)

            runOnUiThread {
                binding.bottomActions.bottomFavorite.let { star ->
                    FluidMotion.confirmHaptic(star)
                    updateBottomActionIcons(medium)
                }
                refreshMenuItems()
            }
        }
    }

    private fun addTagToCurrent() {
        val path = getCurrentPath()
        if (path.isEmpty()) {
            return
        }
        ensureBackgroundThread {
            val existing = try {
                tagsForPath(path)
            } catch (_: Exception) {
                emptyList()
            }
            runOnUiThread {
                tomato.gallery.dialogs.AddTagDialog(
                    this,
                    existing,
                    onRemove = { tag ->
                        ensureBackgroundThread {
                            val removed = deleteMediaTag(path, tag)
                            runOnUiThread {
                                toast(if (removed) R.string.tag_removed else com.simplemobiletools.commons.R.string.unknown_error_occurred)
                            }
                        }
                    }
                ) { tag ->
                    ensureBackgroundThread {
                        val saved = saveMediaTag(path, tag)
                        runOnUiThread {
                            toast(if (saved) R.string.tag_added else com.simplemobiletools.commons.R.string.unknown_error_occurred)
                        }
                    }
                }
            }
        }
    }

    private fun trimCurrentVideo() {
        val path = getCurrentPath()
        if (path.isEmpty()) {
            return
        }
        startActivity(Intent(this, TrimVideoActivity::class.java).putExtra(PATH, path))
    }

    private fun saveCurrentVideoFrame() {
        val fragment = getCurrentFragment() as? tomato.gallery.fragments.VideoFragment
        val bitmap = fragment?.captureFrame()
        if (bitmap == null) {
            toast(R.string.frame_save_failed)
            return
        }
        ensureBackgroundThread {
            val saved = MediaFileWriter.saveJpegNextTo(this, getCurrentPath(), "frame", bitmap)
            runOnUiThread {
                toast(if (saved != null) R.string.frame_saved else R.string.frame_save_failed)
            }
        }
    }

    private fun printFile() {
        sendPrintIntent(getCurrentPath())
    }

    private fun sendPrintIntent(path: String) {
        val printHelper = PrintHelper(this)
        printHelper.scaleMode = PrintHelper.SCALE_MODE_FIT
        printHelper.orientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

        try {
            val resolution = path.getImageResolution(this)
            if (resolution == null) {
                toast(com.simplemobiletools.commons.R.string.unknown_error_occurred)
                return
            }

            var requestedWidth = resolution.x
            var requestedHeight = resolution.y

            if (requestedWidth >= MAX_PRINT_SIDE_SIZE) {
                requestedHeight = (requestedHeight / (requestedWidth / MAX_PRINT_SIDE_SIZE.toFloat())).toInt()
                requestedWidth = MAX_PRINT_SIDE_SIZE
            } else if (requestedHeight >= MAX_PRINT_SIDE_SIZE) {
                requestedWidth = (requestedWidth / (requestedHeight / MAX_PRINT_SIDE_SIZE.toFloat())).toInt()
                requestedHeight = MAX_PRINT_SIDE_SIZE
            }

            val options = RequestOptions()
                .skipMemoryCache(true)
                .diskCacheStrategy(DiskCacheStrategy.NONE)

            Glide.with(this)
                .asBitmap()
                .load(path)
                .apply(options)
                .listener(object : RequestListener<Bitmap> {
                    override fun onLoadFailed(e: GlideException?, model: Any?, target: Target<Bitmap>, isFirstResource: Boolean): Boolean {
                        showErrorToast(e?.localizedMessage ?: "")
                        return false
                    }

                    override fun onResourceReady(
                        bitmap: Bitmap,
                        model: Any,
                        target: Target<Bitmap>,
                        dataSource: DataSource,
                        isFirstResource: Boolean
                    ): Boolean {
                        printHelper.printBitmap(path.getFilenameFromPath(), bitmap)
                        return false
                    }
                }).submit(requestedWidth, requestedHeight)
        } catch (e: Exception) {
            e.logQuietly()
        }
    }

    private fun restoreFile() {
        showRestoreConfirmationDialog(1) {
            restoreRecycleBinPath(getCurrentPath()) {
                refreshViewPager()
            }
        }
    }

    private fun copyImageToClipboard() {
        val clipboard = getSystemService(android.content.ClipboardManager::class.java)
        val imagePath = getCurrentMedium()?.path ?: return
        val uri = getFinalUriFromPath(imagePath, BuildConfig.APPLICATION_ID) ?: return
        val clip = android.content.ClipData.newUri(contentResolver, "Image", uri)
        clipboard.setPrimaryClip(clip)
        toast(R.string.copied_to_clipboard)
    }

    private fun copyTextFromPhoto() {
        if (copyTextInProgress) {
            return
        }
        val path = getCurrentPath()
        if (path.isEmpty()) {
            return
        }
        val medium = getCurrentMedium() ?: return
        if (!medium.isImage()) {
            return
        }

        copyTextInProgress = true
        val binding = DialogCopyTextProgressBinding.inflate(layoutInflater)
        var cancelOcr: (() -> Unit)? = null
        getAlertDialogBuilder()
            // Back cancels, instead of a stuck dialog until the 60 s timeout
            .setCancelable(true)
            .setOnCancelListener {
                cancelOcr?.invoke()
                copyTextInProgress = false
            }
            .apply {
                setupDialogStuff(binding.root, this, R.string.copy_text, cancelOnTouchOutside = false) { progressDialog ->
                    cancelOcr = OcrService.recognize(applicationContext, path) { outcome ->
                        copyTextInProgress = false
                        if (isFinishing || isDestroyed) {
                            return@recognize
                        }
                        progressDialog.dismiss()
                        when (outcome) {
                            is PhotoOcrResult.Text -> CopyTextDialog(this@ViewPagerActivity, outcome.text)
                            PhotoOcrResult.Empty -> toast(R.string.no_text_found)
                            PhotoOcrResult.Failed -> toast(R.string.copy_text_failed)
                        }
                    }
                }
            }
    }

    private fun resizeImage() {
        val oldPath = getCurrentPath()
        launchResizeImageDialog(oldPath)
    }

    private fun optimizeJpeg() {
        val path = getCurrentPath()
        if (path.isEmpty() || !JpegOptim.isSupported(path)) {
            return
        }
        handleMediaManagementPrompt {
            OptimizeJpegsDialog(this, listOf(path)) {}
        }
    }

    private fun saveMotionPhotoVideo() {
        val path = getCurrentPath()
        if (path.isEmpty()) {
            return
        }
        ensureBackgroundThread {
            val uri = MotionPhotoHelper.saveVideoToGallery(this, MotionPhotoHelper.pathToUri(path), path.getFilenameFromPath())
            runOnUiThread {
                if (uri != null) {
                    toast(R.string.motion_photo_saved)
                } else {
                    toast(R.string.motion_photo_save_failed)
                }
            }
        }
    }

    private fun stripMetadata(gpsOnly: Boolean) {
        val path = getCurrentPath()
        if (path.isEmpty()) {
            return
        }
        val message = if (gpsOnly) R.string.remove_location_confirmation else R.string.remove_metadata_confirmation
        ConfirmationDialog(this, "", message, com.simplemobiletools.commons.R.string.yes, com.simplemobiletools.commons.R.string.no) {
            handleMediaManagementPrompt {
                ensureBackgroundThread {
                    val ok = if (gpsOnly) MetadataStripper.stripGps(this, path) else MetadataStripper.stripAll(this, path)
                    runOnUiThread {
                        toast(if (ok) R.string.metadata_removed else R.string.metadata_remove_failed)
                    }
                }
            }
        }
    }

    private fun checkDeleteConfirmation() {
        if (getCurrentMedium() == null) {
            return
        }

        handleMediaManagementPrompt {
            if (config.isDeletePasswordProtectionOn) {
                handleDeletePasswordProtection {
                    deleteConfirmed(config.tempSkipRecycleBin)
                }
            } else if (config.tempSkipDeleteConfirmation || config.skipDeleteConfirmation) {
                deleteConfirmed(config.tempSkipRecycleBin)
            } else if (canUndoRecycleBinMove(getCurrentMedium()!!.getIsInRecycleBin()) && mMediaFiles.size > 1) {
                // Undo instead of a dialog; the last item closes the viewer and the Undo with it, so that still asks
                deleteConfirmed(false)
            } else {
                askConfirmDelete()
            }
        }
    }

    private fun askConfirmDelete() {
        val fileDirItem = getCurrentMedium()?.toFileDirItem() ?: return
        val size = fileDirItem.getProperSize(this, countHidden = true).formatSize()
        val filename = "\"${getCurrentPath().getFilenameFromPath()}\""
        val filenameAndSize = "$filename ($size)"
        val isInRecycleBin = getCurrentMedium()!!.getIsInRecycleBin()

        val baseString = if (config.useRecycleBin && !config.tempSkipRecycleBin && !isInRecycleBin) {
            com.simplemobiletools.commons.R.string.move_to_recycle_bin_confirmation
        } else {
            com.simplemobiletools.commons.R.string.deletion_confirmation
        }

        val message = String.format(resources.getString(baseString), filenameAndSize)
        val showSkipRecycleBinOption = config.useRecycleBin && !isInRecycleBin

        DeleteWithRememberDialog(this, message, showSkipRecycleBinOption) { remember, skipRecycleBin ->
            config.tempSkipDeleteConfirmation = remember

            if (remember) {
                config.tempSkipRecycleBin = skipRecycleBin
            }

            deleteConfirmed(skipRecycleBin)
        }
    }

    private fun deleteConfirmed(skipRecycleBin: Boolean) {
        val currentMedium = getCurrentMedium()
        val path = currentMedium?.path ?: return
        if (getIsPathDirectory(path) || !path.isGalleryMediaFile()) {
            return
        }

        val fileDirItem = currentMedium.toFileDirItem()
        if (shouldUseSystemTrash() && !skipRecycleBin && !getCurrentMedium()!!.getIsInRecycleBin()) {
            checkManageMediaOrHandleSAFDialogSdk30(fileDirItem.path) {
                if (!it) {
                    return@checkManageMediaOrHandleSAFDialogSdk30
                }
                trashPathsWithSystem(arrayListOf(path)) { ok ->
                    if (ok) {
                        mIgnoredPaths.add(fileDirItem.path)
                        val media = mMediaFiles.filter { !mIgnoredPaths.contains(it.path) } as ArrayList<Medium>
                        runOnUiThread {
                            if (media.isNotEmpty()) {
                                refreshUI(media, false)
                            } else {
                                finish()
                            }
                        }
                    } else {
                        toast(com.simplemobiletools.commons.R.string.unknown_error_occurred)
                    }
                }
            }
            return
        }

        if (config.useRecycleBin && !skipRecycleBin && !getCurrentMedium()!!.getIsInRecycleBin()) {
            checkManageMediaOrHandleSAFDialogSdk30(fileDirItem.path) {
                if (!it) {
                    return@checkManageMediaOrHandleSAFDialogSdk30
                }

                val position = mMediaFiles.indexOfFirst { it.path == path }
                mIgnoredPaths.add(fileDirItem.path)
                val media = mMediaFiles.filter { !mIgnoredPaths.contains(it.path) } as ArrayList<Medium>
                if (media.isNotEmpty()) {
                    runOnUiThread {
                        refreshUI(media, false)
                    }
                }

                if (media.size == 1) {
                    onPageSelected(0)
                }

                val binPaths = ArrayList<String>()
                movePathsInRecycleBin(arrayListOf(path), binPaths) {
                    if (it) {
                        tryDeleteFileDirItem(fileDirItem, false, false) {
                            settleRecycleBinMove(arrayListOf(path), binPaths) { undoable ->
                                runOnUiThread {
                                    mIgnoredPaths.remove(fileDirItem.path)
                                    if (undoable.isEmpty()) {
                                        // the original is still there, its bin copy was rolled back: show it again
                                        showUndeletedMedium(currentMedium, position)
                                    } else if (media.isEmpty()) {
                                        deleteDirectoryIfEmpty()
                                        finish()
                                    } else {
                                        // in fullscreen the bar is slid off screen, an anchor there would push the Snackbar off too
                                        val anchor = if (mIsFullScreen) null else binding.bottomActions.root
                                        showRecycleBinUndo(undoable, anchor) {
                                            mPath = path
                                            refreshViewPager(refetchPosition = true)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        showUndeletedMedium(currentMedium, position)
                    }
                }
            }
        } else {
            handleDeletion(currentMedium, fileDirItem)
        }
    }

    // A delete failed after the pager already dropped the item. Put it back by hand: a refetch is skipped with random sorting.
    private fun showUndeletedMedium(medium: Medium, position: Int) {
        runOnUiThread {
            if (isFinishing || isDestroyed) {
                return@runOnUiThread
            }

            toast(com.simplemobiletools.commons.R.string.unknown_error_occurred)
            mIgnoredPaths.remove(medium.path)
            val media = ArrayList(mMediaFiles)
            if (media.none { it.path == medium.path }) {
                media.add(position.coerceIn(0, media.size), medium)
            }
            mPath = medium.path
            refreshUI(media, true)
        }
    }

    private fun handleDeletion(medium: Medium, fileDirItem: FileDirItem) {
        checkManageMediaOrHandleSAFDialogSdk30(fileDirItem.path) {
            if (!it) {
                return@checkManageMediaOrHandleSAFDialogSdk30
            }

            val position = mMediaFiles.indexOfFirst { it.path == medium.path }
            mIgnoredPaths.add(fileDirItem.path)
            val media = mMediaFiles.filter { !mIgnoredPaths.contains(it.path) } as ArrayList<Medium>
            if (media.isNotEmpty()) {
                runOnUiThread {
                    refreshUI(media, false)
                }
            }

            if (media.size == 1) {
                onPageSelected(0)
            }

            tryDeleteFileDirItem(fileDirItem, false, true) { success ->
                if (!success) {
                    showUndeletedMedium(medium, position)
                    return@tryDeleteFileDirItem
                }

                mIgnoredPaths.remove(fileDirItem.path)
                if (media.isEmpty()) {
                    deleteDirectoryIfEmpty()
                    finish()
                }
            }
        }
    }

    private fun isDirEmpty(media: ArrayList<Medium>): Boolean {
        if (media.isNotEmpty()) {
            return false
        }
        if (mMediaFiles.isNotEmpty() && mPath.isNotEmpty() && getDoesFilePathExist(mPath)) {
            return false
        }
        deleteDirectoryIfEmpty()
        finish()
        return true
    }

    private fun checkMediaManagementAndRename() {
        handleMediaManagementPrompt {
            renameFile()
        }
    }

    private fun renameFile() {
        val oldPath = getCurrentPath()

        val isSDOrOtgRootFolder = isAStorageRootFolder(oldPath.getParentPath()) && !oldPath.startsWith(internalStoragePath)
        if (isRPlus() && isSDOrOtgRootFolder && !isExternalStorageManager()) {
            toast(com.simplemobiletools.commons.R.string.rename_in_sd_card_system_restriction, Toast.LENGTH_LONG)
            return
        }

        RenameItemDialog(this, oldPath) {
            getCurrentMedia().getOrNull(mPos)?.apply {
                path = it
                name = it.getFilenameFromPath()
            }

            ensureBackgroundThread {
                updateDBMediaPath(oldPath, it)
            }
            updateActionbarTitle()
        }
    }

    private fun refreshViewPager(refetchPosition: Boolean = false) {
        val isRandomSorting = config.getFolderSorting(mDirectory) and SORT_BY_RANDOM != 0
        if (!isRandomSorting || isExternalIntent()) {
            GetMediaAsynctask(applicationContext, mDirectory, isPickImage = false, isPickVideo = false, showAll = mShowAll, deliverEmptyOnFailure = false) {
                gotMedia(it, refetchViewPagerPosition = refetchPosition)
            }.execute()
        }
    }

    private fun gotMedia(thumbnailItems: ArrayList<ThumbnailItem>, ignorePlayingVideos: Boolean = false, refetchViewPagerPosition: Boolean = false) {
        val media = thumbnailItems.asSequence().filter {
            it is Medium && !mIgnoredPaths.contains(it.path)
        }.map { it as Medium }.toMutableList() as ArrayList<Medium>

        if (isDirEmpty(media) || media.hashCode() == mPrevHashcode) {
            return
        }

        val isPlaying = (getCurrentFragment() as? VideoFragment)?.mIsPlaying == true
        if (!ignorePlayingVideos && isPlaying && !isExternalIntent()) {
            return
        }

        refreshUI(media, refetchViewPagerPosition)
    }

    private fun refreshUI(media: ArrayList<Medium>, refetchViewPagerPosition: Boolean) {
        mPrevHashcode = media.hashCode()
        mMediaFiles = media

        if (refetchViewPagerPosition || mPos == -1) {
            mPos = getPositionInList(media)
        }

        updateActionbarTitle()
        updatePagerItems(mMediaFiles.toMutableList())

        refreshMenuItems()
        checkOrientation()
        initBottomActions()
    }

    private fun getPositionInList(items: MutableList<Medium>): Int {
        mPos = 0
        for ((i, medium) in items.withIndex()) {
            val portraitPath = getPortraitPath()
            if (portraitPath != "") {
                val portraitPaths = File(portraitPath).parentFile?.list()
                if (portraitPaths != null) {
                    for (path in portraitPaths) {
                        if (medium.name == path) {
                            return i
                        }
                    }
                }
            } else if (medium.path.equals(mPath, true)) {
                return i
            }
        }
        return mPos
    }

    private fun deleteDirectoryIfEmpty() {
        if (config.deleteEmptyFolders) {
            val fileDirItem = FileDirItem(mDirectory, mDirectory.getFilenameFromPath(), File(mDirectory).isDirectory)
            if (!fileDirItem.isDownloadsFolder() && fileDirItem.isDirectory) {
                ensureBackgroundThread {
                    if (fileDirItem.getProperFileCount(this, true) == 0) {
                        tryDeleteFileDirItem(fileDirItem, true, true)
                        scanPathRecursively(mDirectory)
                    }
                }
            }
        }
    }

    @SuppressLint("SourceLockedOrientationActivity")
    private fun checkOrientation() {
        if (!mIsOrientationLocked && config.screenRotation == ROTATE_BY_ASPECT_RATIO) {
            // EXIF + bounds decode per page settle: keep it off the main thread
            val pathToLoad = getCurrentPath()
            ensureBackgroundThread {
                var flipSides = false
                try {
                    val exif = ExifInterface(pathToLoad)
                    val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, -1)
                    flipSides = orientation == ExifInterface.ORIENTATION_ROTATE_90 || orientation == ExifInterface.ORIENTATION_ROTATE_270
                } catch (e: Exception) {
                    e.logQuietly()
                }
                val resolution = applicationContext.getResolution(pathToLoad) ?: return@ensureBackgroundThread
                val width = if (flipSides) resolution.y else resolution.x
                val height = if (flipSides) resolution.x else resolution.y
                runOnUiThread {
                    if (isDestroyed || mIsOrientationLocked || getCurrentPath() != pathToLoad) {
                        return@runOnUiThread
                    }
                    if (width > height) {
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    } else if (width < height) {
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    }
                }
            }
        }
    }

    override fun fragmentClicked() {
        mIsFullScreen = !mIsFullScreen
        checkSystemUI()
        fullscreenToggled()
    }

    override fun videoEnded(): Boolean {
        if (mIsSlideshowActive) {
            swipeToNextMedium()
        }
        return mIsSlideshowActive
    }

    override fun isSlideShowActive() = mIsSlideshowActive

    override fun isFullscreen() = mIsFullScreen

    override fun interruptSlideshowDrag() {
        if (!binding.viewPager.isFakeDragging) return
        mSlideshowAnimator?.cancel()
        if (binding.viewPager.isFakeDragging) {
            try {
                binding.viewPager.endFakeDrag()
            } catch (e: Exception) {
                e.logQuietly()
            }
        }
    }

    override fun goToPrevItem() {
        binding.viewPager.setCurrentItem(binding.viewPager.currentItem - 1, false)
        checkOrientation()
    }

    override fun goToNextItem() {
        binding.viewPager.setCurrentItem(binding.viewPager.currentItem + 1, false)
        checkOrientation()
    }

    override fun launchViewVideoIntent(path: String) {
        hideKeyboard()
        ensureBackgroundThread {
            val newUri = getFinalUriFromPath(path, BuildConfig.APPLICATION_ID) ?: return@ensureBackgroundThread
            val mimeType = getUriMimeType(path, newUri)
            Intent().apply {
                action = Intent.ACTION_VIEW
                setDataAndType(newUri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                // implicit intent: no nonce, VideoActivity trusts these extras through the remembered path
                InternalNonce.trustPathOnce(path)
                putExtra(IS_FROM_GALLERY, true)
                putExtra(REAL_FILE_PATH, path)
                putExtra(SHOW_PREV_ITEM, binding.viewPager.currentItem != 0)
                putExtra(SHOW_NEXT_ITEM, binding.viewPager.currentItem != mMediaFiles.lastIndex)

                try {
                    viewVideoLauncher.launch(this)
                } catch (e: ActivityNotFoundException) {
                    if (!tryGenericMimeType(this, mimeType, newUri)) {
                        toast(com.simplemobiletools.commons.R.string.no_app_found)
                    }
                } catch (e: Exception) {
                    showErrorToast(e)
                }
            }
        }
    }

    private fun checkSystemUI() {
        if (mIsFullScreen) {
            hideSystemUI(true)
        } else {
            stopSlideshow()
            showSystemUI(true)
        }
    }

    private fun fullscreenToggled() {
        binding.viewPager.adapter?.let {
            (it as MyPagerAdapter).toggleFullscreen(mIsFullScreen)
            if (::actionSheet.isInitialized) actionSheet.closeIfOpen()
            val topTravel = statusBarHeight + binding.mediumViewerAppbar.height.toFloat()
            ChromeMotion.slide(binding.topShadow, mIsFullScreen, upward = true, distance = topTravel)
            ChromeMotion.slide(binding.mediumViewerAppbar, mIsFullScreen, upward = true, distance = topTravel)
            if (binding.bottomActions.root.isVisible()) {
                ChromeMotion.slide(binding.bottomActions.root, mIsFullScreen, upward = false)
            }
        }
    }

    private fun updateActionbarTitle() {
        runOnUiThread {
            val medium = getCurrentMedium()
            if (medium != null) {
                binding.mediumViewerToolbar.title = medium.path.getFilenameFromPath()
            }
        }
    }

    private fun getCurrentMedium(): Medium? {
        return if (getCurrentMedia().isEmpty() || mPos == -1) {
            null
        } else {
            getCurrentMedia()[min(mPos, getCurrentMedia().lastIndex)]
        }
    }

    private fun getCurrentMedia() = if (mAreSlideShowMediaVisible) mSlideshowMedia else mMediaFiles

    private fun getCurrentPath() = getCurrentMedium()?.path ?: ""

    override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {}

    override fun onPageSelected(position: Int) {
        if (mPos != position) {
            mPos = position
            updateActionbarTitle()
            // TalkBack announces a changed pane title, so a swipe says which file is on screen now
            getCurrentMedium()?.let { ViewCompat.setAccessibilityPaneTitle(binding.viewPager, it.name) }
            refreshMenuItems()
            scheduleSwipe()
        }
    }

    override fun onPageScrollStateChanged(state: Int) {
        if (state == ViewPager.SCROLL_STATE_IDLE && getCurrentMedium() != null) {
            checkOrientation()
        }
    }

    private fun isExternalIntent(): Boolean {
        return !intent.isTrustedInternal() || !intent.getBooleanExtra(IS_FROM_GALLERY, false)
    }
}
