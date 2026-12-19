package ie.semyon.franken

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.view.View
import android.widget.RemoteViews

const val ACTION_NEW_TAB = "ie.semyon.franken.NEW_TAB"
const val ACTION_NEW_PRIVATE = "ie.semyon.franken.NEW_PRIVATE"
const val ACTION_VOICE = "ie.semyon.franken.VOICE"

// home screen search bar: tap to type, mic for voice, the eye for a private tab. plain remoteviews, no glance,
// so it adds no dependency and nothing runs until it's tapped
class SearchWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = RemoteViews(context.packageName, R.layout.widget_search)
        val search = open(context, ACTION_NEW_TAB, 1)
        views.setOnClickPendingIntent(R.id.widget_root, search)
        views.setOnClickPendingIntent(R.id.widget_search, search)
        views.setOnClickPendingIntent(R.id.widget_voice, open(context, ACTION_VOICE, 2))
        views.setOnClickPendingIntent(R.id.widget_private, open(context, ACTION_NEW_PRIVATE, 3))
        val voice = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(context.packageManager) != null
        views.setViewVisibility(R.id.widget_voice, if (voice) View.VISIBLE else View.GONE)
        ids.forEach { manager.updateAppWidget(it, views) }
    }

    private fun open(context: Context, action: String, code: Int): PendingIntent =
        PendingIntent.getActivity(
            context, code,
            Intent(action).setClass(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
