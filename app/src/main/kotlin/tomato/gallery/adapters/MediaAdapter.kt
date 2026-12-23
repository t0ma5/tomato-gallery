package tomato.gallery.adapters

import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.view.Menu
import android.view.TouchDelegate
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.allViews
import com.bumptech.glide.Glide
import com.qtalk.recyclerviewfastscroller.RecyclerViewFastScroller
import com.simplemobiletools.commons.activities.BaseSimpleActivity
import com.simplemobiletools.commons.adapters.MyRecyclerViewAdapter
import com.simplemobiletools.commons.dialogs.ConfirmationDialog
import com.simplemobiletools.commons.dialogs.PropertiesDialog
import com.simplemobiletools.commons.dialogs.RenameDialog
import com.simplemobiletools.commons.dialogs.RenameItemDialog
import com.simplemobiletools.commons.dialogs.RadioGroupDialog
import com.simplemobiletools.commons.extensions.*
import com.simplemobiletools.commons.helpers.*
import com.simplemobiletools.commons.models.FileDirItem
import com.simplemobiletools.commons.models.RadioItem
import com.simplemobiletools.commons.views.MyRecyclerView
import tomato.gallery.R
import tomato.gallery.activities.MediaActivity
import tomato.gallery.activities.ViewPagerActivity
import tomato.gallery.databinding.*
import tomato.gallery.dialogs.DeleteWithRememberDialog
import tomato.gallery.dialogs.OptimizeJpegsDialog
import tomato.gallery.extensions.*
import tomato.gallery.helpers.*
import tomato.gallery.interfaces.MediaOperationsListener
import tomato.gallery.models.Medium
import tomato.gallery.models.ThumbnailItem
import tomato.gallery.models.ThumbnailSection

