package tomato.gallery.activities

import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.RelativeLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.simplemobiletools.commons.extensions.*
import com.simplemobiletools.commons.helpers.VIEW_TYPE_GRID
import com.simplemobiletools.commons.helpers.ensureBackgroundThread
import com.simplemobiletools.commons.models.FileDirItem
import com.simplemobiletools.commons.views.MyGridLayoutManager
import tomato.gallery.R
import tomato.gallery.adapters.MediaAdapter
import tomato.gallery.asynctasks.GetMediaAsynctask
import tomato.gallery.databinding.ActivitySearchBinding
import tomato.gallery.extensions.*
import tomato.gallery.helpers.GridSpacingItemDecoration
import tomato.gallery.helpers.ViewerTransition
import tomato.gallery.helpers.MediaFetcher
import tomato.gallery.helpers.PATH
import tomato.gallery.helpers.SHOW_ALL
import tomato.gallery.helpers.VIDEO_PLAYER_APP
import tomato.gallery.helpers.VIDEO_PLAYER_SYSTEM
import tomato.gallery.helpers.isGalleryMediaFile
import tomato.gallery.helpers.putInternalNonce
import tomato.gallery.interfaces.MediaOperationsListener
import tomato.gallery.models.Medium
import tomato.gallery.models.ThumbnailItem
import java.io.File

class SearchActivity : SimpleActivity(), MediaOperationsListener {
    private var mLastSearchedText = ""

    private var mCurrAsyncTask: GetMediaAsynctask? = null
    private var mAllMedia = ArrayList<ThumbnailItem>()
    private val mSearchHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val mSearchExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val SEARCH_DEBOUNCE_MS = 150L

    @Volatile
    private var mSearchGeneration = 0

    private val binding by viewBinding(ActivitySearchBinding::inflate)

    override fun onCreate(savedInstanceState: Bundle?) {
        isMaterialActivity = true
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupOptionsMenu()
        updateMaterialActivityViews(binding.searchCoordinator, binding.searchGrid, useTransparentNavigation = true, useTopSearchMenu = true)
        binding.searchEmptyTextPlaceholder.setTextColor(getProperTextColor())
        ensureAppUnlocked {
            getAllMedia()
        }
        binding.searchFastscroller.updateColors(getProperPrimaryColor())
    }

    override fun onStart() {
        super.onStart()
        ViewerTransition.bindPhotoLocator(this) { path ->
            ViewerTransition.findThumb(binding.searchGrid, R.id.medium_thumbnail, path) { pos ->
                (getMediaAdapter()?.media?.getOrNull(pos) as? Medium)?.path
            }?.let { ViewerTransition.rectOf(it) }
        }
    }

    override fun onResume() {
        super.onResume()
        updateMenuColors()
    }

    override fun onDestroy() {
        ViewerTransition.unbindPhotoLocator(this)
        super.onDestroy()
        mCurrAsyncTask?.stopFetching()
        mSearchHandler.removeCallbacksAndMessages(null)
        mSearchGeneration++
        mSearchExecutor.shutdown()
    }

