package com.asd.coworker.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import com.asd.coworker.MainActivity

/** Home-screen widget with three buttons: take a photo, write a message, or start a meeting, each in a new chat. */
class QuickActionsWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            GlanceTheme { Content() }
        }
    }

    @Composable
    private fun Content() {
        Row(
            GlanceModifier
                .fillMaxSize()
                .background(GlanceTheme.colors.widgetBackground)
                .cornerRadius(24.dp)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Action("📷", "Photo", "photo", GlanceModifier.defaultWeight())
            Spacer(GlanceModifier.width(6.dp))
            Action("✍️", "Message", "type", GlanceModifier.defaultWeight())
            Spacer(GlanceModifier.width(6.dp))
            Action("🎙️", "Meeting", "meeting", GlanceModifier.defaultWeight())
        }
    }

    @Composable
    private fun Action(icon: String, label: String, action: String, modifier: GlanceModifier) {
        Column(
            modifier
                .fillMaxHeight()
                .background(GlanceTheme.colors.secondaryContainer)
                .cornerRadius(18.dp)
                .clickable(actionStartActivity<MainActivity>(actionParametersOf(ACTION_KEY to action))),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(icon, style = TextStyle(fontSize = 24.sp, textAlign = TextAlign.Center))
            Spacer(GlanceModifier.height(2.dp))
            Text(
                label,
                style = TextStyle(
                    fontSize = 12.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                    color = GlanceTheme.colors.onSecondaryContainer,
                ),
            )
        }
    }

    companion object {
        /** Glance adds action parameters to the activity intent as extras under this name. */
        val ACTION_KEY = ActionParameters.Key<String>(MainActivity.EXTRA_WIDGET)
    }
}

class QuickActionsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickActionsWidget()
}
