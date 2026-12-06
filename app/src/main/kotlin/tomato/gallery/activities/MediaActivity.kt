package tomato.gallery.activities

import android.app.Activity
import android.app.WallpaperManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.RelativeLayout
import androidx.activity.OnBackPressedCallback
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.simplemobiletools.commons.dialogs.ConfirmationDialog
import com.simplemobiletools.commons.dialogs.CreateNewFolderDialog
import com.simplemobiletools.commons.dialogs.RadioGroupDialog
import com.simplemobiletools.commons.extensions.*
import com.simplemobiletools.commons.helpers.*
import com.simplemobiletools.commons.models.FileDirItem
import com.simplemobiletools.commons.models.RadioItem
import com.simplemobiletools.commons.views.MyGridLayoutManager
import com.simplemobiletools.commons.views.MyRecyclerView
import tomato.gallery.R
import tomato.gallery.adapters.MediaAdapter
import tomato.gallery.asynctasks.GetMediaAsynctask
import tomato.gallery.databinding.ActivityMediaBinding
import tomato.gallery.dialogs.*
import tomato.gallery.extensions.*
import tomato.gallery.helpers.*
import tomato.gallery.interfaces.MediaOperationsListener
import tomato.gallery.models.Medium
import tomato.gallery.models.ThumbnailItem
import tomato.gallery.models.ThumbnailSection
import java.io.File
import java.io.IOException

class MediaActivity : SimpleActivity(), MediaOperationsListener {
    private val LAST_MEDIA_CHECK_PERIOD = 3000L

    private var mPath = ""
    private var mExitBypass = false
    private lateinit var folderMotion: ViewerMotion
    private var mIsGetImageIntent = false
    private var mIsGetVideoIntent = false
    private var mIsGetAnyIntent = false
    private var mIsGettingMedia = false
    private var mAllowPickingMultiple = false
    private var mShowAll = false
    private var mLoadedInitialPhotos = false
    private var mWasFullscreenViewOpen = false
    private var mLastSearchedText = ""
    private var mLatestMediaId = 0L
    private var mLatestMediaDateId = 0L
    private var mLastMediaHandler = Handler(Looper.getMainLooper())
    private var mTempShowHiddenHandler = Handler(Looper.getMainLooper())
    private var mCurrAsyncTask: GetMediaAsynctask? = null
    private var mZoomListener: MyRecyclerView.MyZoomListener? = null
    private val mSearchHandler = Handler(Looper.getMainLooper())
    private val mSearchExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val SEARCH_DEBOUNCE_MS = 150L
    private var mCachedRowKeys = HashMap<String, String>()

    @Volatile
    private var mSearchGeneration = 0

    private var mStoredAnimateGifs = true
    private var mStoredCropThumbnails = true
    private var mStoredScrollHorizontally = true
    private var mStoredShowFileTypes = true
    private var mStoredRoundedCorners = false
    private var mStoredMarkFavoriteItems = true
    private var mStoredTextColor = 0
    private var mStoredPrimaryColor = 0
    private var mStoredThumbnailSpacing = 0
    internal var mShowFavoritesOnly = false

    private val binding by viewBinding(ActivityMediaBinding::inflate)

    companion object {
        var mMedia = ArrayList<ThumbnailItem>()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        isMaterialActivity = true
        super.onCreate(savedInstanceState)
        config.showFavoritesOnly = false
        setContentView(binding.root)

        intent.apply {
            mIsGetImageIntent = getBooleanExtra(GET_IMAGE_INTENT, false)
            mIsGetVideoIntent = getBooleanExtra(GET_VIDEO_INTENT, false)
            mIsGetAnyIntent = getBooleanExtra(GET_ANY_INTENT, false)
            mAllowPickingMultiple = getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
        }

        binding.mediaRefreshLayout.setOnRefreshListener { getMedia() }
        try {
            mPath = intent.getStringExtra(DIRECTORY) ?: ""
        } catch (e: Exception) {
            showErrorToast(e)
            finish()
            return
        }

        setupOptionsMenu()
        refreshMenuItems()
        onBackPressedDispatcher.addCallback(this, closeSearchBackCallback)
        storeStateVariables()
        discardStaleStaticMedia()
        updateMaterialActivityViews(binding.mediaCoordinator, binding.mediaGrid, useTransparentNavigation = !config.scrollHorizontally, useTopSearchMenu = true)

        if (mShowAll) {
            registerFileUpdateListener()
        }

        binding.mediaEmptyTextPlaceholder2.setOnClickListener {
            showFilterMediaDialog()
        }

        updateWidgets()
        folderMotion = ViewerMotion(
            this,
            binding.mediaHolder,
            null,
            { mPath },
            { ViewerTransition.folderRect(it) },
            allowOffscreenExit = false,
        )
        binding.mediaHolder.post { folderMotion.playEnter(ViewerTransition.takePending(mPath)) }
    }

    override fun onStart() {
        super.onStart()
        mTempShowHiddenHandler.removeCallbacksAndMessages(null)
        ViewerTransition.bindPhotoLocator(this) { path ->
            ViewerTransition.findThumb(binding.mediaGrid, R.id.medium_thumbnail, path) { pos ->
                (getMediaAdapter()?.media?.getOrNull(pos) as? Medium)?.path
            }?.let { ViewerTransition.rectOf(it) }
        }
    }

