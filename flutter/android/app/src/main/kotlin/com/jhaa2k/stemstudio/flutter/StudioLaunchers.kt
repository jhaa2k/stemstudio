package com.jhaa2k.stemstudio.flutter

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import com.github.sevagh.demucs_android.R

private fun launcher(context: Context, action: String) =
    Intent(context,MainActivity::class.java).setAction("com.jhaa2k.stemstudio.action.$action")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

class SplitTile : TileService() {
    @Suppress("DEPRECATION")
    override fun onClick() {
        val intent = launcher(this,"SPLIT")
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this,0,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else startActivityAndCollapse(intent)
    }
}

class StudioWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            val view = RemoteViews(context.packageName,R.layout.studio_widget)
            view.setOnClickPendingIntent(R.id.widget_split,PendingIntent.getActivity(context,1,launcher(context,"SPLIT"),PendingIntent.FLAG_IMMUTABLE))
            view.setOnClickPendingIntent(R.id.widget_recent,PendingIntent.getActivity(context,2,launcher(context,"RECENT"),PendingIntent.FLAG_IMMUTABLE))
            manager.updateAppWidget(id,view)
        }
    }
}
