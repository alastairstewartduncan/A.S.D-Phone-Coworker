package com.asd.coworker.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.Button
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
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Column
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.asd.coworker.MainActivity
import com.asd.coworker.app
import com.asd.coworker.data.Workflow
import com.asd.coworker.ui.RunWorkflowActivity

/** Home-screen widget: one button per workflow marked "Show on widget". */
class WorkflowWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val workflows = runCatching { context.app.db.workflows().widgetList() }.getOrElse { emptyList() }
        provideContent {
            GlanceTheme {
                Content(workflows)
            }
        }
    }

    @Composable
    private fun Content(workflows: List<Workflow>) {
        Column(
            GlanceModifier
                .fillMaxSize()
                .background(GlanceTheme.colors.widgetBackground)
                .cornerRadius(20.dp)
                .padding(10.dp)
        ) {
            Text(
                "A.S.D Workflows",
                style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 14.sp, color = GlanceTheme.colors.onSurface),
                modifier = GlanceModifier.clickable(actionStartActivity<MainActivity>()),
            )
            Spacer(GlanceModifier.height(6.dp))
            if (workflows.isEmpty()) {
                Text(
                    "No workflows yet. Create one in the app and switch on \"Show on widget\".",
                    style = TextStyle(fontSize = 12.sp, color = GlanceTheme.colors.onSurfaceVariant),
                )
            } else {
                LazyColumn {
                    items(workflows, itemId = { it.id }) { wf ->
                        Column(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Button(
                                text = wf.name,
                                onClick = actionStartActivity<RunWorkflowActivity>(
                                    actionParametersOf(WORKFLOW_KEY to wf.id)
                                ),
                                modifier = GlanceModifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }

    companion object {
        /** Glance adds action parameters to the activity intent as extras under this name. */
        val WORKFLOW_KEY = ActionParameters.Key<Long>(RunWorkflowActivity.EXTRA_ID)

        suspend fun refresh(context: Context) {
            runCatching { WorkflowWidget().updateAll(context) }
        }
    }
}

class WorkflowWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = WorkflowWidget()
}