class MediaAdapter(
    activity: BaseSimpleActivity, var media: ArrayList<ThumbnailItem>, val listener: MediaOperationsListener?, val isAGetIntent: Boolean,
    val allowMultiplePicks: Boolean, val path: String, recyclerView: MyRecyclerView, itemClick: (Any) -> Unit
) :
    MyRecyclerViewAdapter(activity, recyclerView, itemClick), RecyclerViewFastScroller.OnPopupTextUpdate {

    private val INSTANT_LOAD_DURATION = 2000L
    private val IMAGE_LOAD_DELAY = 100L
    private val ITEM_SECTION = 0
    private val ITEM_MEDIUM_VIDEO_PORTRAIT = 1
    private val ITEM_MEDIUM_PHOTO = 2

    private val config = activity.config
    private val viewType = config.getFolderViewType(if (config.showAll) SHOW_ALL else path)
    private val isListViewType = viewType == VIEW_TYPE_LIST
    private var rotatedImagePaths = ArrayList<String>()
    private var loadImageInstantly = false
    private var delayHandler = Handler(Looper.getMainLooper())
    // without the database id and the grid column: they differ between a cached and a fresh load, and nothing draws them
    private val snapshot = ListSnapshot(
        media,
        keyOf = { (it as? Medium)?.path ?: it },
        contentOf = { (it as? Medium)?.copy(id = null, gridPosition = 0)?.hashCode() ?: it.hashCode() }
    )
    private val hasOTGConnected = activity.hasOTGConnected()

    private var scrollHorizontally = config.scrollHorizontally
    private var animateGifs = config.animateGifs
    private var cropThumbnails = config.cropThumbnails
    private var displayFilenames = config.displayFileNames
    private var showFileTypes = config.showThumbnailFileTypes

    var sorting = config.getFolderSorting(if (config.showAll) SHOW_ALL else path)
    var dateFormat = config.dateFormat
    var timeFormat = activity.getTimeFormat()

    init {
        setupDragListener(true)
        enableInstantLoad()
    }

    override fun getActionMenuId() = R.menu.cab_media

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = if (viewType == ITEM_SECTION) {
            ThumbnailSectionBinding.inflate(layoutInflater, parent, false)
        } else {
            if (isListViewType) {
                if (viewType == ITEM_MEDIUM_PHOTO) {
                    PhotoItemListBinding.inflate(layoutInflater, parent, false)
                } else {
                    VideoItemListBinding.inflate(layoutInflater, parent, false)
                }
            } else {
                if (viewType == ITEM_MEDIUM_PHOTO) {
                    PhotoItemGridBinding.inflate(layoutInflater, parent, false)
                } else {
                    VideoItemGridBinding.inflate(layoutInflater, parent, false)
                }
            }
        }
        return createViewHolder(binding.root)
    }

    override fun onBindViewHolder(holder: MyRecyclerViewAdapter.ViewHolder, position: Int) {
        val tmbItem = media.getOrNull(position) ?: return

        val allowLongPress = (!isAGetIntent || allowMultiplePicks) && tmbItem is Medium
        holder.bindView(tmbItem, tmbItem is Medium, allowLongPress) { itemView, adapterPosition ->
            if (tmbItem is Medium) {
                setupThumbnail(itemView, tmbItem)
            } else {
                setupSection(itemView, tmbItem as ThumbnailSection)
            }
        }
        if (tmbItem is Medium) {
            holder.itemView.setLongClickActionLabel(if (allowLongPress) activity.getString(R.string.a11y_select) else null)
        }
        bindViewHolder(holder)
        FluidMotion.attachPress(holder.itemView)
    }

    override fun getItemCount() = media.size

    override fun getItemViewType(position: Int): Int {
        val tmbItem = media[position]
        return when {
            tmbItem is ThumbnailSection -> ITEM_SECTION
            (tmbItem as Medium).isVideo() || tmbItem.isPortrait() -> ITEM_MEDIUM_VIDEO_PORTRAIT
            else -> ITEM_MEDIUM_PHOTO
        }
    }

    override fun prepareActionMode(menu: Menu) {
        val selectedItems = getSelectedItems()
        if (selectedItems.isEmpty()) {
            return
        }

        val isOneItemSelected = isOneItemSelected()
        val selectedPaths = selectedItems.map { it.path } as ArrayList<String>
        val isInRecycleBin = selectedItems.firstOrNull()?.getIsInRecycleBin() == true
        menu.apply {
            findItem(R.id.cab_rename).isVisible = !isInRecycleBin
            findItem(R.id.cab_add_to_favorites).isVisible = !isInRecycleBin
            findItem(R.id.cab_fix_date_taken).isVisible = !isInRecycleBin
            findItem(R.id.cab_remove_location).isVisible = !isInRecycleBin && selectedItems.any { it.isImage() || it.isRaw() }
            findItem(R.id.cab_remove_metadata).isVisible = !isInRecycleBin && selectedItems.any { it.isImage() || it.isRaw() }
            findItem(R.id.cab_move_to).isVisible = !isInRecycleBin
            findItem(R.id.cab_open_with).isVisible = isOneItemSelected
            findItem(R.id.cab_edit).isVisible = isOneItemSelected
            findItem(R.id.cab_set_as).isVisible = isOneItemSelected
            findItem(R.id.cab_resize).isVisible = canResize(selectedItems)
            findItem(R.id.cab_optimize_jpegs).isVisible = JpegOptim.isAvailable && !isInRecycleBin && selectedItems.any { it.path.isJpg() }
            findItem(R.id.cab_add_tag).isVisible = !isInRecycleBin
            findItem(R.id.cab_create_collage).isVisible = !isInRecycleBin && selectedItems.count { it.isImage() } in 2..4
            findItem(R.id.cab_confirm_selection).isVisible = isAGetIntent && allowMultiplePicks && selectedKeys.isNotEmpty()
            findItem(R.id.cab_restore_recycle_bin_files).isVisible = selectedPaths.all { it.startsWith(activity.recycleBinPath) }
            findItem(R.id.cab_create_shortcut).isVisible = isOreoPlus() && isOneItemSelected

            checkHideBtnVisibility(this, selectedItems)
            checkFavoriteBtnVisibility(this, selectedItems)
        }
    }

    override fun actionItemPressed(id: Int) {
        if (selectedKeys.isEmpty()) {
            return
        }

        when (id) {
            R.id.cab_confirm_selection -> confirmSelection()
            R.id.cab_properties -> showProperties()
            R.id.cab_rename -> checkMediaManagementAndRename()
            R.id.cab_edit -> editFile()
            R.id.cab_hide -> toggleFileVisibility(true)
            R.id.cab_unhide -> toggleFileVisibility(false)
            R.id.cab_add_to_favorites -> toggleFavorites(true)
            R.id.cab_remove_from_favorites -> toggleFavorites(false)
            R.id.cab_restore_recycle_bin_files -> restoreFiles()
            R.id.cab_share -> shareMedia()
            R.id.cab_rotate_right -> rotateSelection(90)
            R.id.cab_rotate_left -> rotateSelection(270)
            R.id.cab_rotate_one_eighty -> rotateSelection(180)
            R.id.cab_copy_to -> checkMediaManagementAndCopy(true)
            R.id.cab_move_to -> moveFilesTo()
            R.id.cab_create_shortcut -> createShortcut()
            R.id.cab_select_all -> selectAll()
            R.id.cab_open_with -> openPath()
            R.id.cab_fix_date_taken -> fixDateTaken()
            R.id.cab_remove_location -> stripSelectedMetadata(gpsOnly = true)
            R.id.cab_remove_metadata -> stripSelectedMetadata(gpsOnly = false)
            R.id.cab_set_as -> setAs()
            R.id.cab_resize -> resize()
            R.id.cab_optimize_jpegs -> optimizeJpegs()
            R.id.cab_add_tag -> addTag()
            R.id.cab_create_collage -> createCollage()
            R.id.cab_delete -> checkDeleteConfirmation()
        }
    }

    override fun getSelectableItemCount() = media.filter { it is Medium }.size

    override fun getIsItemSelectable(position: Int): Boolean {
        if (isASectionTitle(position)) {
            return false
        }
        val key = getItemSelectionKey(position) ?: return false
        ensureKeyIndex()
        return !collidingKeys.contains(key)
    }

    override fun getItemSelectionKey(position: Int) = (media.getOrNull(position) as? Medium)?.path?.hashCode()

    override fun getItemKeyPosition(key: Int): Int {
        ensureKeyIndex()
        return keyPositions[key] ?: -1
    }

    override fun onActionModeCreated() {}

    override fun onActionModeDestroyed() {}

    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        if (!activity.isDestroyed) {
            val itemView = holder.itemView
            val tmb = itemView.allViews.firstOrNull { it.id == R.id.medium_thumbnail }
            if (tmb != null) {
                tmb.setTag(R.id.medium_thumbnail, null)
                Glide.with(activity).clear(tmb)
            }
        }
    }

    fun isASectionTitle(position: Int) = media.getOrNull(position) is ThumbnailSection

    private fun checkHideBtnVisibility(menu: Menu, selectedItems: ArrayList<Medium>) {
        val isInRecycleBin = selectedItems.firstOrNull()?.getIsInRecycleBin() == true
        menu.findItem(R.id.cab_hide).isVisible = (!isRPlus() || isExternalStorageManager()) && !isInRecycleBin && selectedItems.any { !it.isHidden() }
        menu.findItem(R.id.cab_unhide).isVisible = (!isRPlus() || isExternalStorageManager()) && !isInRecycleBin && selectedItems.any { it.isHidden() }
    }

    private fun checkFavoriteBtnVisibility(menu: Menu, selectedItems: ArrayList<Medium>) {
        menu.findItem(R.id.cab_add_to_favorites).isVisible = selectedItems.none { it.getIsInRecycleBin() } && selectedItems.any { !it.isFavorite }
        menu.findItem(R.id.cab_remove_from_favorites).isVisible = selectedItems.none { it.getIsInRecycleBin() } && selectedItems.any { it.isFavorite }
    }

    private fun confirmSelection() {
        listener?.selectedPaths(getSelectedPaths())
    }

    private fun showProperties() {
        if (selectedKeys.size <= 1) {
            val path = getFirstSelectedItemPath() ?: return
            PropertiesDialog(activity, path, config.shouldShowHidden)
        } else {
            val paths = getSelectedPaths()
            PropertiesDialog(activity, paths, config.shouldShowHidden)
        }
    }

    private fun checkMediaManagementAndRename() {
        activity.handleMediaManagementPrompt {
            renameFile()
        }
    }

    private fun renameFile() {
        val firstPath = getFirstSelectedItemPath() ?: return

        val isSDOrOtgRootFolder = activity.isAStorageRootFolder(firstPath.getParentPath()) && !firstPath.startsWith(activity.internalStoragePath)
        if (isRPlus() && isSDOrOtgRootFolder && !isExternalStorageManager()) {
            activity.toast(com.simplemobiletools.commons.R.string.rename_in_sd_card_system_restriction, Toast.LENGTH_LONG)
            finishActMode()
            return
        }

        if (selectedKeys.size == 1) {
            RenameItemDialog(activity, firstPath) {
                ensureBackgroundThread {
                    activity.updateDBMediaPath(firstPath, it)

                    activity.runOnUiThread {
                        enableInstantLoad()
                        listener?.refreshItems()
                        finishActMode()
                    }
                }
            }
        } else {
            RenameDialog(activity, getSelectedPaths(), true) {
                enableInstantLoad()
                listener?.refreshItems()
                finishActMode()
            }
        }
    }

    private fun editFile() {
        val path = getFirstSelectedItemPath() ?: return
        activity.openEditor(path)
    }

    private fun openPath() {
        val path = getFirstSelectedItemPath() ?: return
        activity.openPath(path, true)
    }

    private fun setAs() {
        val path = getFirstSelectedItemPath() ?: return
        activity.setAs(path)
    }

    private fun resize() {
        val paths = getSelectedItems().filter { it.isImage() }.map { it.path }
        if (isOneItemSelected()) {
            val path = paths.first()
            activity.launchResizeImageDialog(path) {
                finishActMode()
                listener?.refreshItems()
            }
        } else {
            activity.launchResizeMultipleImagesDialog(paths) {
                finishActMode()
                listener?.refreshItems()
            }
        }
    }

    private fun optimizeJpegs() {
        val paths = getSelectedItems().map { it.path }.filter { JpegOptim.isSupported(it) }
        if (paths.isEmpty()) {
            return
        }
        activity.handleMediaManagementPrompt {
            OptimizeJpegsDialog(activity, paths) {
                finishActMode()
                listener?.refreshItems()
            }
        }
    }

    private fun canResize(selectedItems: ArrayList<Medium>): Boolean {
        val selectionContainsImages = selectedItems.any { it.isImage() }
        if (!selectionContainsImages) {
            return false
        }

        val parentPath = selectedItems.first { it.isImage() }.parentPath
        val isCommonParent = selectedItems.all { parentPath == it.parentPath }
        val isRestrictedDir = activity.isRestrictedWithSAFSdk30(parentPath)
        return isExternalStorageManager() || (isCommonParent && !isRestrictedDir)
    }

    private fun toggleFileVisibility(hide: Boolean) {
        ensureBackgroundThread {
            getSelectedItems().forEach {
                activity.toggleFileVisibility(it.path, hide)
            }
            activity.runOnUiThread {
                listener?.refreshItems()
                finishActMode()
            }
        }
    }

    private fun toggleFavorites(add: Boolean) {
        ensureBackgroundThread {
            getSelectedItems().forEach {
                it.isFavorite = add
                activity.updateFavorite(it.path, add)
            }
            activity.runOnUiThread {
                notifyDataSetChanged()
                finishActMode()
            }
        }
    }

    private fun addTag() {
        val selected = getSelectedItems()
        ensureBackgroundThread {
            val existing = try {
                selected.flatMap { activity.tagsForPath(it.path) }
                    .distinctBy { it.lowercase() }
            } catch (_: Exception) {
                emptyList()
            }
            activity.runOnUiThread {
                tomato.gallery.dialogs.AddTagDialog(
                    activity,
                    existing,
                    onRemove = { tag ->
                        ensureBackgroundThread {
                            val removed = selected.count { activity.deleteMediaTag(it.path, tag) }
                            activity.runOnUiThread {
                                activity.toast(
                                    if (removed > 0) R.string.tag_removed
                                    else com.simplemobiletools.commons.R.string.unknown_error_occurred
                                )
                            }
                        }
                    }
                ) { tag ->
                    ensureBackgroundThread {
                        val saved = selected.count { activity.saveMediaTag(it.path, tag) }
                        activity.runOnUiThread {
                            if (saved > 0) {
                                activity.toast(R.string.tag_added)
                            } else {
                                activity.toast(com.simplemobiletools.commons.R.string.unknown_error_occurred)
                            }
                            finishActMode()
                        }
                    }
                }
            }
        }
    }

    private fun createCollage() {
        val images = getSelectedItems().filter { it.isImage() }.take(4)
        if (images.size < 2) {
            activity.toast(R.string.collage_need_images)
            return
        }
        val items = arrayListOf(
            RadioItem(0, activity.getString(R.string.collage_horizontal)),
            RadioItem(1, activity.getString(R.string.collage_vertical)),
            RadioItem(2, activity.getString(R.string.collage_2x2))
        )
        RadioGroupDialog(activity, items, 0) { picked ->
            val layout = picked as Int
            ensureBackgroundThread {
                try {
                    val bitmaps = images.mapNotNull { medium ->
                        CollageBuilder.decodeDownsampled(medium.path)
                    }
                    if (bitmaps.size < 2) {
                        activity.runOnUiThread { activity.toast(R.string.collage_need_images) }
                        return@ensureBackgroundThread
                    }
                    val collage = CollageBuilder.compose(bitmaps, layout)
                    val saved = MediaFileWriter.saveJpegNextTo(activity, images.first().path, "collage", collage)
                    bitmaps.forEach { if (!it.isRecycled) it.recycle() }
                    if (collage !== bitmaps.firstOrNull() && !collage.isRecycled) {
                        collage.recycle()
                    }
                    activity.runOnUiThread {
                        activity.toast(if (saved != null) R.string.collage_saved else com.simplemobiletools.commons.R.string.unknown_error_occurred)
                        listener?.refreshItems()
                        finishActMode()
                    }
                } catch (e: OutOfMemoryError) {
                    activity.runOnUiThread { activity.toast(com.simplemobiletools.commons.R.string.out_of_memory_error) }
                } catch (e: Exception) {
                    activity.runOnUiThread { activity.showErrorToast(e) }
                }
            }
        }
    }

    private fun restoreFiles() {
        val paths = getSelectedPaths()
        activity.showRestoreConfirmationDialog(paths.size) {
            activity.restoreRecycleBinPaths(paths) {
                listener?.refreshItems()
                finishActMode()
            }
        }
    }

    private fun shareMedia() {
        if (selectedKeys.size == 1 && selectedKeys.first() != -1) {
            activity.shareMediumPath(getSelectedItems().first().path)
        } else if (selectedKeys.size > 1) {
            activity.shareMediaPaths(getSelectedPaths())
        }
    }

    private fun handleRotate(paths: List<String>, degrees: Int) {
        if (paths.isEmpty()) {
            return
        }

        rotatedImagePaths.clear()
        activity.toast(com.simplemobiletools.commons.R.string.saving)
        ensureBackgroundThread {
            var rotatedCnt = 0
            paths.forEach {
                rotatedImagePaths.add(it)
                // runs synchronously on this thread; toasts only once for the whole batch below
                activity.saveRotatedImageToFileResult(it, it, degrees, showToasts = false, clearGlideCache = false) { success ->
                    if (success) {
                        rotatedCnt++
                    }
                }
            }

            if (rotatedCnt > 0) {
                activity.clearGlideCaches()
            }

            val failedCnt = paths.size - rotatedCnt
            activity.runOnUiThread {
                if (failedCnt > 0) {
                    activity.toast(R.string.image_editing_failed)
                }
                listener?.refreshItems()
                finishActMode()
            }
        }
    }

    private fun rotateSelection(degrees: Int) {
        val selected = getSelectedPaths().filter { it.isGalleryImageFast() }
        // only formats that can be written back losslessly enough; HEIC, AVIF, JXL, BMP... are skipped
        val paths = selected.filter { it.canSaveRotatedAs() }
        if (paths.size < selected.size) {
            activity.toast(R.string.rotate_format_unsupported)
        }
        if (paths.isEmpty()) {
            return
        }

        if (paths.any { activity.needsStupidWritePermissions(it) }) {
            activity.handleSAFDialog(paths.first { activity.needsStupidWritePermissions(it) }) {
                if (it) {
                    handleRotate(paths, degrees)
                }
            }
        } else {
            handleRotate(paths, degrees)
        }
    }

    private fun moveFilesTo() {
        activity.handleDeletePasswordProtection {
            checkMediaManagementAndCopy(false)
        }
    }

    private fun checkMediaManagementAndCopy(isCopyOperation: Boolean) {
        activity.handleMediaManagementPrompt {
            copyMoveTo(isCopyOperation)
        }
    }

    private fun copyMoveTo(isCopyOperation: Boolean) {
        val paths = getSelectedPaths()

        val recycleBinPath = activity.recycleBinPath
        val fileDirItems = paths.asSequence().filter { isCopyOperation || !it.startsWith(recycleBinPath) }.map {
            FileDirItem(it, it.getFilenameFromPath())
        }.toMutableList() as ArrayList

        if (!isCopyOperation && paths.any { it.startsWith(recycleBinPath) }) {
            activity.toast(com.simplemobiletools.commons.R.string.moving_recycle_bin_items_disabled, Toast.LENGTH_LONG)
        }

        if (fileDirItems.isEmpty()) {
            return
        }

        activity.tryCopyMoveFilesTo(fileDirItems, isCopyOperation) {
            val destinationPath = it
            config.tempFolderPath = ""
            activity.applicationContext.rescanFolderMedia(destinationPath)
            activity.applicationContext.rescanFolderMedia(fileDirItems.first().getParentPath())

            val newPaths = fileDirItems.map { "$destinationPath/${it.name}" }.toMutableList() as ArrayList<String>
            activity.rescanPaths(newPaths) {
                activity.fixDateTaken(newPaths, false)
            }

            if (!isCopyOperation) {
                listener?.refreshItems()
                activity.updateFavoritePaths(fileDirItems, destinationPath)
            }
        }
    }

    private fun createShortcut() {
        if (!isOreoPlus()) {
            return
        }

        val manager = activity.getSystemService(ShortcutManager::class.java)
        if (manager.isRequestPinShortcutSupported) {
            val path = getSelectedPaths().first()
            val drawable = resources.getDrawable(R.drawable.shortcut_image).mutate()
            activity.getShortcutImage(path, drawable) {
                val intent = Intent(activity, ViewPagerActivity::class.java).apply {
                    putExtra(PATH, path)
                    putExtra(SHOW_ALL, config.showAll)
                    putExtra(SHOW_FAVORITES, path == FAVORITES)
                    putExtra(SHOW_RECYCLE_BIN, path == RECYCLE_BIN)
                    action = Intent.ACTION_VIEW
                    flags = flags or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                }

                val shortcut = ShortcutInfo.Builder(activity, path)
                    .setShortLabel(path.getFilenameFromPath())
                    .setIcon(Icon.createWithBitmap(drawable.convertToBitmap()))
                    .setIntent(intent)
                    .build()

                manager.requestPinShortcut(shortcut, null)
            }
        }
    }

    private fun fixDateTaken() {
        ensureBackgroundThread {
            activity.fixDateTaken(getSelectedPaths(), true) {
                listener?.refreshItems()
                finishActMode()
            }
        }
    }

    private fun stripSelectedMetadata(gpsOnly: Boolean) {
        val paths = getSelectedItems().filter { it.isImage() || it.isRaw() }.map { it.path }
        if (paths.isEmpty()) {
            return
        }
        val message = if (gpsOnly) R.string.remove_location_confirmation else R.string.remove_metadata_confirmation
        ConfirmationDialog(activity, "", message, com.simplemobiletools.commons.R.string.yes, com.simplemobiletools.commons.R.string.no) {
            activity.handleMediaManagementPrompt {
                ensureBackgroundThread {
                    var ok = 0
                    paths.forEach { path ->
                        val success = if (gpsOnly) MetadataStripper.stripGps(activity, path) else MetadataStripper.stripAll(activity, path)
                        if (success) ok++
                    }
                    activity.runOnUiThread {
                        activity.toast(if (ok > 0) R.string.metadata_removed else R.string.metadata_remove_failed)
                        finishActMode()
                    }
                }
            }
        }
    }

    private fun checkDeleteConfirmation() {
        activity.handleMediaManagementPrompt {
            if (config.isDeletePasswordProtectionOn) {
                activity.handleDeletePasswordProtection {
                    deleteFiles(config.tempSkipRecycleBin)
                }
            } else if (config.tempSkipDeleteConfirmation || config.skipDeleteConfirmation) {
                deleteFiles(config.tempSkipRecycleBin)
            } else if (canUndoDelete()) {
                deleteFiles(false)
            } else {
                askConfirmDelete()
            }
        }
    }

    // A bin move gets Undo instead of a dialog. Emptying the folder closes it and the Undo with it, so that still asks.
    private fun canUndoDelete(): Boolean {
        val firstPath = getFirstSelectedItemPath() ?: return false
        val emptiesFolder = selectedKeys.size >= media.count { it is Medium }
        return activity.canUndoRecycleBinMove(firstPath.startsWith(activity.recycleBinPath)) && !emptiesFolder
    }

    private fun askConfirmDelete() {
        val itemsCnt = selectedKeys.size
        val selectedMedia = getSelectedItems()
        val firstPath = selectedMedia.first().path
        val fileDirItem = selectedMedia.first().toFileDirItem()
        val size = fileDirItem.getProperSize(activity, countHidden = true).formatSize()
        val itemsAndSize = if (itemsCnt == 1) {
            fileDirItem.mediaStoreId = selectedMedia.first().mediaStoreId
            "\"${firstPath.getFilenameFromPath()}\" ($size)"
        } else {
            // cached sizes: a File/DocumentFile lookup per item janks select-all on big folders
            val fileSize = selectedMedia.sumOf { medium ->
                if (medium.size > 0L) medium.size else medium.toFileDirItem().getProperSize(activity, countHidden = true)
            }.formatSize()
            val deleteItemsString = resources.getQuantityString(com.simplemobiletools.commons.R.plurals.delete_items, itemsCnt, itemsCnt)
            "$deleteItemsString ($fileSize)"
        }

        val isRecycleBin = firstPath.startsWith(activity.recycleBinPath)
        val baseString =
            if (config.useRecycleBin && !config.tempSkipRecycleBin && !isRecycleBin) com.simplemobiletools.commons.R.string.move_to_recycle_bin_confirmation else com.simplemobiletools.commons.R.string.deletion_confirmation
        val question = String.format(resources.getString(baseString), itemsAndSize)
        val showSkipRecycleBinOption = config.useRecycleBin && !isRecycleBin

        DeleteWithRememberDialog(activity, question, showSkipRecycleBinOption) { remember, skipRecycleBin ->
            config.tempSkipDeleteConfirmation = remember

            if (remember) {
                config.tempSkipRecycleBin = skipRecycleBin
            }

            deleteFiles(skipRecycleBin)
        }
    }

    private fun deleteFiles(skipRecycleBin: Boolean) {
        if (selectedKeys.isEmpty()) {
            return
        }

        val selectedItems = getSelectedItems()
        val stackedCount = selectedItems.sumOf { maxOf(it.stackMembers.size, 1) }
        val selectedPaths = ArrayList<String>()
        selectedItems.forEach { item ->
            if (item.stackMembers.size > 1) {
                selectedPaths.addAll(item.stackMembers)
            } else {
                selectedPaths.add(item.path)
            }
        }
        if (stackedCount > selectedItems.size) {
            ConfirmationDialog(
                activity,
                activity.getString(R.string.apply_to_stacked_files, stackedCount),
                0,
                com.simplemobiletools.commons.R.string.yes,
                com.simplemobiletools.commons.R.string.no
            ) {
                deleteExpanded(selectedPaths, skipRecycleBin)
            }
            return
        }
        deleteExpanded(selectedPaths, skipRecycleBin)
    }

    private fun deleteExpanded(selectedPaths: ArrayList<String>, skipRecycleBin: Boolean) {
        val SAFPath = selectedPaths.firstOrNull { activity.needsStupidWritePermissions(it) } ?: getFirstSelectedItemPath() ?: return
        activity.handleSAFDialog(SAFPath) {
            if (!it) {
                return@handleSAFDialog
            }

            val sdk30SAFPath = selectedPaths.firstOrNull { activity.isAccessibleWithSAFSdk30(it) } ?: getFirstSelectedItemPath() ?: return@handleSAFDialog
            activity.checkManageMediaOrHandleSAFDialogSdk30(sdk30SAFPath) {
                if (!it) {
                    return@checkManageMediaOrHandleSAFDialogSdk30
                }

                val fileDirItems = ArrayList<FileDirItem>(selectedPaths.size)
                val removePaths = HashSet<String>(selectedKeys.size * 2)
                val positions = ArrayList<Int>(selectedKeys.size)

                selectedPaths.forEach { path ->
                    fileDirItems.add(FileDirItem(path, path.getFilenameFromPath()))
                }
                getSelectedItems().forEach { medium ->
                    removePaths.add(medium.path)
                }

                // one pass over the list: a lookup per selected item froze select-all on big folders
                media.forEachIndexed { index, item ->
                    if (item is Medium && removePaths.contains(item.path)) {
                        positions.add(index)
                    }
                }

                media.removeAll { it is Medium && removePaths.contains(it.path) }
                keyIndexSize = -1
                enableInstantLoad()
                listener?.tryDeleteFiles(fileDirItems, skipRecycleBin)
                listener?.updateMediaGridDecoration(media)
                removeSelectedItems(positions)
                snapshot.reset(media)
            }
        }
    }

    private fun getSelectedItems() = selectedKeys.mapNotNull { getItemWithKey(it) } as ArrayList<Medium>

    private fun getSelectedPaths() = getSelectedItems().map { it.path } as ArrayList<String>

    private fun getFirstSelectedItemPath() = getItemWithKey(selectedKeys.first())?.path

    // key -> item index, rebuilt when the list changes. Keys are 32-bit path hashes and can collide:
    // a colliding key resolves to nothing rather than to the wrong file.
    private var keyIndex = HashMap<Int, Medium>()
    private var collidingKeys = HashSet<Int>()
    private var keyPositions = HashMap<Int, Int>()
    private var keyIndexSource: ArrayList<ThumbnailItem>? = null
    private var keyIndexSize = -1

    private fun ensureKeyIndex() {
        if (keyIndexSource === media && keyIndexSize == media.size) {
            return
        }
        val index = HashMap<Int, Medium>(media.size)
        val positions = HashMap<Int, Int>(media.size)
        val collisions = HashSet<Int>()
        media.forEachIndexed { position, item ->
            val medium = item as? Medium ?: return@forEachIndexed
            val key = medium.path.hashCode()
            val existing = index.put(key, medium)
            if (existing != null && existing.path != medium.path) {
                collisions.add(key)
            }
            // first position wins, as indexOfFirst did
            if (!positions.containsKey(key)) {
                positions[key] = position
            }
        }
        keyIndex = index
        keyPositions = positions
        collidingKeys = collisions
        keyIndexSource = media
        keyIndexSize = media.size
    }

    private fun getItemWithKey(key: Int): Medium? {
        ensureKeyIndex()
        return if (collidingKeys.contains(key)) null else keyIndex[key]
    }

    fun updateMedia(newMedia: ArrayList<ThumbnailItem>) {
        media = newMedia.clone() as ArrayList<ThumbnailItem>
        if (snapshot.update(media, recyclerView, this)) {
            enableInstantLoad()
            pruneSelection()
        }
    }

    fun updateDisplayFilenames(displayFilenames: Boolean) {
        this.displayFilenames = displayFilenames
        enableInstantLoad()
        notifyDataSetChanged()
    }

    fun updateAnimateGifs(animateGifs: Boolean) {
        this.animateGifs = animateGifs
        notifyDataSetChanged()
    }

    fun updateCropThumbnails(cropThumbnails: Boolean) {
        this.cropThumbnails = cropThumbnails
        notifyDataSetChanged()
    }

    fun updateShowFileTypes(showFileTypes: Boolean) {
        this.showFileTypes = showFileTypes
        notifyDataSetChanged()
    }

    private fun enableInstantLoad() {
        loadImageInstantly = true
        delayHandler.postDelayed({
            loadImageInstantly = false
        }, INSTANT_LOAD_DURATION)
    }

    private fun setupThumbnail(view: View, medium: Medium) {
        val isSelected = selectedKeys.contains(medium.path.hashCode())
        bindItem(view, medium).apply {
            val padding = if (config.thumbnailSpacing <= 1) {
                config.thumbnailSpacing
            } else {
                0
            }

            mediaItemHolder.setPadding(padding, padding, padding, padding)

            favorite.beVisibleIf(config.markFavoriteItems && !medium.getIsInRecycleBin())
            if (config.markFavoriteItems && !medium.getIsInRecycleBin()) {
                favorite.setImageResource(
                    if (medium.isFavorite) com.simplemobiletools.commons.R.drawable.ic_star_vector
                    else com.simplemobiletools.commons.R.drawable.ic_star_outline_vector
                )
                favorite.contentDescription = getFavoriteToggleDescription(medium.isFavorite)
                expandFavoriteTouchArea(favorite)
                favorite.setOnClickListener {
                    val add = !medium.isFavorite
                    medium.isFavorite = add
                    favorite.setImageResource(
                        if (add) com.simplemobiletools.commons.R.drawable.ic_star_vector
                        else com.simplemobiletools.commons.R.drawable.ic_star_outline_vector
                    )
                    favorite.contentDescription = getFavoriteToggleDescription(add)
                    view.contentDescription = getMediumDescription(medium)
                    FluidMotion.confirmHaptic(favorite)
                    ensureBackgroundThread {
                        activity.updateFavorite(medium.path, add)
                        if (!add && (activity as? MediaActivity)?.mShowFavoritesOnly == true) {
                            activity.runOnUiThread { listener?.refreshItems() }
                        }
                    }
                }
            } else {
                favorite.setOnClickListener(null)
                (favorite.parent as? View)?.touchDelegate = null
            }

            playPortraitOutline?.beVisibleIf(medium.isVideo() || medium.isPortrait())
            if (medium.isVideo()) {
                playPortraitOutline?.setImageResource(com.simplemobiletools.commons.R.drawable.ic_play_outline_vector)
                playPortraitOutline?.beVisible()
            } else if (medium.isPortrait()) {
                playPortraitOutline?.setImageResource(R.drawable.ic_portrait_photo_vector)
                playPortraitOutline?.beVisibleIf(showFileTypes)
            }

            if (showFileTypes && (medium.isGIF() || medium.isRaw() || medium.isSVG())) {
                fileType?.setText(
                    when (medium.type) {
                        TYPE_GIFS -> R.string.gif
                        TYPE_RAWS -> R.string.raw
                        else -> R.string.svg
                    }
                )
                fileType?.beVisible()
            } else {
                fileType?.beGone()
            }

            val stackSize = medium.stackMembers.size
            if (stackSize > 1) {
                stackCount?.text = stackSize.toString()
                stackCount?.beVisible()
            } else {
                stackCount?.beGone()
            }

            mediumName.beVisibleIf(displayFilenames || isListViewType)
            mediumName.text = medium.name
            mediumName.tag = medium.path

            val showVideoDuration = medium.isVideo() && config.showThumbnailVideoDuration
            if (showVideoDuration) {
                videoDuration?.text = medium.videoDuration.getFormattedDuration()
            }
            videoDuration?.beVisibleIf(showVideoDuration)

            mediumCheck.beVisibleIf(isSelected)
            FluidMotion.markSelection(mediumCheck, isSelected)
            if (isSelected) {
                mediumCheck.background?.applyColorFilter(properPrimaryColor)
                mediumCheck.applyColorFilter(contrastColor)
            }

            if (isListViewType) {
                mediaItemHolder.isSelected = isSelected
            }

            view.contentDescription = getMediumDescription(medium)
            ViewCompat.setStateDescription(view, getSelectionStateDescription(isSelected))

            var path = medium.path
            if (hasOTGConnected && root.context.isPathOnOTG(path)) {
                path = path.getOTGPublicPath(root.context)
            }

            val roundedCorners = when {
                !config.fileRoundedCorners -> ROUNDED_CORNERS_NONE
                isListViewType -> ROUNDED_CORNERS_SMALL
                else -> ROUNDED_CORNERS_BIG
            }

            // Rebind of the same item (eg. selection toggle): let Glide reuse the shown bitmap, no clear + delay.
            val isRebind = mediumThumbnail.getTag(R.id.medium_thumbnail) == medium.path
            mediumThumbnail.setTag(R.id.medium_thumbnail, medium.path)
            if (loadImageInstantly || isRebind) {
                activity.loadImage(
                    medium.type, path, mediumThumbnail, scrollHorizontally, animateGifs, isListViewType || cropThumbnails, roundedCorners, medium.getKey(), rotatedImagePaths
                )
            } else {
                if (!activity.isDestroyed) {
                    Glide.with(activity).clear(mediumThumbnail)
                }
                mediumThumbnail.setImageDrawable(null)
                mediumThumbnail.isHorizontalScrolling = scrollHorizontally
                delayHandler.postDelayed({
                    // Tag is nulled on recycle, so this alone says the view still shows this item.
                    if (mediumThumbnail.getTag(R.id.medium_thumbnail) != medium.path) {
                        return@postDelayed
                    }
                    activity.loadImage(
                        medium.type, path, mediumThumbnail, scrollHorizontally, animateGifs, isListViewType || cropThumbnails, roundedCorners,
                        medium.getKey(), rotatedImagePaths
                    )
                }, IMAGE_LOAD_DELAY)
            }

            if (isListViewType) {
                mediumName.setTextColor(textColor)
                playPortraitOutline?.applyColorFilter(textColor)
            }
        }
    }

    private fun setupSection(view: View, section: ThumbnailSection) {
        ThumbnailSectionBinding.bind(view).apply {
            thumbnailSection.text = section.title
            thumbnailSection.setTextColor(textColor)
            ViewCompat.setAccessibilityHeading(thumbnailSection, true)
        }
    }

    override fun onChange(position: Int): String {
        var realIndex = position
        if (isASectionTitle(position)) {
            realIndex++
        }

        return (media[realIndex] as? Medium)?.getBubbleText(sorting, activity, dateFormat, timeFormat) ?: ""
    }

    // TalkBack reads one line per item instead of an unlabeled thumbnail
    private fun getMediumDescription(medium: Medium): String {
        val parts = arrayListOf(medium.name)
        if (medium.isVideo()) {
            parts.add(activity.getString(R.string.a11y_video))
            if (medium.videoDuration > 0) {
                parts.add(medium.videoDuration.getFormattedDuration())
            }
        }
        if (medium.isFavorite && !medium.getIsInRecycleBin()) {
            parts.add(activity.getString(R.string.a11y_favorite))
        }
        if (medium.stackMembers.size > 1) {
            parts.add(activity.getString(R.string.a11y_stacked_files, medium.stackMembers.size))
        }
        return parts.joinToString(", ")
    }

    // "Not selected" only while selecting, otherwise TalkBack would say it on every item
    private fun getSelectionStateDescription(isSelected: Boolean) = when {
        isSelected -> activity.getString(R.string.a11y_selected)
        selectedKeys.isNotEmpty() -> activity.getString(R.string.a11y_not_selected)
        else -> null
    }

    private fun getFavoriteToggleDescription(isFavorite: Boolean) = activity.getString(
        if (isFavorite) com.simplemobiletools.commons.R.string.remove_from_favorites else com.simplemobiletools.commons.R.string.add_to_favorites
    )

    // The 26dp star takes taps 8dp around it, 42dp in all. A full 48dp would eat too much of a small grid cell,
    // where a tap should open the photo.
    private fun expandFavoriteTouchArea(favorite: View) {
        val parent = favorite.parent as? View ?: return
        parent.post {
            val area = Rect()
            favorite.getHitRect(area)
            val extra = (8 * activity.resources.displayMetrics.density).toInt()
            area.inset(-extra, -extra)
            parent.touchDelegate = TouchDelegate(area, favorite)
        }
    }

    private fun bindItem(view: View, medium: Medium): MediaItemBinding {
        return if (isListViewType) {
            if (!medium.isVideo() && !medium.isPortrait()) {
                PhotoItemListBinding.bind(view).toMediaItemBinding()
            } else {
                VideoItemListBinding.bind(view).toMediaItemBinding()
            }
        } else {
            if (!medium.isVideo() && !medium.isPortrait()) {
                PhotoItemGridBinding.bind(view).toMediaItemBinding()
            } else {
                VideoItemGridBinding.bind(view).toMediaItemBinding()
            }
        }
    }
}
