package tomato.gallery.helpers

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.RequestOptions
import com.simplemobiletools.commons.extensions.applyColorFilter
import com.simplemobiletools.commons.extensions.getFileSignature
import com.simplemobiletools.commons.extensions.setText
import com.simplemobiletools.commons.extensions.setVisibleIf
import com.simplemobiletools.commons.helpers.ensureBackgroundThread
import tomato.gallery.R
import tomato.gallery.activities.MediaActivity
import tomato.gallery.extensions.config
import tomato.gallery.extensions.directoryDB
import tomato.gallery.extensions.getFolderNameFromPath
import tomato.gallery.extensions.logQuietly
import tomato.gallery.extensions.widgetsDB
import tomato.gallery.models.Widget

class MyWidgetProvider : AppWidgetProvider() {
    companion object {
        private const val DEFAULT_WIDGET_SIZE_DP = 180
    }

    private fun setupAppOpenIntent(context: Context, views: RemoteViews, id: Int, widget: Widget) {
        val intent = Intent(context, MediaActivity::class.java).apply {
            putExtra(DIRECTORY, widget.folderPath)
        }

        val pendingIntent = PendingIntent.getActivity(context, widget.widgetId, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        views.setOnClickPendingIntent(id, pendingIntent)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        ensureBackgroundThread {
            val config = context.config
            context.widgetsDB.getWidgets().filter { appWidgetIds.contains(it.widgetId) }.forEach {
                val views = RemoteViews(context.packageName, R.layout.widget).apply {
                    applyColorFilter(R.id.widget_background, config.widgetBgColor)
                    setVisibleIf(R.id.widget_folder_name, config.showWidgetFolderName)
                    setTextColor(R.id.widget_folder_name, config.widgetTextColor)
                    setText(R.id.widget_folder_name, context.getFolderNameFromPath(it.folderPath))
                    // TalkBack: the whole widget is one button, name it even when the folder name is hidden
                    setContentDescription(android.R.id.background, context.getFolderNameFromPath(it.folderPath))
                }

                val path = context.directoryDB.getDirectoryThumbnail(it.folderPath)
                if (path == null) {
                    // No thumbnail yet (empty or unscanned album): still make the widget open the album
                    setupAppOpenIntent(context, views, android.R.id.background, it)
                    try {
                        appWidgetManager.updateAppWidget(it.widgetId, views)
                    } catch (e: Exception) {
                        e.logQuietly()
                    }
                    return@forEach
                }
                if (context.config.isFolderProtected(it.folderPath) || context.config.isPathInProtectedFolder(it.folderPath)) {
                    views.setImageViewResource(R.id.widget_imageview, com.simplemobiletools.commons.R.drawable.ic_lock_vector)
                    setupAppOpenIntent(context, views, android.R.id.background, it)
                    try {
                        appWidgetManager.updateAppWidget(it.widgetId, views)
                    } catch (e: Exception) {
                        e.logQuietly()
                    }
                    return@forEach
                }
                val options = RequestOptions()
                    .signature(path.getFileSignature())
                    .diskCacheStrategy(DiskCacheStrategy.RESOURCE)

                if (context.config.cropThumbnails) {
                    options.centerCrop()
                } else {
                    options.fitCenter()
                }

                val density = context.resources.displayMetrics.density
                val appWidgetOptions = appWidgetManager.getAppWidgetOptions(it.widgetId)
                val width = appWidgetOptions.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
                val height = appWidgetOptions.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)

                val sizeDp = Math.max(width, height).takeIf { size -> size > 0 } ?: DEFAULT_WIDGET_SIZE_DP
                val widgetSize = (sizeDp * density).toInt()
                try {
                    val image = Glide.with(context)
                        .asBitmap()
                        .load(path)
                        .apply(options)
                        .submit(widgetSize, widgetSize)
                        .get()
                    views.setImageViewBitmap(R.id.widget_imageview, image)
                } catch (e: Exception) {
                    e.logQuietly()
                }

                setupAppOpenIntent(context, views, android.R.id.background, it)

                try {
                    appWidgetManager.updateAppWidget(it.widgetId, views)
                } catch (e: Exception) {
                    e.logQuietly()
                }
            }
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        onUpdate(context, appWidgetManager, intArrayOf(appWidgetId))
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        ensureBackgroundThread {
            appWidgetIds.forEach {
                context.widgetsDB.deleteWidgetId(it)
            }
        }
    }
}