    private fun setupOptionsMenu() {
        binding.searchMenu.getToolbar().inflateMenu(R.menu.menu_search)
        binding.searchMenu.toggleHideOnScroll(true)
        binding.searchMenu.setupMenu()
        binding.searchMenu.toggleForceArrowBackIcon(true)
        binding.searchMenu.focusView()
        binding.searchMenu.updateHintText(getString(com.simplemobiletools.commons.R.string.search_files))

        binding.searchMenu.onNavigateBackClickListener = {
            if (binding.searchMenu.getCurrentQuery().isEmpty()) {
                finish()
            } else {
                binding.searchMenu.closeSearch()
            }
        }

        binding.searchMenu.onSearchTextChangedListener = { text ->
            mLastSearchedText = text
            textChanged(text)
        }

        binding.searchMenu.getToolbar().setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.toggle_filename -> toggleFilenameVisibility()
                else -> return@setOnMenuItemClickListener false
            }
            return@setOnMenuItemClickListener true
        }
    }

    private fun updateMenuColors() {
        updateStatusbarColor(getProperBackgroundColor())
        binding.searchMenu.updateColors()
    }

    private fun textChanged(text: String) {
        // one worker thread, a short debounce and a generation check: results never arrive out of order
        val generation = ++mSearchGeneration
        mSearchHandler.removeCallbacksAndMessages(null)
        mSearchHandler.postDelayed({
            if (generation != mSearchGeneration || mSearchExecutor.isShutdown) {
                return@postDelayed
            }
            val source = mAllMedia.clone() as ArrayList<ThumbnailItem>
            try {
                mSearchExecutor.execute { runSearch(text, source, generation) }
            } catch (ignored: java.util.concurrent.RejectedExecutionException) {
            }
        }, SEARCH_DEBOUNCE_MS)
    }

    private fun runSearch(text: String, source: ArrayList<ThumbnailItem>, generation: Int) {
        if (generation != mSearchGeneration) {
            return
        }
        run {
            try {
                val tagPaths = pathsMatchingTagQuery(text)
                val filtered = ArrayList(
                    source.filter {
                        it is Medium && (it.name.contains(text, true) || tagPaths.contains(it.path.lowercase()))
                    }
                )
                filtered.sortBy { it is Medium && !it.name.startsWith(text, true) }
                val grouped = MediaFetcher(applicationContext).groupMedia(ArrayList(filtered.filterIsInstance<Medium>()), "")
                if (generation != mSearchGeneration) {
                    return
                }
                runOnUiThread {
                    if (generation != mSearchGeneration || isDestroyed) {
                        return@runOnUiThread
                    }
                    if (grouped.isEmpty()) {
                        binding.searchEmptyTextPlaceholder.text = getString(com.simplemobiletools.commons.R.string.no_items_found)
                        binding.searchEmptyTextPlaceholder.beVisible()
                    } else {
                        binding.searchEmptyTextPlaceholder.beGone()
                    }

                    handleGridSpacing(grouped)
                    getMediaAdapter()?.updateMedia(grouped)
                }
            } catch (e: Exception) {
                e.logQuietly()
            }
        }
    }

    private fun setupAdapter() {
        val currAdapter = binding.searchGrid.adapter
        if (currAdapter == null) {
            MediaAdapter(this, mAllMedia, this, false, false, "", binding.searchGrid) {
                if (it is Medium) {
                    itemClicked(it.path)
                }
            }.apply {
                binding.searchGrid.adapter = this
            }
            setupLayoutManager()
            handleGridSpacing(mAllMedia)
        } else if (mLastSearchedText.isEmpty()) {
            (currAdapter as MediaAdapter).updateMedia(mAllMedia)
            handleGridSpacing(mAllMedia)
        } else {
            textChanged(mLastSearchedText)
        }

        setupScrollDirection()
    }

    private fun handleGridSpacing(media: ArrayList<ThumbnailItem>) {
        val viewType = config.getFolderViewType(SHOW_ALL)
        if (viewType == VIEW_TYPE_GRID) {
            if (binding.searchGrid.itemDecorationCount > 0) {
                binding.searchGrid.removeItemDecorationAt(0)
            }

            val spanCount = config.mediaColumnCnt.coerceAtLeast(1)
            val spacing = config.thumbnailSpacing
            val decoration = GridSpacingItemDecoration(spanCount, spacing, config.scrollHorizontally, config.fileRoundedCorners, media, true)
            binding.searchGrid.addItemDecoration(decoration)
        }
    }

    private fun getMediaAdapter() = binding.searchGrid.adapter as? MediaAdapter

    private fun toggleFilenameVisibility() {
        config.displayFileNames = !config.displayFileNames
        getMediaAdapter()?.updateDisplayFilenames(config.displayFileNames)
    }

    private fun itemClicked(path: String) {
        ViewerTransition.findThumb(binding.searchGrid, R.id.medium_thumbnail, path) { pos ->
            (getMediaAdapter()?.media?.getOrNull(pos) as? Medium)?.path
        }?.let { ViewerTransition.offer(it, path) }
        val isVideo = path.isVideoFast()
        if (isVideo) {
            when (config.videoPlayerType) {
                VIDEO_PLAYER_SYSTEM -> openPath(path, false)
                VIDEO_PLAYER_APP -> if (config.openVideosOnSeparateScreen) launchGesturePlayer(path) else {
            Intent(this, ViewPagerActivity::class.java).apply {
                        putInternalNonce()
                        putExtra(PATH, path)
                        putExtra(SHOW_ALL, false)
                        startActivity(this)
                    }
                }
                else -> openPath(path, false)
            }
        } else {
            Intent(this, ViewPagerActivity::class.java).apply {
                putInternalNonce()
                putExtra(PATH, path)
                putExtra(SHOW_ALL, false)
                startActivity(this)
            }
        }
    }

    private fun setupLayoutManager() {
        val viewType = config.getFolderViewType(SHOW_ALL)
        if (viewType == VIEW_TYPE_GRID) {
            setupGridLayoutManager()
        } else {
            setupListLayoutManager()
        }
    }

    private fun setupGridLayoutManager() {
        val layoutManager = binding.searchGrid.layoutManager as MyGridLayoutManager
        if (config.scrollHorizontally) {
            layoutManager.orientation = RecyclerView.HORIZONTAL
            binding.searchGrid.layoutParams = RelativeLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
        } else {
            layoutManager.orientation = RecyclerView.VERTICAL
            binding.searchGrid.layoutParams = RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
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
        val layoutManager = binding.searchGrid.layoutManager as MyGridLayoutManager
        layoutManager.spanCount = 1
        layoutManager.orientation = RecyclerView.VERTICAL
    }

    private fun setupScrollDirection() {
        val viewType = config.getFolderViewType(SHOW_ALL)
        val scrollHorizontally = config.scrollHorizontally && viewType == VIEW_TYPE_GRID
        binding.searchFastscroller.setScrollVertically(!scrollHorizontally)
    }

    private fun getAllMedia() {
        getCachedMedia("") {
            if (it.isNotEmpty()) {
                mAllMedia = it.clone() as ArrayList<ThumbnailItem>
            }
            runOnUiThread {
                setupAdapter()
            }
            startAsyncTask(false)
        }
    }

    private fun startAsyncTask(updateItems: Boolean) {
        mCurrAsyncTask?.stopFetching()
        mCurrAsyncTask = GetMediaAsynctask(applicationContext, "", showAll = true) {
            mAllMedia = it.clone() as ArrayList<ThumbnailItem>
            if (updateItems) {
                textChanged(mLastSearchedText)
            }
        }

        mCurrAsyncTask!!.execute()
    }

    override fun refreshItems() {
        startAsyncTask(true)
    }

    override fun tryDeleteFiles(fileDirItems: ArrayList<FileDirItem>, skipRecycleBin: Boolean) {
        val filtered = fileDirItems.filter { File(it.path).isFile && it.path.isGalleryMediaFile() } as ArrayList
        if (filtered.isEmpty()) {
            return
        }

        if (config.useRecycleBin && !skipRecycleBin && !filtered.first().path.startsWith(recycleBinPath)) {
            val originals = filtered.map { it.path } as ArrayList<String>
            val binPaths = ArrayList<String>()
            movePathsInRecycleBin(originals, binPaths) {
                if (it) {
                    // an original that could not be deleted gets its bin copy rolled back
                    val settle = {
                        settleRecycleBinMove(originals, binPaths) { undoable ->
                            val someStayed = originals.any { path -> getDoesFilePathExist(path) }
                            runOnUiThread {
                                if (someStayed) {
                                    refreshItems()
                                }
                                showRecycleBinUndo(undoable) { refreshItems() }
                            }
                        }
                    }
                    deleteFilteredFiles(filtered, onFailed = settle) {
                        settle()
                    }
                } else {
                    toast(com.simplemobiletools.commons.R.string.unknown_error_occurred)
                    // the grid already dropped every selected item, bring them back
                    runOnUiThread {
                        refreshItems()
                    }
                }
            }
        } else {
            val deletingItems = resources.getQuantityString(com.simplemobiletools.commons.R.plurals.deleting_items, filtered.size, filtered.size)
            toast(deletingItems)
            deleteFilteredFiles(filtered, onFailed = { refreshItems() })
        }
    }

    private fun deleteFilteredFiles(filtered: ArrayList<FileDirItem>, onFailed: (() -> Unit)? = null, onDeleted: (() -> Unit)? = null) {
        deleteFiles(filtered) {
            if (!it) {
                toast(com.simplemobiletools.commons.R.string.unknown_error_occurred)
                onFailed?.invoke()
                return@deleteFiles
            }

            val deletedPaths = filtered.mapTo(HashSet()) { it.path }
            mAllMedia.removeAll { it is Medium && deletedPaths.contains(it.path) }

            ensureBackgroundThread {
                val useRecycleBin = config.useRecycleBin
                filtered.forEach {
                    if (it.path.startsWith(recycleBinPath) || !useRecycleBin) {
                        // deleted for good: drop favorite, tags and date taken too
                        onPathDeleted(it.path)
                    }
                }
            }
            onDeleted?.invoke()
        }
    }

    override fun selectedPaths(paths: ArrayList<String>) {}

    override fun updateMediaGridDecoration(media: ArrayList<ThumbnailItem>) {}
}