    override fun onResume() {
        super.onResume()
        updateMenuColors()
        if (mStoredAnimateGifs != config.animateGifs) {
            getMediaAdapter()?.updateAnimateGifs(config.animateGifs)
        }

        if (mStoredCropThumbnails != config.cropThumbnails) {
            getMediaAdapter()?.updateCropThumbnails(config.cropThumbnails)
        }

        if (mStoredScrollHorizontally != config.scrollHorizontally) {
            mLoadedInitialPhotos = false
            binding.mediaGrid.adapter = null
            getMedia()
        }

        if (mStoredShowFileTypes != config.showThumbnailFileTypes) {
            getMediaAdapter()?.updateShowFileTypes(config.showThumbnailFileTypes)
        }

        if (mStoredTextColor != getProperTextColor()) {
            getMediaAdapter()?.updateTextColor(getProperTextColor())
        }

        val primaryColor = getProperPrimaryColor()
        if (mStoredPrimaryColor != primaryColor) {
            getMediaAdapter()?.updatePrimaryColor()
        }

        if (
            mStoredThumbnailSpacing != config.thumbnailSpacing
            || mStoredRoundedCorners != config.fileRoundedCorners
            || mStoredMarkFavoriteItems != config.markFavoriteItems
        ) {
            binding.mediaGrid.adapter = null
            if (mMedia.isNotEmpty()) {
                setupAdapter()
            }
        }

        refreshMenuItems()

        binding.mediaFastscroller.updateColors(primaryColor)
        binding.mediaRefreshLayout.isEnabled = config.enablePullToRefresh
        getMediaAdapter()?.apply {
            dateFormat = config.dateFormat
            timeFormat = getTimeFormat()
        }

        binding.mediaEmptyTextPlaceholder.setTextColor(getProperTextColor())
        binding.mediaEmptyTextPlaceholder2.setTextColor(getProperPrimaryColor())
        binding.mediaEmptyTextPlaceholder2.bringToFront()

        val loadMedia = {
            val isRandomSorting = config.getFolderSorting(mPath) and SORT_BY_RANDOM != 0
            if (mWasFullscreenViewOpen) {
                syncFavoriteFlags()
            }
            if (mMedia.isEmpty() || !isRandomSorting || (isRandomSorting && !mWasFullscreenViewOpen)) {
                if (shouldSkipAuthentication()) {
                    tryLoadGallery()
                } else {
                    handleLockedFolderOpening(mPath) { success ->
                        if (success) {
                            tryLoadGallery()
                        } else {
                            finish()
                        }
                    }
                }
            }
        }
        ensureAppUnlocked(loadMedia)
    }

    override fun onPause() {
        super.onPause()
        mIsGettingMedia = false
        binding.mediaRefreshLayout.isRefreshing = false
        storeStateVariables()
        mLastMediaHandler.removeCallbacksAndMessages(null)

        if (!mMedia.isEmpty()) {
            mCurrAsyncTask?.stopFetching()
        }
    }

    override fun onStop() {
        super.onStop()

        if (config.tempSkipDeleteConfirmation) {
            mTempShowHiddenHandler.postDelayed({
                config.tempSkipDeleteConfirmation = false
                config.tempSkipRecycleBin = false
            }, SHOW_TEMP_HIDDEN_DURATION)
        } else {
            mTempShowHiddenHandler.removeCallbacksAndMessages(null)
        }
    }

    override fun onDestroy() {
        ViewerTransition.unbindPhotoLocator(this)
        super.onDestroy()
        if (config.showAll && !isChangingConfigurations) {
            config.tempSkipDeleteConfirmation = false
            config.tempSkipRecycleBin = false
            unregisterFileUpdateListener()
        }

        mTempShowHiddenHandler.removeCallbacksAndMessages(null)
        mSearchHandler.removeCallbacksAndMessages(null)
        mSearchGeneration++
        mSearchExecutor.shutdown()
    }

    override fun finish() {
        if (!mExitBypass && ::folderMotion.isInitialized && folderMotion.interceptFinish {
                mExitBypass = true
                finish()
            }
        ) {
            return
        }
        if (::folderMotion.isInitialized && folderMotion.isExiting) {
            mExitBypass = true
        }
        super.finish()
        if (mExitBypass) {
            overridePendingTransition(0, 0)
        }
    }

    // targetSdk 36 never calls onBackPressed(), so back closes search through a callback enabled only while search is open
    private val closeSearchBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            binding.mediaMenu.closeSearch()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        if (requestCode == REQUEST_EDIT_IMAGE) {
            if (resultCode == Activity.RESULT_OK && resultData != null) {
                mMedia.clear()
                refreshItems()
            }
        } else if (requestCode == REQUEST_VIEW_MEDIA && resultCode == Activity.RESULT_OK) {
            val path = resultData?.getStringExtra(PATH)
            syncFavoriteFlags()
            if (!path.isNullOrEmpty()) {
                scrollToMedia(path)
            }
        }
        super.onActivityResult(requestCode, resultCode, resultData)
    }

    private fun refreshMenuItems() {
        val isDefaultFolder = !config.defaultFolder.isEmpty() && File(config.defaultFolder).compareTo(File(mPath)) == 0

        binding.mediaMenu.getToolbar().menu.apply {
            findItem(R.id.group).isVisible = !config.scrollHorizontally

            findItem(R.id.empty_recycle_bin).isVisible = mPath == RECYCLE_BIN
            findItem(R.id.empty_disable_recycle_bin).isVisible = mPath == RECYCLE_BIN
            findItem(R.id.restore_all_files).isVisible = mPath == RECYCLE_BIN

            findItem(R.id.folder_view).isVisible = mShowAll
            findItem(R.id.open_camera).isVisible = mShowAll
            findItem(R.id.create_new_folder).isVisible = !mShowAll && mPath != RECYCLE_BIN && mPath != FAVORITES
            findItem(R.id.open_recycle_bin).isVisible = config.useRecycleBin && mPath != RECYCLE_BIN

            findItem(R.id.temporarily_show_hidden).isChecked = config.shouldShowHidden
            findItem(R.id.temporarily_show_excluded).isChecked = config.temporarilyShowExcluded
            findItem(R.id.show_favorites_only).isVisible = mPath != FAVORITES && mPath != RECYCLE_BIN
            findItem(R.id.show_favorites_only).isChecked = mShowFavoritesOnly

            findItem(R.id.set_as_default_folder).isVisible = !isDefaultFolder
            findItem(R.id.unset_as_default_folder).isVisible = isDefaultFolder

            val viewType = config.getFolderViewType(if (mShowAll) SHOW_ALL else mPath)
            findItem(R.id.column_count).isVisible = viewType == VIEW_TYPE_GRID
            findItem(R.id.toggle_filename).isVisible = viewType == VIEW_TYPE_GRID
        }
    }

    private fun setupOptionsMenu() {
        binding.mediaMenu.getToolbar().inflateMenu(R.menu.menu_media)
        binding.mediaMenu.toggleHideOnScroll(!config.scrollHorizontally)
        binding.mediaMenu.setupMenu()
        binding.mediaMenu.onSearchOpenListener = { closeSearchBackCallback.isEnabled = true }
        binding.mediaMenu.onSearchClosedListener = { closeSearchBackCallback.isEnabled = false }

        binding.mediaMenu.onSearchTextChangedListener = { text ->
            mLastSearchedText = text
            searchQueryChanged(text)
            binding.mediaRefreshLayout.isEnabled = text.isEmpty() && config.enablePullToRefresh
        }

        binding.mediaMenu.getToolbar().setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.sort -> showSortingDialog()
                R.id.filter -> showFilterMediaDialog()
                R.id.empty_recycle_bin -> emptyRecycleBin()
                R.id.empty_disable_recycle_bin -> emptyAndDisableRecycleBin()
                R.id.restore_all_files -> restoreAllFiles()
                R.id.toggle_filename -> toggleFilenameVisibility()
                R.id.open_camera -> launchCamera()
                R.id.folder_view -> switchToFolderView()
                R.id.change_view_type -> changeViewType()
                R.id.group -> showGroupByDialog()
                R.id.create_new_folder -> createNewFolder()
                R.id.open_recycle_bin -> openRecycleBin()
                R.id.find_duplicates -> startActivity(Intent(this, DuplicateFinderActivity::class.java).putExtra(DIRECTORY, if (mShowAll) SHOW_ALL else mPath))
                R.id.temporarily_show_hidden -> tryToggleShowHidden()
                R.id.temporarily_show_excluded -> tryToggleTemporarilyShowExcluded()
                R.id.show_favorites_only -> toggleShowFavoritesOnly()
                R.id.column_count -> changeColumnCount()
                R.id.set_as_default_folder -> setAsDefaultFolder()
                R.id.unset_as_default_folder -> unsetAsDefaultFolder()
                R.id.slideshow -> startSlideshow()
                else -> return@setOnMenuItemClickListener false
            }
            return@setOnMenuItemClickListener true
        }
    }

    private fun startSlideshow() {
        if (mMedia.isNotEmpty()) {
            hideKeyboard()
            Intent(this, ViewPagerActivity::class.java).apply {
                val item = mMedia.firstOrNull { it is Medium } as? Medium ?: return
                putInternalNonce()
                putExtra(SKIP_AUTHENTICATION, shouldSkipAuthentication())
                putExtra(PATH, item.path)
                putExtra(SHOW_ALL, mShowAll)
                putExtra(SLIDESHOW_START_ON_ENTER, true)
                startActivity(this)
            }
        }
    }

    private fun updateMenuColors() {
        updateStatusbarColor(getProperBackgroundColor())
        binding.mediaMenu.updateColors()
    }

    private fun storeStateVariables() {
        mStoredTextColor = getProperTextColor()
        mStoredPrimaryColor = getProperPrimaryColor()
        config.apply {
            mStoredAnimateGifs = animateGifs
            mStoredCropThumbnails = cropThumbnails
            mStoredScrollHorizontally = scrollHorizontally
            mStoredShowFileTypes = showThumbnailFileTypes
            mStoredMarkFavoriteItems = markFavoriteItems
            mStoredThumbnailSpacing = thumbnailSpacing
            mStoredRoundedCorners = fileRoundedCorners
            mShowAll = showAll && mPath != RECYCLE_BIN
        }
    }

    private fun searchQueryChanged(text: String) {
        // one worker thread, a short debounce and a generation check: results never arrive out of order
        val generation = ++mSearchGeneration
        val source = mMedia.clone() as ArrayList<ThumbnailItem>
        mSearchHandler.removeCallbacksAndMessages(null)
        mSearchHandler.postDelayed({
            if (generation != mSearchGeneration) {
                return@postDelayed
            }
            runSearch(text, source, generation)
        }, SEARCH_DEBOUNCE_MS)
    }

    private fun runSearch(text: String, source: ArrayList<ThumbnailItem>, generation: Int) {
        if (mSearchExecutor.isShutdown) {
            return
        }
        try {
            submitSearch(text, source, generation)
        } catch (ignored: java.util.concurrent.RejectedExecutionException) {
        }
    }

    private fun submitSearch(text: String, source: ArrayList<ThumbnailItem>, generation: Int) {
        mSearchExecutor.execute {
            if (generation != mSearchGeneration) {
                return@execute
            }
            try {
                val tagPaths = pathsMatchingTagQuery(text)
                val filtered = source.filter {
                    it is Medium && (it.name.contains(text, true) || tagPaths.contains(it.path.lowercase()))
                } as ArrayList
                filtered.sortBy { it is Medium && !it.name.startsWith(text, true) }
                val grouped = MediaFetcher(applicationContext).groupMedia(filtered as ArrayList<Medium>, mPath)
                if (generation != mSearchGeneration) {
                    return@execute
                }
                runOnUiThread {
                    if (generation != mSearchGeneration || isDestroyed) {
                        return@runOnUiThread
                    }
                    if (grouped.isEmpty()) {
                        binding.mediaEmptyTextPlaceholder.text = getString(com.simplemobiletools.commons.R.string.no_items_found)
                        binding.mediaEmptyTextPlaceholder.beVisible()
                        binding.mediaFastscroller.beGone()
                    } else {
                        binding.mediaEmptyTextPlaceholder.beGone()
                        binding.mediaFastscroller.beVisible()
                    }

                    handleGridSpacing(grouped)
                    getMediaAdapter()?.updateMedia(grouped)
                }
            } catch (ignored: Exception) {
            }
        }
    }

    private fun tryLoadGallery() {
        handleMediaAccess {
            if (it) {
                val dirName = when {
                    mPath == FAVORITES -> getString(com.simplemobiletools.commons.R.string.favorites)
                    mPath == RECYCLE_BIN -> getString(com.simplemobiletools.commons.R.string.recycle_bin)
                    mPath == config.OTGPath -> getString(com.simplemobiletools.commons.R.string.usb)
                    else -> getHumanizedFilename(mPath)
                }

                val searchHint = if (mShowAll) {
                    getString(com.simplemobiletools.commons.R.string.search_files)
                } else {
                    getString(com.simplemobiletools.commons.R.string.search_in_placeholder, dirName)
                }

                binding.mediaMenu.updateHintText(searchHint)
                if (!mShowAll) {
                    binding.mediaMenu.toggleForceArrowBackIcon(true)
                    binding.mediaMenu.onNavigateBackClickListener = {
                        onBackPressed()
                    }
                }

                getMedia()
                setupLayoutManager()
            } else {
                toast(com.simplemobiletools.commons.R.string.no_storage_permissions)
                finish()
            }
        }
    }

    private fun getMediaAdapter() = binding.mediaGrid.adapter as? MediaAdapter

    private fun setupAdapter() {
        if (!mShowAll && isDirEmpty()) {
            return
        }

        val currAdapter = binding.mediaGrid.adapter
        if (currAdapter == null) {
            initZoomListener()
            MediaAdapter(
                this, mMedia.clone() as ArrayList<ThumbnailItem>, this, mIsGetImageIntent || mIsGetVideoIntent || mIsGetAnyIntent,
                mAllowPickingMultiple, mPath, binding.mediaGrid
            ) {
                if (it is Medium && !isFinishing) {
                    itemClicked(it.path)
                }
            }.apply {
                setupZoomListener(mZoomListener)
                binding.mediaGrid.adapter = this
            }

            val viewType = config.getFolderViewType(if (mShowAll) SHOW_ALL else mPath)
            if (viewType == VIEW_TYPE_LIST && areSystemAnimationsEnabled) {
                binding.mediaGrid.scheduleLayoutAnimation()
            }

            setupLayoutManager()
            handleGridSpacing()
        } else if (mLastSearchedText.isEmpty()) {
            (currAdapter as MediaAdapter).updateMedia(mMedia)
            handleGridSpacing()
        } else {
            searchQueryChanged(mLastSearchedText)
        }

        setupScrollDirection()
    }

    private fun setupScrollDirection() {
        val viewType = config.getFolderViewType(if (mShowAll) SHOW_ALL else mPath)
        val scrollHorizontally = config.scrollHorizontally && viewType == VIEW_TYPE_GRID
        binding.mediaFastscroller.setScrollVertically(!scrollHorizontally)
    }

    private fun checkLastMediaChanged() {
        if (isDestroyed || config.getFolderSorting(mPath) and SORT_BY_RANDOM != 0) {
            return
        }

        mLastMediaHandler.removeCallbacksAndMessages(null)
        mLastMediaHandler.postDelayed({
            ensureBackgroundThread {
                val mediaId = getLatestMediaId()
                val mediaDateId = getLatestMediaByDateId()
                if (mLatestMediaId != mediaId || mLatestMediaDateId != mediaDateId) {
                    mLatestMediaId = mediaId
                    mLatestMediaDateId = mediaDateId
                    runOnUiThread {
                        getMedia()
                    }
                } else {
                    checkLastMediaChanged()
                }
            }
        }, LAST_MEDIA_CHECK_PERIOD)
    }

    private fun showSortingDialog() {
        ChangeSortingDialog(this, false, true, mPath) {
            mLoadedInitialPhotos = false
            binding.mediaGrid.adapter = null
            getMedia()
        }
    }

    private fun showFilterMediaDialog() {
        FilterMediaDialog(this) {
            mLoadedInitialPhotos = false
            binding.mediaRefreshLayout.isRefreshing = true
            binding.mediaGrid.adapter = null
            getMedia()
        }
    }

    private fun emptyRecycleBin() {
        showRecycleBinEmptyingDialog {
            emptyTheRecycleBin {
                finish()
            }
        }
    }

    private fun emptyAndDisableRecycleBin() {
        showRecycleBinEmptyingDialog {
            emptyAndDisableTheRecycleBin {
                finish()
            }
        }
    }

    private fun restoreAllFiles() {
        val paths = mMedia.filter { it is Medium }.map { (it as Medium).path } as ArrayList<String>
        showRestoreConfirmationDialog(paths.size) {
            restoreRecycleBinPaths(paths) {
                ensureBackgroundThread {
                    directoryDB.deleteDirPath(RECYCLE_BIN)
                }
                finish()
            }
        }
    }

    private fun toggleFilenameVisibility() {
        config.displayFileNames = !config.displayFileNames
        getMediaAdapter()?.updateDisplayFilenames(config.displayFileNames)
    }

    private fun switchToFolderView() {
        hideKeyboard()
        config.showAll = false
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun changeViewType() {
        ChangeViewTypeDialog(this, false, mPath) {
            refreshMenuItems()
            setupLayoutManager()
            binding.mediaGrid.adapter = null
            setupAdapter()
        }
    }

    private fun showGroupByDialog() {
        ChangeGroupingDialog(this, mPath) {
            mLoadedInitialPhotos = false
            binding.mediaGrid.adapter = null
            getMedia()
        }
    }

    private fun deleteDirectoryIfEmpty() {
        if (config.deleteEmptyFolders) {
            val fileDirItem = FileDirItem(mPath, mPath.getFilenameFromPath(), true)
            if (!fileDirItem.isDownloadsFolder() && fileDirItem.isDirectory) {
                ensureBackgroundThread {
                    if (fileDirItem.getProperFileCount(this, true) == 0) {
                        tryDeleteFileDirItem(fileDirItem, true, true)
                    }
                }
            }
        }
    }

    private fun getMedia() {
        if (mIsGettingMedia) {
            return
        }

        mIsGettingMedia = true
        if (mLoadedInitialPhotos) {
            startAsyncTask()
        } else {
            getCachedMedia(mPath, mIsGetVideoIntent, mIsGetImageIntent) {
                if (it.isEmpty()) {
                    runOnUiThread {
                        binding.mediaRefreshLayout.isRefreshing = true
                    }
                } else {
                    gotMedia(it, true)
                }
                startAsyncTask()
            }
        }

        mLoadedInitialPhotos = true
    }

    private fun startAsyncTask() {
        mCurrAsyncTask?.stopFetching()
        mCurrAsyncTask = GetMediaAsynctask(applicationContext, mPath, mIsGetImageIntent, mIsGetVideoIntent, mShowAll, mShowFavoritesOnly, deliverEmptyOnFailure = false) {
            ensureBackgroundThread {
                val oldMedia = mMedia.clone() as ArrayList<ThumbnailItem>
                val newMedia = it
                try {
                    gotMedia(newMedia, false)
                    pruneStaleMediaCache(oldMedia, newMedia)
                } catch (e: Exception) {
                }
            }
        }

        mCurrAsyncTask!!.execute()
    }

    private fun pruneStaleMediaCache(oldMedia: ArrayList<ThumbnailItem>, newMedia: ArrayList<ThumbnailItem>) {
        if (mShowFavoritesOnly) {
            return
        }

        val newPaths = newMedia.mapNotNull { (it as? Medium)?.path }.toHashSet()
        oldMedia.mapNotNull { it as? Medium }.filter { medium ->
            val inThisFolder = when {
                mShowAll -> true
                mPath == FAVORITES || mPath == RECYCLE_BIN -> true
                else -> medium.parentPath.equals(mPath, true)
            }
            inThisFolder && !newPaths.contains(medium.path)
        }.forEach {
            if (mPath == FAVORITES && getDoesFilePathExist(it.path)) {
                favoritesDB.deleteFavoritePath(it.path)
                mediaDB.updateFavorite(it.path, false)
            } else {
                mediaDB.deleteMediumPath(it.path)
            }
        }
    }

    private fun discardStaleStaticMedia() {
        val mediaItems = mMedia.filterIsInstance<Medium>()
        if (mediaItems.isEmpty()) {
            return
        }

        val stale = when {
            mShowAll -> false
            mPath == FAVORITES -> mediaItems.any { !it.isFavorite }
            mPath == RECYCLE_BIN -> mediaItems.any { it.deletedTS == 0L }
            else -> mediaItems.any { !it.parentPath.equals(mPath, true) }
        }
        if (stale) {
            mMedia = ArrayList()
        }
    }

    private fun isDirEmpty(): Boolean {
        if (mMedia.size > 0 || config.filterMedia <= 0) {
            return false
        }

        if (mPath == RECYCLE_BIN) {
            binding.mediaEmptyTextPlaceholder.setText(com.simplemobiletools.commons.R.string.no_items_found)
            binding.mediaEmptyTextPlaceholder.beVisible()
            binding.mediaEmptyTextPlaceholder2.beGone()
        }

        return false
    }

    private fun deleteDBDirectory() {
        ensureBackgroundThread {
            try {
                directoryDB.deleteDirPath(mPath)
            } catch (ignored: Exception) {
            }
        }
    }

    private fun createNewFolder() {
        CreateNewFolderDialog(this, mPath) {
            config.tempFolderPath = it
        }
    }

    private fun tryToggleTemporarilyShowExcluded() {
        if (config.temporarilyShowExcluded) {
            toggleTemporarilyShowExcluded(false)
        } else {
            handleExcludedFolderPasswordProtection {
                toggleTemporarilyShowExcluded(true)
            }
            refreshMenuItems()
        }
    }

    private fun toggleTemporarilyShowExcluded(show: Boolean) {
        mLoadedInitialPhotos = false
        config.temporarilyShowExcluded = show
        getMedia()
        refreshMenuItems()
    }

    private fun tryToggleShowHidden() {
        if (config.shouldShowHidden) {
            toggleShowHidden(false)
        } else {
            if (isRPlus() && !isExternalStorageManager()) {
                GrantAllFilesDialog(this)
                refreshMenuItems()
            } else {
                handleHiddenFolderPasswordProtection {
                    toggleShowHidden(true)
                }
                refreshMenuItems()
            }
        }
    }

    private fun toggleShowHidden(show: Boolean) {
        mLoadedInitialPhotos = false
        config.showHiddenMedia = show
        if (!show) {
            config.temporarilyShowHidden = false
        }
        getMedia()
        refreshMenuItems()
    }

    private fun setupLayoutManager() {
        val viewType = config.getFolderViewType(if (mShowAll) SHOW_ALL else mPath)
        if (viewType == VIEW_TYPE_GRID) {
            setupGridLayoutManager()
        } else {
            setupListLayoutManager()
        }
    }

    private fun setupGridLayoutManager() {
        val layoutManager = binding.mediaGrid.layoutManager as MyGridLayoutManager
        if (config.scrollHorizontally) {
            layoutManager.orientation = RecyclerView.HORIZONTAL
            binding.mediaRefreshLayout.layoutParams = RelativeLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
        } else {
            layoutManager.orientation = RecyclerView.VERTICAL
            binding.mediaRefreshLayout.layoutParams = RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        layoutManager.spanCount = config.mediaColumnCnt.coerceAtLeast(1)
        val adapter = getMediaAdapter()
        layoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                return if (adapter?.isASectionTitle(position) == true) {
                    layoutManager.spanCount
                } else {
                    1
                }
            }
        }
    }

    private fun setupListLayoutManager() {
        val layoutManager = binding.mediaGrid.layoutManager as MyGridLayoutManager
        layoutManager.spanCount = 1
        layoutManager.orientation = RecyclerView.VERTICAL
        binding.mediaRefreshLayout.layoutParams = RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        mZoomListener = null
    }

    private fun handleGridSpacing(media: ArrayList<ThumbnailItem> = mMedia) {
        val viewType = config.getFolderViewType(if (mShowAll) SHOW_ALL else mPath)
        if (viewType == VIEW_TYPE_GRID) {
            val spanCount = config.mediaColumnCnt.coerceAtLeast(1)
            val spacing = config.thumbnailSpacing
            val useGridPosition = media.firstOrNull() is ThumbnailSection

            var currentGridDecoration: GridSpacingItemDecoration? = null
            if (binding.mediaGrid.itemDecorationCount > 0) {
                currentGridDecoration = binding.mediaGrid.getItemDecorationAt(0) as GridSpacingItemDecoration
                currentGridDecoration.items = media
            }

            val newGridDecoration = GridSpacingItemDecoration(spanCount, spacing, config.scrollHorizontally, config.fileRoundedCorners, media, useGridPosition)
            if (currentGridDecoration.toString() != newGridDecoration.toString()) {
                if (currentGridDecoration != null) {
                    binding.mediaGrid.removeItemDecoration(currentGridDecoration)
                }
                binding.mediaGrid.addItemDecoration(newGridDecoration)
            }
        }
    }

    private fun initZoomListener() {
        val viewType = config.getFolderViewType(if (mShowAll) SHOW_ALL else mPath)
        if (viewType == VIEW_TYPE_GRID) {
            val layoutManager = binding.mediaGrid.layoutManager as MyGridLayoutManager
            mZoomListener = object : MyRecyclerView.MyZoomListener {
                override fun zoomIn() {
                    if (layoutManager.spanCount > 1) {
                        reduceColumnCount()
                        getMediaAdapter()?.finishActMode()
                    }
                }

                override fun zoomOut() {
                    if (layoutManager.spanCount < MAX_COLUMN_COUNT) {
                        increaseColumnCount()
                        getMediaAdapter()?.finishActMode()
                    }
                }
            }
        } else {
            mZoomListener = null
        }
    }

    private fun changeColumnCount() {
        val items = ArrayList<RadioItem>()
        for (i in 1..MAX_COLUMN_COUNT) {
            items.add(RadioItem(i, resources.getQuantityString(com.simplemobiletools.commons.R.plurals.column_counts, i, i)))
        }

        val currentColumnCount = (binding.mediaGrid.layoutManager as MyGridLayoutManager).spanCount
        RadioGroupDialog(this, items, currentColumnCount) {
            val newColumnCount = it as Int
            if (currentColumnCount != newColumnCount) {
                config.mediaColumnCnt = newColumnCount
                columnCountChanged()
            }
        }
    }

    private fun increaseColumnCount() {
        config.mediaColumnCnt += 1
        columnCountChanged()
    }

    private fun reduceColumnCount() {
        config.mediaColumnCnt -= 1
        columnCountChanged()
    }

    private fun columnCountChanged() {
        (binding.mediaGrid.layoutManager as MyGridLayoutManager).spanCount = config.mediaColumnCnt
        handleGridSpacing()
        refreshMenuItems()
        getMediaAdapter()?.apply {
            notifyItemRangeChanged(0, media.size)
        }
    }

    private fun isSetWallpaperIntent() = intent.getBooleanExtra(SET_WALLPAPER_INTENT, false)

    private fun itemClicked(path: String) {
        hideKeyboard()
        if (isSetWallpaperIntent()) {
            toast(R.string.setting_wallpaper)

            val wantedWidth = wallpaperDesiredMinimumWidth
            val wantedHeight = wallpaperDesiredMinimumHeight
            val ratio = wantedWidth.toFloat() / wantedHeight

            val options = RequestOptions()
                .override((wantedWidth * ratio).toInt(), wantedHeight)
                .fitCenter()

            Glide.with(this)
                .asBitmap()
                .load(File(path))
                .apply(options)
                .into(object : CustomTarget<Bitmap>() {
                    override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                        try {
                            WallpaperManager.getInstance(applicationContext).setBitmap(resource)
                            setResult(Activity.RESULT_OK)
                        } catch (ignored: IOException) {
                        }

                        finish()
                    }

                    override fun onLoadCleared(placeholder: android.graphics.drawable.Drawable?) {}
                })
        } else if (mIsGetImageIntent || mIsGetVideoIntent || mIsGetAnyIntent) {
            Intent().apply {
                data = Uri.parse(path)
                setResult(Activity.RESULT_OK, this)
            }
            finish()
        } else {
            mWasFullscreenViewOpen = true
            ViewerTransition.findThumb(binding.mediaGrid, R.id.medium_thumbnail, path) { pos ->
                (getMediaAdapter()?.media?.getOrNull(pos) as? Medium)?.path
            }?.let { ViewerTransition.offer(it, path) }
            val isVideo = path.isVideoFast()
            if (isVideo) {
                when (config.videoPlayerType) {
                    VIDEO_PLAYER_SYSTEM -> {
                        val extras = HashMap<String, Boolean>()
                        extras[SHOW_FAVORITES] = mPath == FAVORITES
                        if (path.startsWith(recycleBinPath)) {
                            extras[IS_IN_RECYCLE_BIN] = true
                        }
                        if (shouldSkipAuthentication()) {
                            extras[SKIP_AUTHENTICATION] = true
                        }
                        openPath(path, false, extras)
                    }
                    VIDEO_PLAYER_APP -> {
                        if (config.openVideosOnSeparateScreen) {
                            launchGesturePlayer(path)
                        } else {
                            Intent(this, ViewPagerActivity::class.java).apply {
                                putInternalNonce()
                                putExtra(SKIP_AUTHENTICATION, shouldSkipAuthentication())
                                putExtra(PATH, path)
                                putExtra(SHOW_ALL, mShowAll)
                                putExtra(SHOW_FAVORITES, mPath == FAVORITES)
                                putExtra(SHOW_RECYCLE_BIN, mPath == RECYCLE_BIN)
                                putExtra(IS_FROM_GALLERY, true)
                                startActivityForResult(this, REQUEST_VIEW_MEDIA)
                            }
                        }
                    }
                    else -> {
                        Intent(this, ViewPagerActivity::class.java).apply {
                            putInternalNonce()
                            putExtra(SKIP_AUTHENTICATION, shouldSkipAuthentication())
                            putExtra(PATH, path)
                            putExtra(SHOW_ALL, mShowAll)
                            putExtra(SHOW_FAVORITES, mPath == FAVORITES)
                            putExtra(SHOW_RECYCLE_BIN, mPath == RECYCLE_BIN)
                            putExtra(IS_FROM_GALLERY, true)
                            startActivityForResult(this, REQUEST_VIEW_MEDIA)
                        }
                    }
                }
            } else {
                Intent(this, ViewPagerActivity::class.java).apply {
                    putInternalNonce()
                    putExtra(SKIP_AUTHENTICATION, shouldSkipAuthentication())
                    putExtra(PATH, path)
                    putExtra(SHOW_ALL, mShowAll)
                    putExtra(SHOW_FAVORITES, mPath == FAVORITES)
                    putExtra(SHOW_RECYCLE_BIN, mPath == RECYCLE_BIN)
                    putExtra(IS_FROM_GALLERY, true)
                    startActivityForResult(this, REQUEST_VIEW_MEDIA)
                }
            }
        }
    }

    private fun gotMedia(media: ArrayList<ThumbnailItem>, isFromCache: Boolean) {
        mIsGettingMedia = false
        checkLastMediaChanged()
        mMedia = media

        runOnUiThread {
            binding.mediaRefreshLayout.isRefreshing = false
            binding.mediaEmptyTextPlaceholder.beVisibleIf(media.isEmpty() && !isFromCache)
            binding.mediaEmptyTextPlaceholder2.beVisibleIf(media.isEmpty() && !isFromCache)

            if (binding.mediaEmptyTextPlaceholder.isVisible()) {
                binding.mediaEmptyTextPlaceholder.text = getString(R.string.no_media_with_filters)
            }
            binding.mediaFastscroller.beVisibleIf(binding.mediaEmptyTextPlaceholder.isGone())
            setupAdapter()
        }

        mLatestMediaId = getLatestMediaId()
        mLatestMediaDateId = getLatestMediaByDateId()
        if (isFromCache) {
            mCachedRowKeys = media.filterIsInstance<Medium>().associateTo(HashMap()) { it.path to it.cacheRowKey() }
        } else {
            // only write rows that are new or changed; re-inserting the whole folder under REPLACE on every open
            // churns ids and does a lot of needless writes
            val cachedKeys = mCachedRowKeys
            val mediaToInsert = media.filterIsInstance<Medium>().filter {
                it.deletedTS == 0L && cachedKeys[it.path] != it.cacheRowKey()
            }
            // the DB now matches this fetch, the next refresh only writes what changed since
            mCachedRowKeys = media.filterIsInstance<Medium>().associateTo(HashMap()) { it.path to it.cacheRowKey() }
            if (mediaToInsert.isNotEmpty()) {
                Thread {
                    try {
                        mediaDB.insertAll(mediaToInsert)
                    } catch (e: Exception) {
                    }
                }.start()
            }
        }
    }

    private fun Medium.cacheRowKey() = "$name|$parentPath|$modified|$taken|$size|$type|$videoDuration|$isFavorite|$mediaStoreId"

    override fun tryDeleteFiles(fileDirItems: ArrayList<FileDirItem>, skipRecycleBin: Boolean) {
        val filtered = fileDirItems.filter { !getIsPathDirectory(it.path) && it.path.isGalleryMediaFile() } as ArrayList
        if (filtered.isEmpty()) {
            return
        }

        if (shouldUseSystemTrash() && !skipRecycleBin && !filtered.first().path.startsWith(recycleBinPath)) {
            trashPathsWithSystem(filtered.map { it.path } as ArrayList<String>) { ok ->
                if (ok) {
                    val trashedPaths = filtered.mapTo(HashSet()) { item -> item.path }
                    mMedia.removeAll { it is Medium && trashedPaths.contains(it.path) }
                    runOnUiThread {
                        getMediaAdapter()?.updateMedia(mMedia)
                        if (mMedia.none { it is Medium }) {
                            finish()
                        }
                    }
                } else {
                    toast(com.simplemobiletools.commons.R.string.unknown_error_occurred)
                }
            }
            return
        }

        if (config.useRecycleBin && !skipRecycleBin && !filtered.first().path.startsWith(recycleBinPath)) {
            // delete only the originals whose bin copy succeeded
            val binPaths = ArrayList<String>()
            movePathsInRecycleBinPartially(filtered.map { it.path } as ArrayList<String>, binPaths) { moved ->
                val movedSet = moved.toHashSet()
                val movedItems = filtered.filter { movedSet.contains(it.path) } as ArrayList<FileDirItem>
                runOnUiThread {
                    if (movedItems.size < filtered.size) {
                        toast(com.simplemobiletools.commons.R.string.unknown_error_occurred)
                    }
                    if (movedItems.isEmpty()) {
                        // the grid already dropped every selected item, bring them back
                        refreshItems()
                        return@runOnUiThread
                    }
                    // Undo only for originals that are really gone, or the restore would land next to them as a renamed copy.
                    // Refresh after the delete, not alongside it: both touch mMedia.
                    val settle = {
                        settleRecycleBinMove(moved, binPaths) { undoable ->
                            runOnUiThread {
                                if (undoable.size < filtered.size) {
                                    // bring back the items that stayed
                                    refreshItems()
                                }
                                showRecycleBinUndo(undoable) { refreshItems() }
                            }
                        }
                    }
                    deleteFilteredFiles(movedItems, onFailed = settle) {
                        settle()
                    }
                }
            }
        } else {
            val deletingItems = resources.getQuantityString(com.simplemobiletools.commons.R.plurals.deleting_items, filtered.size, filtered.size)
            toast(deletingItems)
            deleteFilteredFiles(filtered)
        }
    }

    private fun shouldSkipAuthentication() = intent.getBooleanExtra(SKIP_AUTHENTICATION, false)

    private fun deleteFilteredFiles(filtered: ArrayList<FileDirItem>, onFailed: (() -> Unit)? = null, onDeleted: (() -> Unit)? = null) {
        deleteFiles(filtered) {
            if (!it) {
                toast(com.simplemobiletools.commons.R.string.unknown_error_occurred)
                onFailed?.invoke()
                return@deleteFiles
            }

            val deletedPaths = filtered.mapTo(HashSet()) { it.path }
            mMedia.removeAll { it is Medium && deletedPaths.contains(it.path) }

            ensureBackgroundThread {
                val useRecycleBin = config.useRecycleBin
                filtered.forEach {
                    if (it.path.startsWith(recycleBinPath) || !useRecycleBin) {
                        // deleted for good: drop favorite, tags and date taken too
                        onPathDeleted(it.path)
                    }
                }
            }

            // run onDeleted on finish too: it may roll back bin copies of originals that failed to delete
            onDeleted?.invoke()
            if (mMedia.isEmpty()) {
                deleteDirectoryIfEmpty()
                deleteDBDirectory()
                finish()
            }
        }
    }

    override fun refreshItems() {
        getMedia()
    }

    override fun selectedPaths(paths: ArrayList<String>) {
        Intent().apply {
            putExtra(PICKED_PATHS, paths)
            setResult(Activity.RESULT_OK, this)
        }
        finish()
    }

    override fun updateMediaGridDecoration(media: ArrayList<ThumbnailItem>) {
        var currentGridPosition = 0
        media.forEach {
            if (it is Medium) {
                it.gridPosition = currentGridPosition++
            } else if (it is ThumbnailSection) {
                currentGridPosition = 0
            }
        }

        if (binding.mediaGrid.itemDecorationCount > 0) {
            val currentGridDecoration = binding.mediaGrid.getItemDecorationAt(0) as GridSpacingItemDecoration
            currentGridDecoration.items = media
        }
    }

    private fun setAsDefaultFolder() {
        config.defaultFolder = mPath
        refreshMenuItems()
    }

    private fun unsetAsDefaultFolder() {
        config.defaultFolder = ""
        refreshMenuItems()
    }

    private fun toggleShowFavoritesOnly() {
        mShowFavoritesOnly = !mShowFavoritesOnly
        refreshMenuItems()
        getMedia()
    }

    private fun syncFavoriteFlags() {
        if (mShowFavoritesOnly) {
            getMedia()
            return
        }
        getMediaAdapter()?.notifyDataSetChanged()
    }

    private fun scrollToMedia(path: String) {
        val index = mMedia.indexOfFirst { it is Medium && it.path.equals(path, true) }
        if (index >= 0) {
            binding.mediaGrid.scrollToPosition(index)
        }
    }
}
